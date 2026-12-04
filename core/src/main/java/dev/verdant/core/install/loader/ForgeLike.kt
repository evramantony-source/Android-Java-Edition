/*
 * Forge and NeoForge installation, after Zalith Launcher 2 game/download/game/forge
 * (GPL-3.0), which follows HMCL and PCL2: the installer's processors are run directly (the
 * "HMCL way") instead of its GUI, each in the separate installer JVM.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.core.install.loader

import dev.verdant.core.install.InstallProgress
import dev.verdant.core.install.LenientJson
import dev.verdant.core.install.Libraries
import dev.verdant.core.install.ProgressListener
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.install.VersionJson
import dev.verdant.core.model.LoaderType
import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.sha1
import dev.verdant.core.paths.LauncherPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.io.IOException
import java.util.jar.JarFile
import java.util.zip.ZipFile

class ForgeLikeProvider(
    override val type: LoaderType,
    private val paths: LauncherPaths,
    private val vanilla: VanillaInstaller,
    private val runner: JavaRunner,
) : LoaderProvider {
    init { require(type == LoaderType.FORGE || type == LoaderType.NEOFORGE) }

    override suspend fun versions(mcVersion: String): List<LoaderVersion> = when (type) {
        LoaderType.FORGE -> forgeVersions(mcVersion)
        else -> neoForgeVersions(mcVersion)
    }

    private suspend fun forgeVersions(mc: String): List<LoaderVersion> {
        val xml = Http.getString(Mirrors.urlsFor("$FORGE_MAVEN/net/minecraftforge/forge/maven-metadata.xml"))
        val all = parseMavenMetadata(xml).filter { it.startsWith("$mc-") }
        val promos = runCatching { Http.getString(FORGE_PROMOTIONS) }.getOrNull()
            ?.let { runCatching { LenientJson.parseToJsonElement(it).jsonObject["promos"]?.jsonObject }.getOrNull() }
        val recommended = (promos?.get("$mc-recommended") ?: promos?.get("$mc-latest"))?.jsonPrimitive?.contentOrNull
        return all.sortedWith(VersionOrder.reversed()).map { full ->
            val short = shortForge(full, mc)
            LoaderVersion(full, stable = true, recommended = short == recommended, display = short)
        }.let { list -> if (list.none { it.recommended } && list.isNotEmpty()) listOf(list[0].copy(recommended = true)) + list.drop(1) else list }
    }

    private suspend fun neoForgeVersions(mc: String): List<LoaderVersion> {
        val legacy = mc == "1.20.1"
        val artifact = if (legacy) "forge" else "neoforge"
        val text = Http.getString(Mirrors.urlsFor("$NEOFORGE_MAVEN_API/versions/releases/net/neoforged/$artifact"))
        val all = LenientJson.parseToJsonElement(text).jsonObject["versions"]?.jsonArray?.mapNotNull { it.jsonPrimitive.contentOrNull }.orEmpty()
        val matching = if (legacy) all.filter { it.startsWith("1.20.1-") } else neoForgeFor(mc, all)
        val sorted = matching.sortedWith(VersionOrder.reversed())
        val best = sorted.firstOrNull { isStable(it) } ?: sorted.firstOrNull()
        return sorted.map { LoaderVersion(it, stable = isStable(it), recommended = it == best, display = it.removePrefix("1.20.1-")) }
    }

    override suspend fun install(mcVersion: String, loaderVersion: String, listener: ProgressListener): String = withContext(Dispatchers.IO) {
        val parent = vanilla.install(mcVersion, listener = listener)
        val installer = downloadInstaller(loaderVersion, listener)
        listener.onProgress(InstallProgress("Reading ${type.display} installer"))
        ZipFile(installer).use { zip ->
            val profile = LenientJson.parseToJsonElement(zip.readText("install_profile.json")).jsonObject
            if (profile["install"] is JsonObject) installLegacy(zip, profile, mcVersion, listener)
            else installModern(zip, installer, profile, mcVersion, parent, listener)
        }
    }

    // ------------------------------------------------------------------ download

    private fun installerUrl(v: String): String = when {
        type == LoaderType.FORGE -> "$FORGE_MAVEN/net/minecraftforge/forge/$v/forge-$v-installer.jar"
        v.startsWith("1.20.1-") -> "$NEOFORGE_MAVEN/net/neoforged/forge/$v/forge-$v-installer.jar"
        else -> "$NEOFORGE_MAVEN/net/neoforged/neoforge/$v/neoforge-$v-installer.jar"
    }

    private suspend fun downloadInstaller(v: String, listener: ProgressListener): File {
        val file = File(paths.root, "cache/installers/${type.name.lowercase()}-$v-installer.jar")
        listener.onProgress(InstallProgress("Downloading ${type.display} $v installer"))
        vanilla.runTasks(listOf(VanillaInstaller.FileTask(Mirrors.urlsFor(installerUrl(v)), file, null, -1)), listener)
        return file
    }

    // ------------------------------------------------------------------ legacy (1.5–1.12.2 before 14.23.5.2851)

    private suspend fun installLegacy(zip: ZipFile, profile: JsonObject, mc: String, listener: ProgressListener): String {
        val install = profile["install"]!!.jsonObject
        val versionInfo = profile["versionInfo"]?.jsonObject ?: throw LoaderException("This ${type.display} installer has no version information.")
        val artifact = install.str("path") ?: throw LoaderException("This ${type.display} installer has no library path.")
        val jar = File(paths.libraries, Libraries.pathOf(artifact))
        zip.extractTo(install.str("filePath") ?: throw LoaderException("Broken ${type.display} installer."), jar)
        trustExtracted(jar)
        val id = versionInfo.str("id") ?: throw LoaderException("Broken ${type.display} installer.")
        val fixed = JsonObject(versionInfo.toMutableMap().apply {
            if (!containsKey("inheritsFrom")) put("inheritsFrom", JsonPrimitive(mc))
            put("libraries", JsonArray(versionInfo["libraries"]?.jsonArray.orEmpty().map { fixLegacyLibrary(it) }))
        })
        writeVersion(id, fixed.toString())
        listener.onProgress(InstallProgress("Installed ${type.display} files"))
        return id
    }

    /** Old JSONs point at `http://files.minecraftforge.net/maven/`, which now lives at maven.minecraftforge.net. */
    private fun fixLegacyLibrary(e: JsonElement): JsonElement {
        val o = e as? JsonObject ?: return e
        val url = o.str("url") ?: return o
        val fixed = url.replace("http://files.minecraftforge.net/maven/", "$FORGE_MAVEN/")
            .replace("https://files.minecraftforge.net/maven/", "$FORGE_MAVEN/")
            .replace(Regex("^http://"), "https://")
        return JsonObject(o.toMutableMap().apply { put("url", JsonPrimitive(fixed)) })
    }

    // ------------------------------------------------------------------ modern (1.12.2 2851+, 1.13+, NeoForge)

    private suspend fun installModern(zip: ZipFile, installerFile: File, profile: JsonObject, mc: String, parent: VersionJson, listener: ProgressListener): String {
        val versionText = zip.readText((profile.str("json") ?: "/version.json").trimStart('/'))
        val version = LenientJson.parseToJsonElement(versionText).jsonObject
        val id = version.str("id") ?: throw LoaderException("Broken ${type.display} installer: version.json has no id.")

        // Everything the installer carries under maven/ (the loader's own jars).
        listener.onProgress(InstallProgress("Unpacking ${type.display} libraries"))
        zip.entries().asSequence().filter { !it.isDirectory && it.name.startsWith("maven/") }.forEach { e ->
            val dst = File(paths.libraries, e.name.removePrefix("maven/"))
            zip.extractTo(e.name, dst); trustExtracted(dst)
        }

        // Libraries the processors need, from the loader's Maven, hash-checked.
        val profileLibs = profile["libraries"]?.jsonArray.orEmpty().mapNotNull { runCatching { LenientJson.decodeFromJsonElement(VersionJson.Library.serializer(), it) }.getOrNull() }
        vanilla.runTasks(vanilla.libraryTasks(VersionJson(id = id, libraries = profileLibs)).filterNot { it.target.isFile && File(it.target.path + ".sha1").isFile }, listener)

        // Variables for processor arguments.
        val temp = File(paths.root, "cache/installers/${type.name.lowercase()}-work").apply { deleteRecursively(); mkdirs() }
        val vars = HashMap<String, String>()
        profile["data"]?.jsonObject?.forEach { (key, value) ->
            val client = (value as? JsonObject)?.str("client") ?: return@forEach
            parseLiteral(client, vars) { inner ->
                val name = inner.removePrefix("\\").removePrefix("/").replace("\\", "/")
                File(temp, name.substringAfterLast('/')).also { zip.extractTo(name, it) }.absolutePath
            }?.let { vars[key] = it }
        }
        vars["SIDE"] = "client"
        vars["MINECRAFT_JAR"] = paths.clientJar(mc).absolutePath
        vars["MINECRAFT_VERSION"] = mc
        vars["ROOT"] = paths.gameHome.absolutePath
        vars["INSTALLER"] = installerFile.absolutePath
        vars["LIBRARY_DIR"] = paths.libraries.absolutePath

        val processors = profile["processors"]?.jsonArray.orEmpty().mapNotNull { it as? JsonObject }
            .filter { p -> p["sides"]?.jsonArray?.any { it.jsonPrimitive.contentOrNull == "client" } ?: true }
        val javaMajor = parent.javaVersion?.majorVersion ?: 8
        val steps = processors.mapNotNull { p -> prepareProcessor(p, vars, mc, listener) }
        steps.forEachIndexed { i, step ->
            listener.onProgress(InstallProgress("Running ${type.display} installer step ${i + 1}/${steps.size}: ${step.label}", i, steps.size))
            val result = runner.run(JavaJob(step.args, javaMajor, paths.gameHome, "Installing ${type.display} (${i + 1}/${steps.size})"))
            if (!result.ok) throw LoaderException(
                "${type.display} installer step ${step.label} failed (exit ${result.exitCode}).\n" + result.logTail.takeLast(12).joinToString("\n"),
                "Try again. If it keeps failing, pick another ${type.display} version and share the launcher log.",
            )
            step.outputs.forEach { (file, hash) ->
                if (!file.isFile) throw LoaderException("${type.display} installer step ${step.label} didn't create ${file.name}.")
                if (!file.sha1().equals(hash, ignoreCase = true)) { file.delete(); throw LoaderException("${type.display} installer step ${step.label} produced a corrupt ${file.name}.", "Try again.") }
            }
        }
        listener.onProgress(InstallProgress("Finishing ${type.display}", steps.size, steps.size))
        writeVersion(id, fixIgnoreList(version).toString())
        temp.deleteRecursively()
        return id
    }

    private class Step(val label: String, val args: List<String>, val outputs: List<Pair<File, String>>)

    /** Turns one processor into a JVM command, or null when it has nothing to do. */
    private suspend fun prepareProcessor(p: JsonObject, vars: Map<String, String>, mc: String, listener: ProgressListener): Step? {
        val rawArgs = p["args"]?.jsonArray.orEmpty().mapNotNull { it.jsonPrimitive.contentOrNull }
        val options = parseOptions(rawArgs, vars)
        if (options["task"] == "DOWNLOAD_MOJMAPS") {
            // Mojang's own mappings, from the version JSON, instead of the processor's downloader.
            val output = options["output"] ?: return null
            val mappings = LenientJson.decodeFromString(VersionJson.serializer(), paths.versionJson(options["version"] ?: mc).readText()).downloads?.get("client_mappings")
                ?: throw LoaderException("Mojang publishes no mappings for ${options["version"] ?: mc}.")
            vanilla.runTasks(listOf(VanillaInstaller.FileTask(Mirrors.urlsFor(mappings.url), File(output), mappings.sha1, mappings.size)), listener)
            return null
        }
        val outputs = p["outputs"]?.jsonObject.orEmpty().map { (k, v) ->
            val file = File(parseLiteral(k, vars) ?: throw LoaderException("Broken ${type.display} installer output."))
            val hash = parseLiteral(v.jsonPrimitive.content, vars)?.trim('\'') ?: throw LoaderException("Broken ${type.display} installer output.")
            file to hash
        }
        if (outputs.isNotEmpty() && outputs.all { (f, h) -> f.isFile && f.sha1().equals(h, ignoreCase = true) }) return null
        val jarName = p.str("jar") ?: throw LoaderException("Broken ${type.display} installer processor.")
        val jar = File(paths.libraries, Libraries.pathOf(jarName))
        if (!jar.isFile) throw LoaderException("${type.display} installer tool ${jar.name} is missing.")
        val main = JarFile(jar).use { it.manifest?.mainAttributes?.getValue("Main-Class") }?.takeIf { it.isNotBlank() }
            ?: throw LoaderException("${type.display} installer tool ${jar.name} has no Main-Class.")
        val cp = p["classpath"]?.jsonArray.orEmpty().map { e ->
            File(paths.libraries, Libraries.pathOf(e.jsonPrimitive.content)).also { if (!it.isFile) throw LoaderException("${type.display} installer library ${it.name} is missing.") }.absolutePath
        } + jar.absolutePath
        val args = listOf("-cp", cp.joinToString(":"), main) + rawArgs.map { parseLiteral(it, vars) ?: throw LoaderException("Broken ${type.display} installer argument $it.") }
        val label = options["task"]?.lowercase() ?: jarName.split(':').getOrElse(1) { jarName }
        return Step(label, args, outputs)
    }

    // ------------------------------------------------------------------ helpers

    private fun parseLiteral(literal: String, vars: Map<String, String>, plain: (String) -> String = { it }): String? = when {
        literal.length >= 2 && literal.startsWith("{") && literal.endsWith("}") -> vars[literal.substring(1, literal.length - 1)]
        literal.length >= 2 && literal.startsWith("'") && literal.endsWith("'") -> literal.substring(1, literal.length - 1)
        literal.length >= 2 && literal.startsWith("[") && literal.endsWith("]") -> File(paths.libraries, Libraries.pathOf(literal.substring(1, literal.length - 1))).absolutePath
        else -> plain(replaceTokens(vars, literal))
    }

    private fun parseOptions(args: List<String>, vars: Map<String, String>): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        var name: String? = null
        for (a in args) {
            if (a.startsWith("--")) { name?.let { out[it] = "" }; name = a.removePrefix("--") }
            else if (name != null) { out[name] = parseLiteral(a, vars) ?: a; name = null }
        }
        name?.let { out[it] = "" }
        return out
    }

    private fun writeVersion(id: String, json: String) {
        val f = paths.versionJson(id); f.parentFile?.mkdirs(); f.writeText(json)
    }

    /** Files from the (hash-checked) installer are trusted: record their hash so repair doesn't fetch it from the network. */
    private fun trustExtracted(f: File) = runCatching { File(f.path + ".sha1").writeText(f.sha1()) }

    /**
     * HMCL's fix: bootstraplauncher 0.1.17+ only applies `-DignoreList` to file names, so the
     * game jar's own name is added to it.
     */
    private fun fixIgnoreList(version: JsonObject): JsonObject {
        val libs = version["libraries"]?.jsonArray.orEmpty()
        val newBootstrap = libs.any { l ->
            val n = (l as? JsonObject)?.str("name") ?: return@any false
            val p = n.split(':')
            p.size >= 3 && p[0] == "cpw.mods" && p[1] == "bootstraplauncher" && VersionOrder.compare(p[2], "0.1.17") >= 0
        }
        if (!newBootstrap) return version
        val args = version["arguments"] as? JsonObject ?: return version
        val jvm = args["jvm"] as? JsonArray ?: return version
        val idx = jvm.indexOfLast { (it as? JsonPrimitive)?.contentOrNull?.startsWith("-DignoreList=") == true }
        if (idx < 0) return version
        val newJvm = JsonArray(jvm.toMutableList().apply { this[idx] = JsonPrimitive(jvm[idx].jsonPrimitive.content + ",\${primary_jar_name}") })
        return JsonObject(version.toMutableMap().apply { put("arguments", JsonObject(args.toMutableMap().apply { put("jvm", newJvm) })) })
    }

    companion object {
        const val FORGE_MAVEN = "https://maven.minecraftforge.net"
        const val NEOFORGE_MAVEN = "https://maven.neoforged.net/releases"
        private const val NEOFORGE_MAVEN_API = "https://maven.neoforged.net/api/maven"
        private const val FORGE_PROMOTIONS = "https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json"

        private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull

        private fun ZipFile.readText(name: String): String =
            getEntry(name)?.let { e -> getInputStream(e).use { it.reader().readText() } } ?: throw IOException("Installer has no $name")

        private fun ZipFile.extractTo(name: String, target: File) {
            val e = getEntry(name.trimStart('/')) ?: throw IOException("Installer has no $name")
            target.parentFile?.mkdirs()
            getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
        }

        fun parseMavenMetadata(xml: String): List<String> = Regex("<version>([^<]+)</version>").findAll(xml).map { it.groupValues[1].trim() }.toList()

        /** "1.20.1-47.3.0" → "47.3.0"; "1.7.10-10.13.4.1614-1.7.10" → "10.13.4.1614". */
        fun shortForge(full: String, mc: String) = full.removePrefix("$mc-").removeSuffix("-$mc")

        fun isStable(v: String) = !Regex("(?i)(alpha|beta|rc|pre)").containsMatchIn(v)

        /**
         * NeoForge numbers its builds after the game: 1.21.1 → 21.1.x, 1.21 → 21.0.x, 1.20.4 →
         * 20.4.x. For year-numbered releases (26.1 and later) the build starts with the game
         * version itself.
         */
        fun neoForgeFor(mc: String, all: List<String>): List<String> {
            val parts = mc.split('.')
            val prefixes = if (parts.firstOrNull() == "1") {
                listOf("${parts.getOrElse(1) { "0" }}.${parts.getOrElse(2) { "0" }}.")
            } else {
                listOf(if (parts.size == 2) "$mc.0." else "$mc.", "$mc.")
            }
            val p0 = prefixes.first()
            return all.filter { it.startsWith(p0) }.ifEmpty {
                prefixes.drop(1).firstOrNull()?.let { p -> all.filter { v -> v.startsWith(p) && v.removePrefix(p).split('.').size <= 2 } }.orEmpty()
            }
        }

        private fun replaceTokens(tokens: Map<String, String>, value: String): String {
            val buf = StringBuilder()
            var x = 0
            while (x < value.length) {
                val c = value[x]
                if (c == '\\') {
                    require(x != value.length - 1) { "Illegal pattern (bad escape): $value" }
                    buf.append(value[++x])
                } else if (c == '{' || c == '\'') {
                    val key = StringBuilder()
                    var y = x + 1
                    while (true) {
                        require(y < value.length) { "Illegal pattern (unclosed $c): $value" }
                        val d = value[y]
                        if (d == '\\') { require(y != value.length - 1) { "Illegal pattern (bad escape): $value" }; key.append(value[++y]) }
                        else if ((c == '{' && d == '}') || (c == '\'' && d == '\'')) { x = y; break }
                        else key.append(d)
                        y++
                    }
                    if (c == '\'') buf.append(key) else buf.append(tokens[key.toString()] ?: throw IllegalArgumentException("Illegal pattern: $value, missing key $key"))
                } else buf.append(c)
                x++
            }
            return buf.toString()
        }
    }
}

/** Orders version strings part by part, numerically where both parts are numbers ("47.10" > "47.9"). */
object VersionOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        val pa = a.split('.', '-', '+', '_'); val pb = b.split('.', '-', '+', '_')
        for (i in 0 until maxOf(pa.size, pb.size)) {
            // A longer version wins with a number ("1.2.1" > "1.2") but loses with a tag ("1.2-beta" < "1.2").
            val x = pa.getOrNull(i) ?: return if (pb[i].toLongOrNull() != null) -1 else 1
            val y = pb.getOrNull(i) ?: return if (x.toLongOrNull() != null) 1 else -1
            val nx = x.toLongOrNull(); val ny = y.toLongOrNull()
            val c = if (nx != null && ny != null) nx.compareTo(ny) else if (nx != null) 1 else if (ny != null) -1 else x.compareTo(y)
            if (c != 0) return c
        }
        return 0
    }
}
