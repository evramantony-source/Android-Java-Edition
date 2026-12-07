package dev.verdant.core.packs

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.Closeable
import java.io.File
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * Read-only view of an installed client jar: the vanilla textures, animations and English strings
 * the pack creator starts from. Nothing is copied out of the jar until the player edits it, and
 * no Mojang file is bundled with the app.
 */
class VanillaJar(file: File) : Closeable {
    private val zip = ZipFile(file)
    val format: PackFormat? = PackFormat.fromJar(zip)

    /** Paths below `assets/minecraft/textures/` of every PNG, sorted. */
    val textures: List<String> by lazy {
        zip.entries().asSequence().map { it.name }
            .filter { it.startsWith(TEX) && it.endsWith(".png") }
            .map { it.removePrefix(TEX) }.sorted().toList()
    }

    /** Texture categories: the first folder (block, item, entity, gui, font, …). */
    val categories: List<String> by lazy { textures.map { it.substringBefore('/', "") }.filter { it.isNotEmpty() }.distinct().sorted() }

    fun texture(path: String): ByteArray? = read(TEX + path)

    /** The texture's `.mcmeta` (animation) text, if it has one. */
    fun textureMeta(path: String): String? = read("$TEX$path.mcmeta")?.let { String(it) }

    /** English strings: `en_us.json` (1.13+) or the older `en_US.lang` / `en_us.lang`. */
    fun english(): Lang? {
        read("assets/minecraft/lang/en_us.json")?.let { return Lang("en_us", false, Lang.parseJson(String(it))) }
        for (n in listOf("en_us", "en_US")) read("assets/minecraft/lang/$n.lang")?.let { return Lang(n, true, Lang.parseLegacy(String(it))) }
        return null
    }

    /** Item model names the jar has (the `.json` files in `models/item`); empty before 1.8, which had no models. */
    val itemModels: List<String> by lazy {
        zip.entries().asSequence().map { it.name }.filter { it.startsWith("assets/minecraft/models/item/") && it.endsWith(".json") }
            .map { it.removePrefix("assets/minecraft/models/item/").removeSuffix(".json") }.sorted().toList()
    }

    /**
     * The parent for a simple item model, read from the jar: `item/generated` / `item/handheld`
     * where the jar has them (1.9+), `builtin/generated` in 1.8, null before 1.8 (no models).
     */
    fun itemModelParent(handheld: Boolean): String? = when {
        zip.getEntry("assets/minecraft/models/item/generated.json") != null ->
            if (handheld && zip.getEntry("assets/minecraft/models/item/handheld.json") != null) "item/handheld" else "item/generated"
        itemModels.isNotEmpty() -> "builtin/generated"
        else -> null
    }

    private fun read(name: String): ByteArray? = zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { it.readBytes() } }

    override fun close() = zip.close()

    companion object { const val TEX = "assets/minecraft/textures/" }
}

/** One language file: [legacy] = `key=value` lines (before 1.13), else JSON. */
data class Lang(val code: String, val legacy: Boolean, val entries: Map<String, String>) {
    val fileName get() = code + if (legacy) ".lang" else ".json"

    fun encode(): String = if (legacy) entries.entries.joinToString("\n", postfix = "\n") { "${it.key}=${it.value}" }
    else Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), JsonObject(entries.mapValues { JsonPrimitive(it.value) }))

    companion object {
        fun parseJson(text: String): Map<String, String> =
            runCatching { Json.parseToJsonElement(text).jsonObject.mapValues { it.value.jsonPrimitive.content } }.getOrDefault(emptyMap())

        fun parseLegacy(text: String): Map<String, String> = text.lineSequence()
            .map { it.trimEnd('\r') }.filter { it.isNotBlank() && !it.startsWith("#") && '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
    }
}

/** A sound the game can play, from the version's asset index (`minecraft/sounds/…ogg`). */
data class SoundAsset(val path: String, val hash: String) {
    /** Where the game keeps the file once downloaded. */
    fun file(assets: File) = File(assets, "objects/${hash.take(2)}/$hash")
}

object SoundIndex {
    /** Every vanilla sound of [versionJson]'s asset index, if the index has been downloaded. */
    fun sounds(assets: File, versionJson: File): List<SoundAsset> {
        val id = runCatching { Json.parseToJsonElement(versionJson.readText()).jsonObject["assetIndex"]!!.jsonObject["id"]!!.jsonPrimitive.content }.getOrNull() ?: return emptyList()
        val index = File(assets, "indexes/$id.json").takeIf { it.isFile } ?: return emptyList()
        val objects = runCatching { Json.parseToJsonElement(index.readText()).jsonObject["objects"]!!.jsonObject }.getOrNull() ?: return emptyList()
        return objects.entries.filter { it.key.startsWith("minecraft/sounds/") && it.key.endsWith(".ogg") }
            .mapNotNull { (k, v) -> v.jsonObject["hash"]?.jsonPrimitive?.content?.let { SoundAsset(k.removePrefix("minecraft/sounds/"), it) } }
            .sortedBy { it.path }
    }
}

/**
 * A resource pack being made: `meta.json` plus the pack's own files in `pack/` (only what the
 * player changed). [versionId] is the installed version whose jar it starts from.
 */
class PackProject(val dir: File) {
    @Serializable
    data class Meta(
        val id: String,
        val name: String,
        val description: String,
        val versionId: String,
        val formatMajor: Int,
        val formatMinor: Int = 0,
        val createdAt: Long = System.currentTimeMillis(),
        val updatedAt: Long = createdAt,
    )

    val root = File(dir, "pack")
    private val metaFile = File(dir, "meta.json")
    val meta: Meta get() = JSON.decodeFromString(Meta.serializer(), metaFile.readText())
    val format get() = meta.let { PackFormat(it.formatMajor, it.formatMinor, PackFormat.Source.VERSION_JSON) }

    fun writeMeta(m: Meta) {
        dir.mkdirs(); root.mkdirs()
        metaFile.writeText(JSON.encodeToString(Meta.serializer(), m))
        File(root, "pack.mcmeta").writeText(PackFormat.mcmeta(m.description, format))
    }

    private fun touch() = writeMeta(meta.copy(updatedAt = System.currentTimeMillis()))

    fun icon(): File = File(root, "pack.png")
    fun setIcon(png: ByteArray) { icon().writeBytes(png); touch() }

    // Textures ---------------------------------------------------------------------------------
    fun textureFile(path: String) = safe("assets/minecraft/textures/$path")
    fun texture(path: String): ByteArray? = textureFile(path).takeIf { it.isFile }?.readBytes()
    fun changedTextures(): List<String> = files("assets/minecraft/textures/").filter { it.endsWith(".png") }

    fun saveTexture(path: String, png: ByteArray, meta: String?) {
        val f = textureFile(path); f.parentFile?.mkdirs(); f.writeBytes(png)
        val m = File(f.path + ".mcmeta")
        if (meta != null) m.writeText(meta) else m.delete()
        touch()
    }

    fun revertTexture(path: String) { textureFile(path).delete(); File(textureFile(path).path + ".mcmeta").delete(); touch() }

    // Sounds -----------------------------------------------------------------------------------
    fun soundFile(path: String) = safe("assets/minecraft/sounds/$path")
    fun changedSounds(): List<String> = files("assets/minecraft/sounds/").filter { it.endsWith(".ogg") }

    /** Replaces a vanilla sound with an Ogg Vorbis file. */
    fun replaceSound(path: String, ogg: ByteArray) {
        require(ogg.size > 4 && String(ogg, 0, 4, Charsets.ISO_8859_1) == "OggS") { "Not an Ogg file" }
        val f = soundFile(path); f.parentFile?.mkdirs(); f.writeBytes(ogg); touch()
    }

    fun revertSound(path: String) { soundFile(path).delete(); touch() }

    // Languages --------------------------------------------------------------------------------
    /** The pack's own strings for [code] (only the changed ones). */
    fun lang(code: String, legacy: Boolean): Lang {
        val f = safe("assets/minecraft/lang/$code" + if (legacy) ".lang" else ".json")
        val entries = if (!f.isFile) emptyMap() else if (legacy) Lang.parseLegacy(f.readText()) else Lang.parseJson(f.readText())
        return Lang(code, legacy, entries)
    }

    fun saveLang(lang: Lang) {
        val f = safe("assets/minecraft/lang/${lang.fileName}")
        if (lang.entries.isEmpty()) f.delete() else { f.parentFile?.mkdirs(); f.writeText(lang.encode()) }
        touch()
    }

    // Item models ------------------------------------------------------------------------------
    /**
     * Points [item]'s model at [texture] (a texture path without `.png`), with [parent] from
     * [VanillaJar.itemModelParent] so the model matches the game version.
     */
    fun saveItemModel(item: String, parent: String, texture: String) {
        require(NAME.matches(item) && TEXTURE.matches(texture) && TEXTURE.matches(parent)) { "Bad item or texture name" }
        val f = safe("assets/minecraft/models/item/$item.json"); f.parentFile?.mkdirs()
        f.writeText("{\n  \"parent\": \"$parent\",\n  \"textures\": { \"layer0\": \"$texture\" }\n}\n")
        touch()
    }

    fun itemModels(): List<String> = files("assets/minecraft/models/item/").filter { it.endsWith(".json") }.map { it.substringAfterLast('/').removeSuffix(".json") }
    fun deleteItemModel(item: String) { safe("assets/minecraft/models/item/$item.json").delete(); touch() }

    // Export -----------------------------------------------------------------------------------
    /** Writes the pack as a zip that Minecraft can load. */
    fun export(zip: File) {
        zip.parentFile?.mkdirs()
        val tmp = File(zip.path + ".tmp")
        ZipOutputStream(tmp.outputStream().buffered()).use { out ->
            root.walkTopDown().filter { it.isFile }.sortedBy { it.relativeTo(root).invariantSeparatorsPath }.forEach { f ->
                out.putNextEntry(ZipEntry(f.relativeTo(root).invariantSeparatorsPath))
                f.inputStream().use { it.copyTo(out) }
                out.closeEntry()
            }
        }
        if (!tmp.renameTo(zip)) { tmp.copyTo(zip, overwrite = true); tmp.delete() }
    }

    /** A file name for the exported zip. */
    fun zipName() = meta.name.replace(Regex("[^A-Za-z0-9 _.()-]"), "_").trim().ifEmpty { "Pack" } + ".zip"

    private fun files(prefix: String): List<String> {
        val base = File(root, prefix)
        return if (!base.isDirectory) emptyList() else base.walkTopDown().filter { it.isFile }.map { it.relativeTo(base).invariantSeparatorsPath }.sorted().toList()
    }

    /** A file inside the pack; paths that try to leave it are refused. */
    private fun safe(rel: String): File {
        val f = File(root, rel).canonicalFile
        require(f.path.startsWith(root.canonicalFile.path + File.separator)) { "Path outside the pack" }
        return f
    }

    companion object {
        private val JSON = Json { ignoreUnknownKeys = true; prettyPrint = true }
        private val NAME = Regex("^[a-z0-9_./-]{1,64}$")
        private val TEXTURE = Regex("^[a-z0-9_:./-]{1,96}$")
    }
}

/** All pack projects, in `root/<id>/`. */
class PackStore(private val root: File) {
    fun all(): List<PackProject> = root.listFiles { f -> File(f, "meta.json").isFile }.orEmpty()
        .map { PackProject(it) }.filter { runCatching { it.meta }.isSuccess }.sortedByDescending { it.meta.updatedAt }

    fun get(id: String): PackProject? = PackProject(File(root, id)).takeIf { id.matches(Regex("^[0-9a-f-]{36}$")) && File(it.dir, "meta.json").isFile }

    fun create(name: String, description: String, versionId: String, format: PackFormat): PackProject {
        val id = UUID.randomUUID().toString()
        return PackProject(File(root, id)).also { it.writeMeta(PackProject.Meta(id, name.trim().ifEmpty { "My pack" }.take(48), description.take(200), versionId, format.major, format.minor)) }
    }

    fun delete(id: String) { get(id)?.dir?.deleteRecursively() }
}

/** Puts a pack zip into a game folder and, if asked, turns it on in `options.txt`. */
object PackInstaller {
    /**
     * Copies [zip] to `gameDir/resourcepacks/` and, with [enable], puts it on top of the active packs.
     * From format 4 (1.13) the list names packs as `file/<name>` after `vanilla`; before, by file name.
     */
    fun install(gameDir: File, zip: File, format: PackFormat, enable: Boolean): File {
        val dir = File(gameDir, "resourcepacks").apply { mkdirs() }
        val target = File(dir, zip.name)
        zip.copyTo(target, overwrite = true)
        if (enable) enable(File(gameDir, "options.txt"), target.name, format)
        return target
    }

    fun enable(options: File, fileName: String, format: PackFormat) {
        val lines = if (options.isFile) options.readLines() else emptyList()
        val current = lines.firstOrNull { it.startsWith("resourcePacks:") }?.substringAfter(':')
            ?.let { runCatching { Json.parseToJsonElement(it).let { e -> (e as kotlinx.serialization.json.JsonArray).map { v -> v.jsonPrimitive.content } } }.getOrNull() }
            ?: emptyList()
        val entry = if (format.flattened) "file/$fileName" else fileName
        val packs = (if (format.flattened && "vanilla" !in current) listOf("vanilla") else emptyList()) + current.filter { it != entry } + entry
        val list = "resourcePacks:" + kotlinx.serialization.json.JsonArray(packs.map { JsonPrimitive(it) }).toString()
        val out = lines.filterNot { it.startsWith("resourcePacks:") || it.startsWith("incompatibleResourcePacks:") } + list
        options.parentFile?.mkdirs()
        options.writeText(out.joinToString("\n", postfix = "\n"))
    }
}
