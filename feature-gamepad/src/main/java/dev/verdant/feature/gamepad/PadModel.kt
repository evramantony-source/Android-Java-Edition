package dev.verdant.feature.gamepad

import android.view.KeyEvent
import dev.verdant.controls.Glfw
import dev.verdant.controls.McOptions
import dev.verdant.controls.PadAction
import kotlinx.serialization.Serializable

/** Which button labels and layout a controller has. */
@Serializable
enum class PadFamily { XBOX, PLAYSTATION, SWITCH, GENERIC }

/**
 * A controller button by the Android key code it sends. Android names face buttons by position
 * (A = bottom, B = right, X = left, Y = top), whatever is printed on them; the triggers arrive as
 * axes and the d-pad as hat axes, which GamepadInput turns into the L2/R2 and DPAD_* codes.
 */
@Serializable
enum class PadButton(val keyCode: Int) {
    A(KeyEvent.KEYCODE_BUTTON_A), B(KeyEvent.KEYCODE_BUTTON_B), X(KeyEvent.KEYCODE_BUTTON_X), Y(KeyEvent.KEYCODE_BUTTON_Y),
    L1(KeyEvent.KEYCODE_BUTTON_L1), R1(KeyEvent.KEYCODE_BUTTON_R1), L2(KeyEvent.KEYCODE_BUTTON_L2), R2(KeyEvent.KEYCODE_BUTTON_R2),
    L3(KeyEvent.KEYCODE_BUTTON_THUMBL), R3(KeyEvent.KEYCODE_BUTTON_THUMBR),
    START(KeyEvent.KEYCODE_BUTTON_START), SELECT(KeyEvent.KEYCODE_BUTTON_SELECT),
    UP(KeyEvent.KEYCODE_DPAD_UP), DOWN(KeyEvent.KEYCODE_DPAD_DOWN), LEFT(KeyEvent.KEYCODE_DPAD_LEFT), RIGHT(KeyEvent.KEYCODE_DPAD_RIGHT);

    companion object {
        private val byCode = entries.associateBy { it.keyCode }
        fun of(keyCode: Int): PadButton? = byCode[keyCode]
    }
}

/**
 * What a button does. Game actions follow the player's own key bindings in options.txt
 * ([option] with the game's default as fallback), so a rebind in Minecraft's Controls screen
 * still works from the controller.
 */
@Serializable
enum class PadCommand(val option: String? = null, private val key: Int = 0, private val mouse: Int = -1, private val scroll: Int = 0, val menu: Boolean = false) {
    NONE,
    JUMP("key_key.jump", 32), SNEAK("key_key.sneak", 340), SPRINT("key_key.sprint", 341),
    ATTACK(mouse = Glfw.MOUSE_LEFT), USE(mouse = Glfw.MOUSE_RIGHT), PICK_BLOCK(mouse = Glfw.MOUSE_MIDDLE),
    INVENTORY("key_key.inventory", 69), DROP("key_key.drop", Glfw.KEY_Q), SWAP_HANDS("key_key.swapOffhand", Glfw.KEY_F),
    HOTBAR_PREV(scroll = 1), HOTBAR_NEXT(scroll = -1),
    CHAT("key_key.chat", Glfw.KEY_T), COMMAND("key_key.command", 47), PLAYER_LIST("key_key.playerlist", 258),
    ADVANCEMENTS("key_key.advancements", 76), PERSPECTIVE("key_key.togglePerspective", 294),
    HIDE_HUD(key = 290), SCREENSHOT("key_key.screenshot", 291), DEBUG(key = 292), PAUSE(key = Glfw.KEY_ESCAPE),
    MENU_CLICK(mouse = Glfw.MOUSE_LEFT, menu = true), MENU_RIGHT_CLICK(mouse = Glfw.MOUSE_RIGHT, menu = true),
    MENU_BACK(key = Glfw.KEY_ESCAPE, menu = true), MENU_SHIFT(key = 340, menu = true), MENU_TAB(key = 258, menu = true),
    MENU_UP(key = 265, menu = true), MENU_DOWN(key = 264, menu = true), MENU_LEFT(key = 263, menu = true), MENU_RIGHT(key = 262, menu = true),
    SCROLL_UP(scroll = 1, menu = true), SCROLL_DOWN(scroll = -1, menu = true);

    /** The input this sends, with the player's key bindings from [options] (null = defaults). */
    fun action(options: McOptions?): PadAction? = when {
        this == NONE -> null
        mouse >= 0 -> PadAction.Mouse(mouse)
        scroll != 0 -> PadAction.Scroll(scroll)
        option != null -> PadAction.Key(options?.key(option, key) ?: key)
        else -> PadAction.Key(key)
    }

    companion object {
        /** Commands offered for buttons in game, then in menus (the remapping list). */
        val forGame = entries.filter { !it.menu }
        val forMenu = listOf(NONE) + entries.filter { it.menu } + listOf(INVENTORY, CHAT, PLAYER_LIST, SCREENSHOT, HIDE_HUD, DEBUG)
    }
}

/**
 * A controller profile: what each button does in game and in menus, plus the stick settings.
 * Built-in presets have ids starting with [PadPresets.BUILTIN] and can't be edited, only copied.
 */
@Serializable
data class PadProfile(
    val id: String,
    val name: String,
    val family: PadFamily,
    val game: Map<PadButton, PadCommand>,
    val menu: Map<PadButton, PadCommand>,
    /** 100 = 10% of the stick's travel ignored (or the controller's own flat range, if larger). */
    val deadZone: Int = 100,
    val cameraSensitivity: Int = 100,
    val cursorSensitivity: Int = 100,
    val invertY: Boolean = false,
    /** For controllers that report A/B and X/Y by their printed label instead of by position. */
    val swapFaceButtons: Boolean = false,
) {
    val builtIn get() = id.startsWith(PadPresets.BUILTIN)

    /** The command for an incoming key code, after the face-button swap. */
    fun command(keyCode: Int, inGame: Boolean): PadCommand? {
        val b = PadButton.of(swapped(keyCode)) ?: return null
        return (if (inGame) game else menu)[b]?.takeIf { it != PadCommand.NONE }
    }

    /** Which physical code (as Android reports it) a mapped button is, after the swap. */
    fun swapped(keyCode: Int): Int = if (!swapFaceButtons) keyCode else when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> KeyEvent.KEYCODE_BUTTON_B
        KeyEvent.KEYCODE_BUTTON_B -> KeyEvent.KEYCODE_BUTTON_A
        KeyEvent.KEYCODE_BUTTON_X -> KeyEvent.KEYCODE_BUTTON_Y
        KeyEvent.KEYCODE_BUTTON_Y -> KeyEvent.KEYCODE_BUTTON_X
        else -> keyCode
    }

    /** The first button that does [c] in that context, for prompts. */
    fun buttonFor(c: PadCommand, inGame: Boolean): PadButton? = (if (inGame) game else menu).entries.firstOrNull { it.value == c }?.key
}

/** Built-in layouts, one per family. */
object PadPresets {
    const val BUILTIN = "builtin:"

    /** Zalith Launcher 2's default mapping, which the launcher used before presets (GamepadInput.mapKey). */
    val GAME = mapOf(
        PadButton.A to PadCommand.JUMP, PadButton.B to PadCommand.SNEAK, PadButton.X to PadCommand.HIDE_HUD, PadButton.Y to PadCommand.INVENTORY,
        PadButton.START to PadCommand.PAUSE, PadButton.SELECT to PadCommand.PICK_BLOCK,
        PadButton.L1 to PadCommand.HOTBAR_PREV, PadButton.R1 to PadCommand.HOTBAR_NEXT,
        PadButton.L2 to PadCommand.USE, PadButton.R2 to PadCommand.ATTACK,
        PadButton.UP to PadCommand.PERSPECTIVE, PadButton.LEFT to PadCommand.SWAP_HANDS,
        PadButton.DOWN to PadCommand.DROP, PadButton.RIGHT to PadCommand.CHAT,
        PadButton.L3 to PadCommand.SPRINT,
    )
    val MENU = mapOf(
        PadButton.A to PadCommand.MENU_CLICK, PadButton.B to PadCommand.MENU_BACK, PadButton.START to PadCommand.MENU_BACK,
        PadButton.SELECT to PadCommand.MENU_TAB, PadButton.X to PadCommand.MENU_RIGHT_CLICK,
        PadButton.L1 to PadCommand.SCROLL_UP, PadButton.R1 to PadCommand.SCROLL_DOWN,
        PadButton.R2 to PadCommand.MENU_CLICK, PadButton.L2 to PadCommand.MENU_RIGHT_CLICK,
        PadButton.UP to PadCommand.MENU_UP, PadButton.DOWN to PadCommand.MENU_DOWN,
        PadButton.LEFT to PadCommand.MENU_LEFT, PadButton.RIGHT to PadCommand.MENU_RIGHT,
    )

    /** Nintendo's convention: the button labelled A (on the right) confirms and jumps, B (bottom) goes back. */
    private fun swapAB(m: Map<PadButton, PadCommand>) = m.mapKeys { (b, _) -> when (b) { PadButton.A -> PadButton.B; PadButton.B -> PadButton.A; else -> b } }

    val xbox = PadProfile("${BUILTIN}xbox", "Xbox", PadFamily.XBOX, GAME, MENU)
    val playstation = PadProfile("${BUILTIN}playstation", "PlayStation", PadFamily.PLAYSTATION, GAME, MENU)
    val switch = PadProfile("${BUILTIN}switch", "Switch Pro", PadFamily.SWITCH, swapAB(GAME), swapAB(MENU))
    val generic = PadProfile("${BUILTIN}generic", "Android gamepad", PadFamily.GENERIC, GAME, MENU)
    val all = listOf(xbox, playstation, switch, generic)

    fun forFamily(f: PadFamily) = when (f) {
        PadFamily.XBOX -> xbox
        PadFamily.PLAYSTATION -> playstation
        PadFamily.SWITCH -> switch
        PadFamily.GENERIC -> generic
    }
}

/** Recognises a controller from its USB/Bluetooth vendor id and name. */
object PadDetect {
    const val MICROSOFT = 0x045E
    const val SONY = 0x054C
    const val NINTENDO = 0x057E

    fun family(vendorId: Int, name: String?): PadFamily {
        when (vendorId) {
            MICROSOFT -> return PadFamily.XBOX
            SONY -> return PadFamily.PLAYSTATION
            NINTENDO -> return PadFamily.SWITCH
        }
        val n = name.orEmpty().lowercase()
        return when {
            "xbox" in n || "x-box" in n -> PadFamily.XBOX
            "dualsense" in n || "dualshock" in n || "playstation" in n || n == "wireless controller" || "ps4" in n || "ps5" in n -> PadFamily.PLAYSTATION
            "pro controller" in n || "joy-con" in n || "nintendo" in n || "switch" in n -> PadFamily.SWITCH
            else -> PadFamily.GENERIC
        }
    }
}

/** Glyph text for a button on a family's controller, for prompts and the remapping screen. */
object PadLabels {
    /**
     * The label printed on the button at [b]'s position (profiles map buttons by position; a
     * profile's face-button swap only corrects controllers that report by label). Nintendo's
     * labels are mirrored: A on the right, B at the bottom.
     */
    fun label(b: PadButton, f: PadFamily): String {
        val face = when (f) {
            PadFamily.PLAYSTATION -> mapOf(PadButton.A to "✕", PadButton.B to "○", PadButton.X to "□", PadButton.Y to "△")
            PadFamily.SWITCH -> mapOf(PadButton.A to "B", PadButton.B to "A", PadButton.X to "Y", PadButton.Y to "X")
            else -> mapOf(PadButton.A to "A", PadButton.B to "B", PadButton.X to "X", PadButton.Y to "Y")
        }
        face[b]?.let { return it }
        return when (b) {
            PadButton.L1 -> when (f) { PadFamily.XBOX -> "LB"; PadFamily.SWITCH -> "L"; else -> "L1" }
            PadButton.R1 -> when (f) { PadFamily.XBOX -> "RB"; PadFamily.SWITCH -> "R"; else -> "R1" }
            PadButton.L2 -> when (f) { PadFamily.XBOX -> "LT"; PadFamily.SWITCH -> "ZL"; else -> "L2" }
            PadButton.R2 -> when (f) { PadFamily.XBOX -> "RT"; PadFamily.SWITCH -> "ZR"; else -> "R2" }
            PadButton.L3 -> if (f == PadFamily.XBOX) "LS" else "L3"
            PadButton.R3 -> if (f == PadFamily.XBOX) "RS" else "R3"
            PadButton.START -> when (f) { PadFamily.XBOX -> "☰"; PadFamily.PLAYSTATION -> "Options"; PadFamily.SWITCH -> "+"; else -> "Start" }
            PadButton.SELECT -> when (f) { PadFamily.XBOX -> "⧉"; PadFamily.PLAYSTATION -> "Create"; PadFamily.SWITCH -> "−"; else -> "Select" }
            PadButton.UP -> "↑"
            PadButton.DOWN -> "↓"
            PadButton.LEFT -> "←"
            PadButton.RIGHT -> "→"
            else -> b.name
        }
    }

    /** The glyph colour as ARGB, or null for the neutral style. */
    fun color(b: PadButton, f: PadFamily): Long? = when (f) {
        PadFamily.XBOX -> when (b) { PadButton.A -> 0xFF3FA34D; PadButton.B -> 0xFFD9443A; PadButton.X -> 0xFF2F7FD8; PadButton.Y -> 0xFFE8B321; else -> null }
        PadFamily.PLAYSTATION -> when (b) { PadButton.A -> 0xFF7DA7E8; PadButton.B -> 0xFFE8676B; PadButton.X -> 0xFFD889C9; PadButton.Y -> 0xFF4FC6A6; else -> null }
        else -> null
    }
}
