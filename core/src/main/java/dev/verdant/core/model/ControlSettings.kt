package dev.verdant.core.model

import kotlinx.serialization.Serializable

/** How a finger moves the on-screen mouse while the game shows a menu (Zalith's MouseControlMode). */
@Serializable
enum class MouseMode {
    /** Like a touchpad: the pointer moves by the finger's movement; tap clicks where the pointer is. */
    SLIDE,
    /** The pointer jumps to the finger; tap clicks there, drag holds the left button. */
    CLICK,
}

/** A mouse button a touch gesture presses in game (Zalith's GestureActionType). */
@Serializable
enum class GestureButton(val glfw: Int) { LEFT(0), RIGHT(1), MIDDLE(2) }

@Serializable
enum class HotbarRule { AUTO, CUSTOM, OFF }

/** Half of the screen where touches don't move the virtual mouse (Zalith's MouseTouchBlockMode). */
@Serializable
enum class TouchBlock { NONE, LEFT, RIGHT }

@Serializable
enum class GamepadMode {
    /** Buttons and sticks become keys and mouse movement (the default mapping). */
    MAPPED,
    /** Off: the launcher ignores controllers. */
    OFF,
}

/**
 * Touch, mouse, controller and in-game overlay settings, shared by the launcher and the game
 * process through `controls/settings.json` (Zalith's ControlSettings and GameUiSettings).
 * Ranges follow upstream.
 */
@Serializable
data class ControlSettings(
    /** Layout file name in `controls/layouts/`; empty = the default layout. */
    val layout: String = "",
    /** 0–100 %. */
    val opacity: Int = 100,
    val vibrate: Boolean = true,
    /** 10–100 ms. */
    val vibrateMs: Int = 30,

    val mouseMode: MouseMode = MouseMode.SLIDE,
    /** Pointer speed in menus, 25–300 %. */
    val cursorSensitivity: Int = 100,
    /** Camera speed when dragging in game, 25–300 %. */
    val captureSensitivity: Int = 100,
    /** Pointer size, 5–50 dp. */
    val mouseSize: Int = 24,
    val hideMouse: Boolean = false,
    /** Long press for the left button in SLIDE mode, 100–1000 ms. */
    val mouseLongPressMs: Int = 300,
    /** Tap and long press click in menus (SLIDE mode). */
    val mouseClick: Boolean = true,
    /** Ignore mouse touches on one half of the screen, against accidental input. */
    val mouseTouchBlock: TouchBlock = TouchBlock.NONE,

    /** In game: tap and long press on the screen press mouse buttons. */
    val gestures: Boolean = false,
    val gestureTap: GestureButton = GestureButton.RIGHT,
    val gestureLongPress: GestureButton = GestureButton.LEFT,
    /** 100–1000 ms. */
    val gestureLongPressMs: Int = 300,
    /** Two fingers dragged together scroll in menus. */
    val scrollGesture: Boolean = true,

    val hotbar: HotbarRule = HotbarRule.AUTO,
    /** CUSTOM size as ‰ of the screen width and height (0–1000). */
    val hotbarWidth: Int = 500,
    val hotbarHeight: Int = 100,
    /** Double tap on the hotbar swaps hands; long press drops the item. */
    val hotbarDoubleTap: Boolean = true,
    val hotbarLongPress: Boolean = true,
    val hotbarLongPressMs: Int = 300,

    val gyroscope: Boolean = false,
    /** 25–300 %. */
    val gyroSensitivity: Int = 100,
    val gyroInvertX: Boolean = false,
    val gyroInvertY: Boolean = false,
    /** Averages the last few readings. */
    val gyroSmoothing: Boolean = true,
    /** Time between gyroscope readings, 5–50 ms. */
    val gyroSampleMs: Int = 16,

    /** A physical mouse is captured while the game hides the cursor. */
    val physicalMouse: Boolean = true,

    val gamepad: GamepadMode = GamepadMode.MAPPED,
    /** Stick dead zone, 50–200 % of the controller's own. */
    val gamepadDeadZone: Int = 100,
    /** 25–300 %. */
    val gamepadCameraSensitivity: Int = 100,
    val gamepadCursorSensitivity: Int = 100,

    val showFps: Boolean = true,
    val showMemory: Boolean = false,
    /** Performance overlay: FPS chart, frame time, RAM, battery and thermal status. */
    val perfOverlay: Boolean = false,
    /** Debug: show each touch's screen position, the game coordinates it maps to and the surface size. */
    val touchDebug: Boolean = false,
    val showMenuBall: Boolean = true,
    /** 20–100 %. */
    val menuBallOpacity: Int = 100,
    /** Menu ball position as a fraction of the screen, so it survives rotation. */
    val menuBallX: Float = 0.02f,
    val menuBallY: Float = 0.35f,
    /** In-game log text size in sp, 8–20. */
    val logTextSize: Int = 12,
    /** Show a zoomed copy of the game above the keyboard when the keyboard covers it. */
    val imeMagnifier: Boolean = true,
)
