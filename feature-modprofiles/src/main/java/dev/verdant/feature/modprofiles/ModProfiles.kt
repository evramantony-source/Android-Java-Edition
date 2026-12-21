package dev.verdant.feature.modprofiles

import dev.verdant.core.repo.ContentKind
import dev.verdant.core.repo.DISABLED
import dev.verdant.core.repo.InstanceFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Which shader pack is on, for the shader mod the instance has: Iris/Oculus keep it in
 * config/iris.properties, OptiFine in optionsshaders.txt.
 */
@Serializable
data class ShaderState(val enabled: Boolean, val pack: String?)

/**
 * A named set of enabled mods, resource packs and shader packs, plus a few options.txt
 * settings. Files are keyed by name without ".disabled"; switching only renames files.
 */
@Serializable
data class ModProfile(
    val id: String,
    val name: String,
    val mods: Map<String, Boolean> = emptyMap(),
    val resourcePacks: Map<String, Boolean> = emptyMap(),
    val shaderPacks: Map<String, Boolean> = emptyMap(),
    /** options.txt keys from [ModProfiles.OPTION_KEYS] (resource pack order included). */
    val options: Map<String, String> = emptyMap(),
    val shaders: ShaderState? = null,
    /** "performance", "shaders" or "all" for the generated starter profiles. */
    val starter: String? = null,
) {
    fun files(kind: ContentKind) = when (kind) {
        ContentKind.MODS -> mods
        ContentKind.RESOURCE_PACKS -> resourcePacks
        ContentKind.SHADER_PACKS -> shaderPacks
        ContentKind.DATAPACKS -> emptyMap()
    }

    val enabledMods get() = mods.count { it.value }
}

@Serializable
data class ProfileFile(
    val profiles: List<ModProfile> = emptyList(),
    val active: String? = null,
    /** The starter profiles were made once; they aren't made again by themselves after being deleted. */
    val startersMade: Boolean = false,
)

/** What a switch did, for the message after it. */
data class SwitchResult(
    val turnedOn: Int,
    val turnedOff: Int,
    /** Files the profile lists that are no longer in the instance. */
    val missing: List<String>,
    /** Files added since the profile was saved: left as they were. */
    val notInProfile: List<String>,
    /** Files that couldn't be renamed (a name clash). */
    val failed: List<String>,
)

/**
 * Profiles of one game folder, kept in `<gameDir>/.verdant/mod-profiles.json`. Pure java.io;
 * callers run it on Dispatchers.IO and never while that instance's game is running.
 */
class ModProfiles(private val gameDir: File) {
    private val file = File(gameDir, ".verdant/mod-profiles.json")

    fun load(): ProfileFile = runCatching {
        if (file.isFile) json.decodeFromString(ProfileFile.serializer(), file.readText()) else ProfileFile()
    }.getOrDefault(ProfileFile())

    fun save(p: ProfileFile) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(ProfileFile.serializer(), p))
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    /** The current state of the folder as a profile. */
    fun capture(id: String = newId(), name: String, starter: String? = null): ModProfile = ModProfile(
        id = id, name = name,
        mods = state(ContentKind.MODS), resourcePacks = state(ContentKind.RESOURCE_PACKS), shaderPacks = state(ContentKind.SHADER_PACKS),
        options = readOptions().filterKeys { it in OPTION_KEYS },
        shaders = Shaders.read(gameDir), starter = starter,
    )

    private fun state(kind: ContentKind) = InstanceFiles.content(gameDir, kind).associate { it.displayName to it.enabled }

    /**
     * Switches to [target]: the active profile first takes in any changes made by hand since it
     * was applied, then [target]'s files are renamed into place and its options written.
     */
    fun switchTo(targetId: String): SwitchResult {
        var f = load()
        val target = f.profiles.firstOrNull { it.id == targetId } ?: throw IllegalArgumentException("No profile $targetId")
        f.profiles.firstOrNull { it.id == f.active && it.id != targetId }?.let { cur ->
            val now = capture(cur.id, cur.name, cur.starter)
            f = f.copy(profiles = f.profiles.map { if (it.id == cur.id) now else it })
        }
        val r = apply(target)
        save(f.copy(active = target.id))
        return r
    }

    /** Renames files to match [p] and writes its options. Files [p] doesn't know keep their state. */
    fun apply(p: ModProfile): SwitchResult {
        var on = 0; var off = 0
        val missing = ArrayList<String>(); val extra = ArrayList<String>(); val failed = ArrayList<String>()
        for (kind in ContentKind.gameFolder) {
            val want = p.files(kind)
            val have = InstanceFiles.content(gameDir, kind)
            val names = have.map { it.displayName }.toSet()
            want.keys.filter { it !in names }.forEach { missing += it }
            for (c in have) {
                val w = want[c.displayName]
                if (w == null) { extra += c.displayName; continue }
                if (w == c.enabled) continue
                runCatching { InstanceFiles.setEnabled(c, w) }
                    .onSuccess { if (w) on++ else off++ }
                    .onFailure { failed += c.displayName }
            }
        }
        if (p.options.isNotEmpty()) writeOptions(p.options)
        p.shaders?.let { Shaders.write(gameDir, it) }
        return SwitchResult(on, off, missing, extra, failed)
    }

    private fun readOptions(): Map<String, String> {
        val f = File(gameDir, "options.txt")
        if (!f.isFile) return emptyMap()
        return f.readLines().mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it) to l.substring(it + 1) } }.toMap()
    }

    /** Only into an existing options.txt: a partial file before the first start would confuse the game's upgrade of old files. */
    private fun writeOptions(values: Map<String, String>) {
        val f = File(gameDir, "options.txt")
        if (!f.isFile) return
        val left = values.toMutableMap()
        val out = f.readLines().map { l ->
            val k = l.substringBefore(':', "")
            left.remove(k)?.let { "$k:$it" } ?: l
        } + left.map { (k, v) -> "$k:$v" }
        f.writeText(out.joinToString("\n", postfix = "\n"))
    }

    companion object {
        /** The settings a profile remembers besides files: the ones that differ between a light and a pretty setup. */
        val OPTION_KEYS = setOf(
            "resourcePacks", "incompatibleResourcePacks",
            "renderDistance", "simulationDistance", "maxFps", "enableVsync",
            "graphicsMode", "fancyGraphics", "renderClouds", "ao", "entityShadows", "particles",
            "biomeBlendRadius", "mipmapLevels", "entityDistanceScaling",
        )

        val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

        fun newId() = "p-" + UUID.randomUUID().toString().take(8)
    }
}

/** The shader mod's own config: Iris/Oculus (config/iris.properties) or OptiFine (optionsshaders.txt). */
object Shaders {
    fun read(gameDir: File): ShaderState? {
        val iris = File(gameDir, "config/iris.properties")
        if (iris.isFile || hasIris(gameDir)) {
            val p = props(iris)
            return ShaderState(p["enableShaders"]?.toBooleanStrictOrNull() ?: true, p["shaderPack"]?.ifBlank { null })
        }
        val of = File(gameDir, "optionsshaders.txt")
        if (of.isFile) {
            val pack = props(of)["shaderPack"]?.ifBlank { null }
            return ShaderState(pack != null && pack != "OFF" && pack != "(internal)", pack?.takeIf { it != "OFF" })
        }
        return null
    }

    fun write(gameDir: File, s: ShaderState) {
        val iris = File(gameDir, "config/iris.properties")
        if (iris.isFile || hasIris(gameDir)) {
            set(iris, '=', buildMap { put("enableShaders", s.enabled.toString()); s.pack?.let { put("shaderPack", it) } })
            return
        }
        val of = File(gameDir, "optionsshaders.txt")
        if (of.isFile || InstanceFiles.content(gameDir, ContentKind.MODS).any { it.enabled && it.displayName.lowercase().startsWith("optifine") }) {
            set(of, '=', mapOf("shaderPack" to if (s.enabled && s.pack != null) s.pack else "OFF"))
        }
    }

    fun hasIris(gameDir: File) = InstanceFiles.content(gameDir, ContentKind.MODS).any { c ->
        val n = c.displayName.lowercase(); n.startsWith("iris") || n.startsWith("oculus")
    }

    private fun props(f: File): Map<String, String> = if (!f.isFile) emptyMap() else f.readLines()
        .filter { !it.startsWith("#") && '=' in it }.associate { it.substringBefore('=').trim() to it.substringAfter('=').trim() }

    private fun set(f: File, sep: Char, values: Map<String, String>) {
        f.parentFile?.mkdirs()
        val left = values.toMutableMap()
        val lines = if (f.isFile) f.readLines() else emptyList()
        val out = lines.map { l -> val k = l.substringBefore(sep, "").trim(); left.remove(k)?.let { "$k$sep$it" } ?: l } + left.map { (k, v) -> "$k$sep$v" }
        f.writeText(out.joinToString("\n", postfix = "\n"))
    }
}

internal fun String.base() = removeSuffix(DISABLED)
