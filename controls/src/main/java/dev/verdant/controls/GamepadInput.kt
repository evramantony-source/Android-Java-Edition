package dev.verdant.controls

import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import dev.verdant.core.model.ControlSettings
import dev.verdant.core.model.GamepadMode
import kotlin.math.abs
import kotlin.math.max

/** What a controller button does. */
sealed interface PadAction {
    data class Key(val glfw: Int) : PadAction
    data class Mouse(val button: Int) : PadAction
    data class Scroll(val steps: Int) : PadAction
}

/**
 * A controller mapping from outside this module (the controller presets feature). Null from
 * [GamepadInput]'s `mapping` means the built-in Zalith mapping and the [ControlSettings] sliders.
 */
interface PadMapping {
    /** What [code] (an Android key code; triggers arrive as L2/R2, the d-pad as DPAD_*) does, or null. */
    fun map(code: Int, inGame: Boolean): PadAction?
    val deadZone: Int
    val cameraSensitivity: Int
    val cursorSensitivity: Int
    val invertY: Boolean
}

/**
 * Controller support with Zalith Launcher 2's default mapping (GamepadMap): A jump, B sneak,
 * Y inventory, X hide HUD, Start pause, Select pick block, bumpers change slot, triggers use
 * and attack, d-pad F5 / swap hands / drop / chat, left stick walks, right stick looks.
 * In menus A clicks, B goes back, and either stick moves the pointer.
 */
class GamepadInput(
    private val input: GameInput,
    private val settings: () -> ControlSettings,
    private val grabbing: () -> Boolean,
    private val options: McOptions,
    /** Moves the virtual pointer in menus by screen pixels. */
    private val movePointer: (dx: Float, dy: Float) -> Unit,
    /** Called whenever the controller is used, so touch-only layout layers can hide. */
    private val onUsed: () -> Unit,
    /** The controller preset in use, or null for the built-in mapping. Read on every event. */
    private val mapping: () -> PadMapping? = { null },
) {
    private val held = HashMap<Int, PadAction>()
    private val sticks = FloatArray(4)
    private var lt = false
    private var rt = false
    private var hatX = 0
    private var hatY = 0
    private val walk = BooleanArray(4)

    val enabled get() = settings().gamepad != GamepadMode.OFF

    /** True while a stick is pushed, so the caller keeps calling [tick]. */
    val moving get() = sticks.any { abs(it) > 0f }

    fun handlesKey(e: KeyEvent): Boolean = enabled && isPad(e.source) && resolve(e.keyCode, grabbing()) != null

    fun onKey(e: KeyEvent): Boolean {
        if (!enabled || !isPad(e.source)) return false
        if (e.repeatCount > 0) return resolve(e.keyCode, grabbing()) != null
        onUsed()
        return when (e.action) {
            KeyEvent.ACTION_DOWN -> { val a = resolve(e.keyCode, grabbing()) ?: return false; held[e.keyCode] = a; press(a, true); true }
            KeyEvent.ACTION_UP -> { val a = held.remove(e.keyCode) ?: return resolve(e.keyCode, grabbing()) != null; press(a, false); true }
            else -> false
        }
    }

    fun onMotion(e: MotionEvent): Boolean {
        if (!enabled || !isPad(e.source) || e.action != MotionEvent.ACTION_MOVE) return false
        onUsed()
        val dev = e.device
        sticks[0] = axis(e, dev, MotionEvent.AXIS_X); sticks[1] = axis(e, dev, MotionEvent.AXIS_Y)
        sticks[2] = axis(e, dev, MotionEvent.AXIS_Z); sticks[3] = axis(e, dev, MotionEvent.AXIS_RZ)
        val ltNow = max(e.getAxisValue(MotionEvent.AXIS_LTRIGGER), e.getAxisValue(MotionEvent.AXIS_BRAKE)) > 0.5f
        val rtNow = max(e.getAxisValue(MotionEvent.AXIS_RTRIGGER), e.getAxisValue(MotionEvent.AXIS_GAS)) > 0.5f
        if (ltNow != lt) { lt = ltNow; trigger(KeyEvent.KEYCODE_BUTTON_L2, ltNow) }
        if (rtNow != rt) { rt = rtNow; trigger(KeyEvent.KEYCODE_BUTTON_R2, rtNow) }
        val hx = e.getAxisValue(MotionEvent.AXIS_HAT_X).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
        val hy = e.getAxisValue(MotionEvent.AXIS_HAT_Y).let { if (it > 0.5f) 1 else if (it < -0.5f) -1 else 0 }
        if (hx != hatX) { if (hatX != 0) trigger(hatKey(hatX, true), false); hatX = hx; if (hx != 0) trigger(hatKey(hx, true), true) }
        if (hy != hatY) { if (hatY != 0) trigger(hatKey(hatY, false), false); hatY = hy; if (hy != 0) trigger(hatKey(hy, false), true) }
        updateWalk()
        return true
    }

    /** Applies stick movement for one frame of [dtMs] milliseconds. */
    fun tick(dtMs: Float) {
        if (!enabled) return
        val s = settings()
        val m = mapping()
        val f = dtMs / 16f
        if (grabbing()) {
            val k = CAMERA_SPEED * (m?.cameraSensitivity ?: s.gamepadCameraSensitivity) / 100f * f
            val ky = if (m?.invertY == true) -k else k
            if (sticks[2] != 0f || sticks[3] != 0f) input.cursorDelta(sticks[2] * k, sticks[3] * ky)
        } else {
            val k = CURSOR_SPEED * (m?.cursorSensitivity ?: s.gamepadCursorSensitivity) / 100f * f
            val dx = sticks[0] + sticks[2]
            val dy = sticks[1] + sticks[3]
            if (dx != 0f || dy != 0f) movePointer(dx * k, dy * k)
        }
        updateWalk()
    }

    /** Releases everything, e.g. when the controller disconnects or the game loses focus. */
    fun reset() {
        held.values.forEach { press(it, false) }
        held.clear()
        sticks.fill(0f); lt = false; rt = false; hatX = 0; hatY = 0
        updateWalk()
    }

    private fun resolve(code: Int, inGame: Boolean): PadAction? {
        val m = mapping() ?: return mapKey(code, inGame)
        return runCatching { m.map(code, inGame) }.getOrNull()
    }

    private fun trigger(code: Int, down: Boolean) {
        if (down) { val a = resolve(code, grabbing()) ?: return; held[code] = a; press(a, true) }
        else held.remove(code)?.let { press(it, false) }
    }

    private fun hatKey(v: Int, x: Boolean) = when {
        x && v > 0 -> KeyEvent.KEYCODE_DPAD_RIGHT
        x -> KeyEvent.KEYCODE_DPAD_LEFT
        v > 0 -> KeyEvent.KEYCODE_DPAD_DOWN
        else -> KeyEvent.KEYCODE_DPAD_UP
    }

    /** Left stick → the player's walk keys while in game. */
    private fun updateWalk() {
        val inGame = grabbing() && enabled
        val want = booleanArrayOf(
            inGame && sticks[1] < -WALK, inGame && sticks[0] < -WALK,
            inGame && sticks[1] > WALK, inGame && sticks[0] > WALK,
        )
        for (i in 0..3) if (want[i] != walk[i]) {
            walk[i] = want[i]
            input.key(options.key(WALK_KEYS[i].first, WALK_KEYS[i].second), want[i])
        }
    }

    private fun press(a: PadAction, down: Boolean) = when (a) {
        is PadAction.Key -> input.key(a.glfw, down)
        is PadAction.Mouse -> input.mouseButton(a.button, down)
        is PadAction.Scroll -> if (down) input.scroll(0.0, a.steps.toDouble()) else Unit
    }

    private fun axis(e: MotionEvent, dev: InputDevice?, axis: Int): Float {
        val v = e.getAxisValue(axis)
        val flat = dev?.getMotionRange(axis, e.source)?.flat ?: 0f
        val dead = max(flat, 0.1f) * (mapping()?.deadZone ?: settings().gamepadDeadZone) / 100f
        return if (abs(v) < dead) 0f else v
    }

    companion object {
        const val CAMERA_SPEED = 14f
        const val CURSOR_SPEED = 12f
        private const val WALK = 0.45f
        private val WALK_KEYS = listOf("key_key.forward" to 87, "key_key.left" to 65, "key_key.back" to 83, "key_key.right" to 68)

        fun isPad(source: Int) = source and InputDevice.SOURCE_GAMEPAD == InputDevice.SOURCE_GAMEPAD ||
            source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK

        /** Zalith's default mapping; null = not used. Pure, for tests. */
        fun mapKey(code: Int, inGame: Boolean): PadAction? = if (inGame) when (code) {
            KeyEvent.KEYCODE_BUTTON_A -> PadAction.Key(32)
            KeyEvent.KEYCODE_BUTTON_B -> PadAction.Key(340)
            KeyEvent.KEYCODE_BUTTON_X -> PadAction.Key(290)
            KeyEvent.KEYCODE_BUTTON_Y -> PadAction.Key(69)
            KeyEvent.KEYCODE_BUTTON_START -> PadAction.Key(Glfw.KEY_ESCAPE)
            KeyEvent.KEYCODE_BUTTON_SELECT -> PadAction.Mouse(Glfw.MOUSE_MIDDLE)
            KeyEvent.KEYCODE_BUTTON_L1 -> PadAction.Scroll(1)
            KeyEvent.KEYCODE_BUTTON_R1 -> PadAction.Scroll(-1)
            KeyEvent.KEYCODE_BUTTON_L2 -> PadAction.Mouse(Glfw.MOUSE_RIGHT)
            KeyEvent.KEYCODE_BUTTON_R2 -> PadAction.Mouse(Glfw.MOUSE_LEFT)
            KeyEvent.KEYCODE_DPAD_UP -> PadAction.Key(294)
            KeyEvent.KEYCODE_DPAD_LEFT -> PadAction.Key(Glfw.KEY_F)
            KeyEvent.KEYCODE_DPAD_DOWN -> PadAction.Key(Glfw.KEY_Q)
            KeyEvent.KEYCODE_DPAD_RIGHT -> PadAction.Key(Glfw.KEY_T)
            KeyEvent.KEYCODE_BUTTON_THUMBL -> PadAction.Key(341)
            else -> null
        } else when (code) {
            KeyEvent.KEYCODE_BUTTON_A -> PadAction.Mouse(Glfw.MOUSE_LEFT)
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_START -> PadAction.Key(Glfw.KEY_ESCAPE)
            KeyEvent.KEYCODE_BUTTON_SELECT -> PadAction.Key(258)
            KeyEvent.KEYCODE_BUTTON_X -> PadAction.Mouse(Glfw.MOUSE_RIGHT)
            KeyEvent.KEYCODE_BUTTON_L1 -> PadAction.Scroll(1)
            KeyEvent.KEYCODE_BUTTON_R1 -> PadAction.Scroll(-1)
            KeyEvent.KEYCODE_BUTTON_R2 -> PadAction.Mouse(Glfw.MOUSE_LEFT)
            KeyEvent.KEYCODE_BUTTON_L2 -> PadAction.Mouse(Glfw.MOUSE_RIGHT)
            KeyEvent.KEYCODE_DPAD_UP -> PadAction.Key(265)
            KeyEvent.KEYCODE_DPAD_DOWN -> PadAction.Key(264)
            KeyEvent.KEYCODE_DPAD_LEFT -> PadAction.Key(263)
            KeyEvent.KEYCODE_DPAD_RIGHT -> PadAction.Key(262)
            else -> null
        }
    }
}
