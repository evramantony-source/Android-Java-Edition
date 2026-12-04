package dev.verdant.launcher.game

import android.view.KeyEvent

/** Android keycode → GLFW key code, for hardware keyboards. Full map; unknown keys return null. */
object AndroidKeys {
    private val map: Map<Int, Int> = buildMap {
        for (i in 0..25) put(KeyEvent.KEYCODE_A + i, 65 + i)
        for (i in 0..9) put(KeyEvent.KEYCODE_0 + i, 48 + i)
        for (i in 0..11) put(KeyEvent.KEYCODE_F1 + i, 290 + i)
        for (i in 0..9) put(KeyEvent.KEYCODE_NUMPAD_0 + i, 320 + i)
        put(KeyEvent.KEYCODE_SPACE, 32); put(KeyEvent.KEYCODE_APOSTROPHE, 39); put(KeyEvent.KEYCODE_COMMA, 44)
        put(KeyEvent.KEYCODE_MINUS, 45); put(KeyEvent.KEYCODE_PERIOD, 46); put(KeyEvent.KEYCODE_SLASH, 47)
        put(KeyEvent.KEYCODE_SEMICOLON, 59); put(KeyEvent.KEYCODE_EQUALS, 61); put(KeyEvent.KEYCODE_LEFT_BRACKET, 91)
        put(KeyEvent.KEYCODE_BACKSLASH, 92); put(KeyEvent.KEYCODE_RIGHT_BRACKET, 93); put(KeyEvent.KEYCODE_GRAVE, 96)
        put(KeyEvent.KEYCODE_ESCAPE, 256); put(KeyEvent.KEYCODE_ENTER, 257); put(KeyEvent.KEYCODE_TAB, 258)
        put(KeyEvent.KEYCODE_DEL, 259); put(KeyEvent.KEYCODE_INSERT, 260); put(KeyEvent.KEYCODE_FORWARD_DEL, 261)
        put(KeyEvent.KEYCODE_DPAD_RIGHT, 262); put(KeyEvent.KEYCODE_DPAD_LEFT, 263); put(KeyEvent.KEYCODE_DPAD_DOWN, 264)
        put(KeyEvent.KEYCODE_DPAD_UP, 265); put(KeyEvent.KEYCODE_PAGE_UP, 266); put(KeyEvent.KEYCODE_PAGE_DOWN, 267)
        put(KeyEvent.KEYCODE_MOVE_HOME, 268); put(KeyEvent.KEYCODE_MOVE_END, 269); put(KeyEvent.KEYCODE_CAPS_LOCK, 280)
        put(KeyEvent.KEYCODE_SCROLL_LOCK, 281); put(KeyEvent.KEYCODE_NUM_LOCK, 282); put(KeyEvent.KEYCODE_SYSRQ, 283)
        put(KeyEvent.KEYCODE_BREAK, 284); put(KeyEvent.KEYCODE_NUMPAD_DOT, 330); put(KeyEvent.KEYCODE_NUMPAD_DIVIDE, 331)
        put(KeyEvent.KEYCODE_NUMPAD_MULTIPLY, 332); put(KeyEvent.KEYCODE_NUMPAD_SUBTRACT, 333); put(KeyEvent.KEYCODE_NUMPAD_ADD, 334)
        put(KeyEvent.KEYCODE_NUMPAD_ENTER, 335); put(KeyEvent.KEYCODE_NUMPAD_EQUALS, 336)
        put(KeyEvent.KEYCODE_SHIFT_LEFT, 340); put(KeyEvent.KEYCODE_CTRL_LEFT, 341); put(KeyEvent.KEYCODE_ALT_LEFT, 342)
        put(KeyEvent.KEYCODE_META_LEFT, 343); put(KeyEvent.KEYCODE_SHIFT_RIGHT, 344); put(KeyEvent.KEYCODE_CTRL_RIGHT, 345)
        put(KeyEvent.KEYCODE_ALT_RIGHT, 346); put(KeyEvent.KEYCODE_META_RIGHT, 347); put(KeyEvent.KEYCODE_MENU, 348)
    }

    fun toGlfw(keyCode: Int): Int? = map[keyCode]
}
