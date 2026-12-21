package dev.verdant.feature.quicksettings

import java.io.File
import java.util.Properties

/**
 * The game options the quick settings panel changes. [key] is the bridge's name (the game's own
 * option name), [optionsTxt] the line in options.txt. Ranges are the game's own (1.19+).
 */
enum class QuickOption(val key: String, val optionsTxt: String, val min: Float, val max: Float, val step: Float) {
    FPS("framerateLimit", "maxFps", 10f, 260f, 10f),
    RENDER_DISTANCE("renderDistance", "renderDistance", 2f, 32f, 1f),
    SIMULATION_DISTANCE("simulationDistance", "simulationDistance", 5f, 32f, 1f),
    GUI_SCALE("guiScale", "guiScale", 0f, 6f, 1f),
    SENSITIVITY("sensitivity", "mouseSensitivity", 0f, 1f, 0.01f);

    /** options.txt / bridge text for a slider value (sensitivity is a 0–1 double, the rest ints). */
    fun format(v: Float): String = if (this == SENSITIVITY) "%.2f".format(java.util.Locale.ROOT, v.coerceIn(min, max)) else v.coerceIn(min, max).toInt().toString()

    fun parse(s: String?): Float? = s?.trim()?.toFloatOrNull()?.coerceIn(min, max)

    companion object {
        /** 260 is the game's "Unlimited". */
        const val FPS_UNLIMITED = 260f
    }
}

/**
 * Changes kept for the next launch, in `<gameDir>/.verdant/quick-settings.properties`: option keys
 * (options.txt names) and `shaders=true|false`. Applied to options.txt and the shader mod's own
 * config just before the next launch, while the game isn't running (the running game would
 * overwrite options.txt when it saves).
 */
class PendingOptions(private val gameDir: File) {
    private val file = File(gameDir, ".verdant/quick-settings.properties")

    fun read(): Map<String, String> {
        if (!file.isFile) return emptyMap()
        val p = Properties()
        runCatching { file.inputStream().use { p.load(it) } }
        return p.stringPropertyNames().associateWith { p.getProperty(it) }
    }

    fun put(changes: Map<String, String>) {
        val all = read() + changes
        file.parentFile?.mkdirs()
        val p = Properties().apply { all.forEach { (k, v) -> setProperty(k, v) } }
        val tmp = File(file.path + ".tmp")
        tmp.outputStream().use { p.store(it, "Quick settings for the next launch") }
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    fun clear() { file.delete() }

    fun remove(key: String) {
        val left = read() - key
        if (left.isEmpty()) clear() else { clear(); put(left) }
    }

    /**
     * Writes the pending changes. Returns what was applied. Without an options.txt yet (the game
     * never started), the changes stay pending: writing a partial options.txt would stop the
     * launcher filling in its phone defaults.
     */
    fun apply(): Map<String, String> {
        val pending = read()
        if (pending.isEmpty()) return emptyMap()
        val options = File(gameDir, "options.txt")
        if (!options.isFile) return emptyMap()
        val opts = pending.filterKeys { k -> QuickOption.entries.any { it.optionsTxt == k } }
        if (opts.isNotEmpty()) writeOptions(options, opts)
        pending["shaders"]?.toBooleanStrictOrNull()?.let { on -> Shaders.setOnDisk(gameDir, on) }
        clear()
        return pending
    }

    companion object {
        /** Launcher-side: the resolution scale chosen in game, applied to the instance's settings. */
        const val RESOLUTION = "verdant.resolutionScale"

        /** Replaces or adds `key:value` lines, keeping every other line and the order. */
        fun writeOptions(file: File, values: Map<String, String>, sep: Char = ':') {
            val lines = file.readLines().toMutableList()
            val left = values.toMutableMap()
            for (i in lines.indices) {
                val k = lines[i].substringBefore(sep, "")
                left.remove(k)?.let { lines[i] = "$k$sep$it" }
            }
            left.forEach { (k, v) -> lines += "$k$sep$v" }
            val tmp = File(file.path + ".qs.tmp")
            tmp.writeText(lines.joinToString("\n") + "\n")
            if (!tmp.renameTo(file)) { file.writeText(tmp.readText()); tmp.delete() }
        }

        fun readOptions(file: File, sep: Char = ':'): Map<String, String> =
            if (!file.isFile) emptyMap()
            else file.readLines().mapNotNull { l -> l.indexOf(sep).takeIf { it > 0 }?.let { l.take(it) to l.substring(it + 1) } }.toMap()
    }
}

/**
 * Shader packs on/off in the mods' own config files, for the next launch: Iris and Oculus
 * (`config/iris.properties`, enableShaders) and OptiFine (`optionsshaders.txt`, shaderPack; the
 * pack that was on is remembered so turning shaders back on restores it).
 */
object Shaders {
    enum class Kind { IRIS, OPTIFINE }

    /** Which shader mod the instance has, from its mods folder or OptiFine's options file. */
    fun detect(gameDir: File): Kind? {
        val mods = File(gameDir, "mods").listFiles().orEmpty().map { it.name.lowercase() }.filter { it.endsWith(".jar") }
        return when {
            mods.any { it.startsWith("iris") || it.startsWith("oculus") } -> Kind.IRIS
            mods.any { it.contains("optifine") } || File(gameDir, "optionsshaders.txt").isFile -> Kind.OPTIFINE
            else -> null
        }
    }

    fun isOnDisk(gameDir: File): Boolean? = when (detect(gameDir)) {
        Kind.IRIS -> readProps(File(gameDir, "config/iris.properties"))["enableShaders"]?.toBooleanStrictOrNull() ?: false
        Kind.OPTIFINE -> PendingOptions.readOptions(File(gameDir, "optionsshaders.txt"), '=')["shaderPack"]?.let { it.isNotBlank() && it != "OFF" && it != "(internal)" } ?: false
        null -> null
    }

    fun setOnDisk(gameDir: File, on: Boolean) {
        when (detect(gameDir)) {
            Kind.IRIS -> {
                val f = File(gameDir, "config/iris.properties")
                val p = Properties()
                if (f.isFile) runCatching { f.inputStream().use { p.load(it) } }
                p.setProperty("enableShaders", on.toString())
                f.parentFile?.mkdirs()
                f.outputStream().use { p.store(it, "Iris config (enableShaders set by Verdant quick settings)") }
            }
            Kind.OPTIFINE -> {
                val f = File(gameDir, "optionsshaders.txt")
                val remember = File(gameDir, ".verdant/optifine-shader-pack.txt")
                val current = PendingOptions.readOptions(f, '=')["shaderPack"]
                if (!on) {
                    if (current != null && current != "OFF") { remember.parentFile?.mkdirs(); remember.writeText(current) }
                    if (f.isFile) PendingOptions.writeOptions(f, mapOf("shaderPack" to "OFF"), '=') else f.writeText("shaderPack=OFF\n")
                } else {
                    val pack = remember.takeIf { it.isFile }?.readText()?.trim()?.ifBlank { null } ?: return
                    if (f.isFile) PendingOptions.writeOptions(f, mapOf("shaderPack" to pack), '=') else f.writeText("shaderPack=$pack\n")
                }
            }
            null -> Unit
        }
    }

    private fun readProps(f: File): Map<String, String> {
        if (!f.isFile) return emptyMap()
        val p = Properties()
        runCatching { f.inputStream().use { p.load(it) } }
        return p.stringPropertyNames().associateWith { p.getProperty(it) }
    }
}
