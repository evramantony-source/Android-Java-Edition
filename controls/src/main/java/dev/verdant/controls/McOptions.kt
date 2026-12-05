package dev.verdant.controls

import com.movtery.inputmap.keycodes.MinecraftKeyBindingMapper
import java.io.File

/**
 * The parts of the game's `options.txt` the controls need: GUI scale and key bindings. Read
 * again when the file changes (the game writes it when the player leaves the options screen).
 */
class McOptions(private val gameDir: File) {
    private var stamp = -1L
    private var values: Map<String, String> = emptyMap()

    private fun current(): Map<String, String> {
        val f = File(gameDir, "options.txt")
        val t = if (f.isFile) f.lastModified() else 0L
        if (t != stamp) {
            stamp = t
            values = if (t == 0L) emptyMap() else runCatching { parse(f.readText()) }.getOrDefault(emptyMap())
        }
        return values
    }

    /** The GLFW key bound to [option] (e.g. "key_key.hotbar.1"), or [default]. */
    fun key(option: String, default: Int): Int {
        val v = current()[option] ?: return default
        return MinecraftKeyBindingMapper.getGlfwKeycode(v)?.toInt() ?: default
    }

    /** The GUI scale the game uses at [width]×[height] game pixels. */
    fun guiScale(width: Int, height: Int): Int = guiScale(current()["guiScale"]?.toIntOrNull() ?: 0, width, height)

    companion object {
        fun parse(text: String): Map<String, String> = text.lineSequence()
            .mapNotNull { l -> l.indexOf(':').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() } }
            .toMap()

        /** Minecraft's rule: the largest scale where the screen is at least 320×240 GUI pixels, capped by the setting (0 = auto). */
        fun guiScale(setting: Int, width: Int, height: Int): Int {
            val max = minOf(width / 320, height / 240).coerceAtLeast(1)
            return if (setting <= 0 || setting > max) max else setting
        }

        val HOTBAR = (1..9).map { "key_key.hotbar.$it" to (48 + it) }
        const val SWAP_HANDS = "key_key.swapOffhand"
        const val DROP = "key_key.drop"
        const val CHAT = "key_key.chat"
    }
}
