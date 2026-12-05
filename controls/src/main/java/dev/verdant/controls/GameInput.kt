package dev.verdant.controls

/**
 * Where the control layer sends input. Positions and movement are in screen pixels; the game
 * side scales them to the game's resolution. Keys and buttons are GLFW codes.
 */
interface GameInput {
    fun key(glfw: Int, pressed: Boolean)
    fun char(c: Char)
    fun mouseButton(button: Int, pressed: Boolean)
    fun cursor(x: Float, y: Float)
    fun cursorDelta(dx: Float, dy: Float)
    fun scroll(dx: Double, dy: Double)

    fun tap(glfw: Int) { key(glfw, true); key(glfw, false) }
    fun click(button: Int) { mouseButton(button, true); mouseButton(button, false) }
}

/** GLFW codes used by the control layer. */
object Glfw {
    const val MOUSE_LEFT = 0
    const val MOUSE_RIGHT = 1
    const val MOUSE_MIDDLE = 2
    const val KEY_ENTER = 257
    const val KEY_BACKSPACE = 259
    const val KEY_ESCAPE = 256
    const val KEY_T = 84
    const val KEY_F = 70
    const val KEY_Q = 81

    const val MOD_SHIFT = 0x1
    const val MOD_CONTROL = 0x2
    const val MOD_ALT = 0x4
    const val MOD_SUPER = 0x8

    /** The modifier bit a key sets while held, or 0. */
    fun modifierOf(key: Int): Int = when (key) {
        340, 344 -> MOD_SHIFT
        341, 345 -> MOD_CONTROL
        342, 346 -> MOD_ALT
        343, 347 -> MOD_SUPER
        else -> 0
    }
}

/** Tracks held modifier keys from every source (layout buttons, keyboard, controller). */
class Modifiers {
    private val held = HashMap<Int, Int>()

    /** Updates the state for [key] and returns the modifier bits to send with it. */
    @Synchronized
    fun onKey(key: Int, pressed: Boolean): Int {
        val bit = Glfw.modifierOf(key)
        if (bit != 0) {
            val n = (held[bit] ?: 0) + if (pressed) 1 else -1
            if (n <= 0) held.remove(bit) else held[bit] = n
        }
        return current()
    }

    @Synchronized
    fun current(): Int = held.keys.fold(0) { acc, b -> acc or b }

    @Synchronized
    fun clear() = held.clear()
}
