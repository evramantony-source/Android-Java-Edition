package dev.verdant.core.repo

import dev.verdant.core.install.LenientJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.zip.ZipFile

/** What a mod jar says about itself. [icon] is the PNG bytes of its logo, if any. */
data class ModMeta(
    val id: String?,
    val name: String,
    val version: String?,
    val description: String?,
    val authors: List<String>,
    val loader: String,
    val icon: ByteArray? = null,
    /** Required mods and platform ids ("minecraft", "fabricloader", "forge"…) → version range as written ("*" if none). */
    val depends: Map<String, String> = emptyMap(),
    /** Mods this one says it can't run with → version range. */
    val breaks: Map<String, String> = emptyMap(),
    /** Other ids this mod also counts as (Fabric/Quilt "provides"). */
    val provides: List<String> = emptyList(),
    /** Ids (and provides) of the mods bundled inside this jar (jar-in-jar), which load with it. */
    val nested: List<String> = emptyList(),
    /** Where the mod runs: "client", "server" or "*" (both, or not stated). */
    val environment: String = "*",
) {
    override fun equals(other: Any?) = other is ModMeta && other.id == id && other.name == name && other.version == version
    override fun hashCode() = (id ?: name).hashCode() * 31 + (version?.hashCode() ?: 0)
}

/** Reads fabric.mod.json, quilt.mod.json, META-INF/(neoforge.)mods.toml and mcmod.info. */
object ModMetadata {
    private val cache = ConcurrentHashMap<String, Pair<Long, ModMeta?>>()

    fun read(jar: File): ModMeta? {
        val key = jar.absolutePath
        cache[key]?.let { (stamp, meta) -> if (stamp == jar.lastModified()) return meta }
        val meta = runCatching { ZipFile(jar).use(::readZip) }.getOrNull()
        cache[key] = jar.lastModified() to meta
        return meta
    }

    fun readZip(zip: ZipFile): ModMeta? {
        fun text(name: String) = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes().decodeToString() } }
        fun bytes(name: String?) = name?.trimStart('/')?.let { n -> zip.getEntry(n)?.takeIf { it.size in 1..512_000 }?.let { e -> zip.getInputStream(e).use { it.readBytes() } } }
        val m = fromTexts(::text) ?: return null
        val nested = zip.entries().asSequence().filter { isNestedJar(it.name) && it.size in 1..NESTED_MAX }.take(400)
            .flatMap { e -> runCatching { zip.getInputStream(e).use { nestedIds(it, 1) } }.getOrDefault(emptyList()) }.distinct().toList()
        return m.copy(icon = bytes(m.icon?.decodeToString()), nested = nested)
    }

    /** Metadata from the text of the files a jar holds; [text] returns null for a missing file. Icons stay as paths. */
    private fun fromTexts(text: (String) -> String?): ModMeta? {
        text("quilt.mod.json")?.let { return quilt(it) }
        text("fabric.mod.json")?.let { return fabric(it) }
        (text("META-INF/neoforge.mods.toml")?.let { forgeToml(it, "NeoForge") } ?: text("META-INF/mods.toml")?.let { forgeToml(it, "Forge") })?.let { m ->
            val manifestVersion = text("META-INF/MANIFEST.MF")?.lines()?.firstOrNull { it.startsWith("Implementation-Version:") }?.substringAfter(':')?.trim()
            return m.copy(version = m.version?.takeUnless { it.contains("\${") } ?: manifestVersion)
        }
        text("mcmod.info")?.let { return mcmodInfo(it) }
        return null
    }

    private const val NESTED_MAX = 64L * 1024 * 1024
    private val META_FILES = setOf("quilt.mod.json", "fabric.mod.json", "META-INF/neoforge.mods.toml", "META-INF/mods.toml", "mcmod.info", "META-INF/MANIFEST.MF")

    /** Fabric/Quilt bundle mods under META-INF/jars/, Forge/NeoForge (JarJar) under META-INF/jarjar/. */
    private fun isNestedJar(name: String) = name.endsWith(".jar") && (name.startsWith("META-INF/jars/") || name.startsWith("META-INF/jarjar/"))

    /** Ids a bundled jar adds (its id, provides, extra Forge mods and its own bundled jars), read from the stream. */
    private fun nestedIds(input: java.io.InputStream, depth: Int): List<String> {
        val texts = HashMap<String, String>()
        val inner = ArrayList<String>()
        val zin = java.util.zip.ZipInputStream(input)
        while (true) {
            val e = zin.nextEntry ?: break
            when {
                e.name in META_FILES -> texts[e.name] = zin.readBytes().decodeToString()
                depth < 3 && isNestedJar(e.name) -> inner += runCatching { nestedIds(NoClose(zin), depth + 1) }.getOrDefault(emptyList())
            }
        }
        val m = fromTexts { texts[it] } ?: return inner
        return listOfNotNull(m.id) + m.provides + inner
    }

    /** Lets a nested ZipInputStream read one entry of its parent without closing it. */
    private class NoClose(i: java.io.InputStream) : java.io.FilterInputStream(i) { override fun close() = Unit }

    // The icon path travels in `icon` as UTF-8 until the bytes are read.
    private fun pathIcon(path: String?) = path?.takeIf { it.isNotBlank() }?.toByteArray()

    private fun JsonElement?.str(): String? = (this as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.s(k: String) = this[k].str()
    private fun people(e: JsonElement?): List<String> = (e as? JsonArray)?.mapNotNull { p -> p.str() ?: (p as? JsonObject)?.s("name") }.orEmpty()

    fun fabric(json: String): ModMeta? {
        val o = LenientJson.parseToJsonElement(json) as? JsonObject ?: return null
        val icon = when (val i = o["icon"]) {
            is JsonPrimitive -> i.contentOrNull
            is JsonObject -> i.entries.maxByOrNull { it.key.toIntOrNull() ?: 0 }?.value.str()
            else -> null
        }
        return ModMeta(o.s("id"), o.s("name") ?: o.s("id") ?: return null, o.s("version"), o.s("description"), people(o["authors"]), "Fabric", pathIcon(icon),
            depends = fabricDeps(o["depends"]), breaks = fabricDeps(o["breaks"]), provides = (o["provides"] as? JsonArray)?.mapNotNull { it.str() }.orEmpty(),
            environment = o.s("environment")?.ifBlank { null } ?: "*")
    }

    fun quilt(json: String): ModMeta? {
        val root = LenientJson.parseToJsonElement(json) as? JsonObject
        val ql = root?.get("quilt_loader") as? JsonObject ?: return null
        // Quilt: "minecraft": { "environment": "client" | "dedicated_server" | "*" }
        val env = ((root["minecraft"] as? JsonObject)?.s("environment"))?.let { if (it == "dedicated_server") "server" else it } ?: "*"
        val meta = ql["metadata"] as? JsonObject
        val contributors = (meta?.get("contributors") as? JsonObject)?.keys?.toList().orEmpty()
        val icon = when (val i = meta?.get("icon")) {
            is JsonPrimitive -> i.contentOrNull
            is JsonObject -> i.entries.maxByOrNull { it.key.toIntOrNull() ?: 0 }?.value.str()
            else -> null
        }
        return ModMeta(ql.s("id"), meta?.s("name") ?: ql.s("id") ?: return null, ql.s("version"), meta?.s("description"), contributors, "Quilt", pathIcon(icon),
            depends = quiltDeps(ql["depends"]), breaks = quiltDeps(ql["breaks"]),
            provides = (ql["provides"] as? JsonArray)?.mapNotNull { it.str() ?: (it as? JsonObject)?.s("id") }.orEmpty(), environment = env)
    }

    /** Fabric `depends`/`breaks`: id → range string or list of ranges (any of them). */
    private fun fabricDeps(e: JsonElement?): Map<String, String> = (e as? JsonObject)?.mapValues { (_, v) ->
        when (v) {
            is JsonArray -> v.mapNotNull { it.str() }.joinToString(" || ").ifBlank { "*" }
            else -> v.str()?.ifBlank { "*" } ?: "*"
        }
    }.orEmpty()

    /** Quilt `depends`/`breaks`: strings or {id, versions, optional}; optional ones aren't requirements. */
    private fun quiltDeps(e: JsonElement?): Map<String, String> = (e as? JsonArray)?.mapNotNull { d ->
        when (d) {
            is JsonPrimitive -> d.contentOrNull?.let { it.substringAfter(':') to "*" }
            is JsonObject -> {
                if (d.s("optional") == "true") null
                else d.s("id")?.let { id ->
                    id.substringAfter(':') to when (val v = d["versions"]) {
                        is JsonArray -> v.mapNotNull { it.str() }.joinToString(" || ").ifBlank { "*" }
                        else -> v.str() ?: "*"
                    }
                }
            }
            else -> null
        }
    }?.toMap().orEmpty()

    fun mcmodInfo(json: String): ModMeta? {
        val root = runCatching { LenientJson.parseToJsonElement(json) }.getOrNull() ?: return null
        val first = when (root) {
            is JsonArray -> root.firstOrNull() as? JsonObject
            is JsonObject -> (root["modList"] as? JsonArray)?.firstOrNull() as? JsonObject
            else -> null
        } ?: return null
        return ModMeta(first.s("modid"), first.s("name") ?: first.s("modid") ?: return null, first.s("version"), first.s("description"),
            people(first["authorList"]).ifEmpty { people(first["authors"]) }, "Forge", pathIcon(first.s("logoFile")))
    }

    /** The first [[mods]] table of a Forge/NeoForge mods.toml (enough TOML for these files). */
    fun forgeToml(toml: String, loader: String): ModMeta? {
        val top = HashMap<String, String>()
        val mod = HashMap<String, String>()
        /** [[dependencies.<modId>]] tables, in order: (owner mod id, keys). */
        val deps = ArrayList<Pair<String, HashMap<String, String>>>()
        var section = ""
        var modsSeen = 0
        val extraIds = ArrayList<String>()
        val lines = toml.lines()
        var i = 0
        while (i < lines.size) {
            val line = lines[i].trim()
            i++
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line.startsWith("[")) {
                section = line.trim('[', ']', ' ')
                if (line.startsWith("[[mods]]")) modsSeen++
                if (section.startsWith("dependencies.")) deps += section.removePrefix("dependencies.").trim('"') to HashMap()
                continue
            }
            val eq = line.indexOf('=')
            if (eq <= 0) continue
            val k = line.substring(0, eq).trim()
            var v = line.substring(eq + 1).trim()
            for (q in listOf("'''", "\"\"\"")) if (v.startsWith(q)) {
                val sb = StringBuilder(v.removePrefix(q))
                while (!sb.contains(q) && i < lines.size) { sb.append('\n').append(lines[i]); i++ }
                v = q + sb.toString().substringBefore(q) + q
            }
            val value = unquote(v)
            when {
                section.isEmpty() -> top[k] = value
                section == "mods" && modsSeen == 1 -> mod.putIfAbsent(k, value)
                section == "mods" && k == "modId" -> extraIds += value
                section.startsWith("dependencies.") && deps.isNotEmpty() -> deps.last().second[k] = value
            }
        }
        if (mod.isEmpty()) return null
        val authors = (mod["authors"] ?: top["authors"])?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        val own = deps.filter { it.first == mod["modId"] }.map { it.second }
        fun range(d: Map<String, String>) = d["versionRange"]?.ifBlank { null } ?: "*"
        // Forge: mandatory=true; NeoForge: type="required" (default) / "optional" / "incompatible" / "discouraged".
        fun type(d: Map<String, String>) = d["type"]?.lowercase() ?: if (d["mandatory"] == "false") "optional" else "required"
        val depends = own.filter { type(it) == "required" }.mapNotNull { d -> d["modId"]?.let { it to range(d) } }.toMap()
        val breaks = own.filter { type(it) == "incompatible" }.mapNotNull { d -> d["modId"]?.let { it to range(d) } }.toMap()
        return ModMeta(mod["modId"], mod["displayName"] ?: mod["modId"] ?: return null, mod["version"], mod["description"]?.trim(), authors, loader, pathIcon(mod["logoFile"] ?: top["logoFile"]),
            depends = depends, breaks = breaks, provides = extraIds.distinct().filter { it != mod["modId"] },
            // Forge 1.20.4+/NeoForge: clientSideOnly=true marks a mod that never loads on a server.
            environment = if ((top["clientSideOnly"] ?: mod["clientSideOnly"]) == "true") "client" else "*")
    }

    private fun unquote(v: String): String {
        for (q in listOf("'''", "\"\"\"")) if (v.startsWith(q) && v.endsWith(q) && v.length >= 6) return v.substring(3, v.length - 3)
        if (v.startsWith("\"")) {
            val end = v.indexOf('"', 1).takeIf { it > 0 } ?: return v.trim('"')
            return v.substring(1, end).replace("\\n", "\n").replace("\\\"", "\"")
        }
        if (v.startsWith("'")) return v.substring(1, v.indexOf('\'', 1).takeIf { it > 0 } ?: v.length)
        if (v.startsWith("[")) return v.trim('[', ']').split(',').joinToString(", ") { unquote(it.trim()) }
        return v.substringBefore('#').trim()
    }
}
