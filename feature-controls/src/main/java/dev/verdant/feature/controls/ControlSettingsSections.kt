package dev.verdant.feature.controls

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.verdant.core.model.ControlSettings
import dev.verdant.core.model.GamepadMode
import dev.verdant.core.model.GestureButton
import dev.verdant.core.model.HotbarRule
import dev.verdant.core.model.MouseMode
import dev.verdant.core.model.TouchBlock
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.SliderRow
import dev.verdant.ui.components.SwitchRow
import dev.verdant.ui.components.VerdantCard

/** Applies a change to the control settings. */
typealias ControlUpdate = ((ControlSettings) -> ControlSettings) -> Unit

/** The sections of control settings, shared by the launcher's Controls page and the in-game menu. */
enum class ControlSection { GENERAL, OVERLAY, MOUSE, GESTURES, HOTBAR, GYRO, PHYSICAL, GAMEPAD }

private fun pct(v: Int) = "$v%"
private fun ms(v: Int) = "$v ms"

@Composable
fun ControlSection.title(): String = stringResource(
    when (this) {
        ControlSection.GENERAL -> R.string.c_s_general
        ControlSection.OVERLAY -> R.string.c_s_overlay
        ControlSection.MOUSE -> R.string.c_s_mouse
        ControlSection.GESTURES -> R.string.c_s_gestures
        ControlSection.HOTBAR -> R.string.c_s_hotbar
        ControlSection.GYRO -> R.string.c_s_gyro
        ControlSection.PHYSICAL -> R.string.c_s_physical
        ControlSection.GAMEPAD -> R.string.c_s_gamepad
    },
)

/** Every section as titled cards (the launcher's settings tab). */
@Composable
fun ControlSettingsList(s: ControlSettings, update: ControlUpdate, gyroAvailable: Boolean) {
    ControlSection.entries.forEach { section ->
        SectionTitle(section.title())
        VerdantCard(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
            Column { ControlSectionContent(section, s, update, gyroAvailable) }
        }
    }
}

@Composable
fun ControlSectionContent(section: ControlSection, s: ControlSettings, update: ControlUpdate, gyroAvailable: Boolean) {
    when (section) {
        ControlSection.GENERAL -> {
            SliderRow(stringResource(R.string.c_opacity), s.opacity, 0..100, { v -> update { it.copy(opacity = v) } }, format = ::pct)
            SwitchRow(stringResource(R.string.c_vibrate), s.vibrate, { v -> update { it.copy(vibrate = v) } })
            if (s.vibrate) SliderRow(stringResource(R.string.c_vibrate_ms), s.vibrateMs, 10..100, { v -> update { it.copy(vibrateMs = v) } }, step = 5, format = ::ms)
        }
        ControlSection.OVERLAY -> {
            SwitchRow(stringResource(R.string.c_show_fps), s.showFps, { v -> update { it.copy(showFps = v) } })
            SwitchRow(stringResource(R.string.c_show_memory), s.showMemory, { v -> update { it.copy(showMemory = v) } })
            SwitchRow(stringResource(R.string.c_perf_overlay), s.perfOverlay, { v -> update { it.copy(perfOverlay = v) } }, summary = stringResource(R.string.c_perf_overlay_sum))
            SwitchRow(stringResource(R.string.c_touch_debug), s.touchDebug, { v -> update { it.copy(touchDebug = v) } }, summary = stringResource(R.string.c_touch_debug_sum))
            SwitchRow(stringResource(R.string.c_show_menu_ball), s.showMenuBall, { v -> update { it.copy(showMenuBall = v) } }, summary = stringResource(R.string.c_show_menu_ball_sum))
            if (s.showMenuBall) SliderRow(stringResource(R.string.c_menu_ball_opacity), s.menuBallOpacity, 20..100, { v -> update { it.copy(menuBallOpacity = v) } }, step = 5, format = ::pct)
            SliderRow(stringResource(R.string.c_log_text_size), s.logTextSize, 8..20, { v -> update { it.copy(logTextSize = v) } }, format = { "$it sp" })
            SwitchRow(stringResource(R.string.c_ime_magnifier), s.imeMagnifier, { v -> update { it.copy(imeMagnifier = v) } }, summary = stringResource(R.string.c_ime_magnifier_sum))
        }
        ControlSection.MOUSE -> {
            ChoiceRow(stringResource(R.string.c_mouse_mode), s.mouseMode, listOf(
                MouseMode.SLIDE to stringResource(R.string.c_mouse_slide),
                MouseMode.CLICK to stringResource(R.string.c_mouse_click),
            ), { v -> update { it.copy(mouseMode = v) } })
            SliderRow(stringResource(R.string.c_cursor_sensitivity), s.cursorSensitivity, 25..300, { v -> update { it.copy(cursorSensitivity = v) } }, step = 5, format = ::pct)
            SliderRow(stringResource(R.string.c_capture_sensitivity), s.captureSensitivity, 25..300, { v -> update { it.copy(captureSensitivity = v) } }, step = 5, format = ::pct, summary = stringResource(R.string.c_capture_sensitivity_sum))
            SliderRow(stringResource(R.string.c_mouse_size), s.mouseSize, 5..50, { v -> update { it.copy(mouseSize = v) } }, format = { "$it dp" })
            SwitchRow(stringResource(R.string.c_hide_mouse), s.hideMouse, { v -> update { it.copy(hideMouse = v) } })
            if (s.mouseMode == MouseMode.SLIDE) {
                SwitchRow(stringResource(R.string.c_mouse_click_enable), s.mouseClick, { v -> update { it.copy(mouseClick = v) } })
                SliderRow(stringResource(R.string.c_mouse_long_press), s.mouseLongPressMs, 100..1000, { v -> update { it.copy(mouseLongPressMs = v) } }, step = 50, format = ::ms)
            }
            SwitchRow(stringResource(R.string.c_scroll_gesture), s.scrollGesture, { v -> update { it.copy(scrollGesture = v) } })
            ChoiceRow(stringResource(R.string.c_touch_block), s.mouseTouchBlock, listOf(
                TouchBlock.NONE to stringResource(R.string.c_touch_block_none),
                TouchBlock.LEFT to stringResource(R.string.c_touch_block_left),
                TouchBlock.RIGHT to stringResource(R.string.c_touch_block_right),
            ), { v -> update { it.copy(mouseTouchBlock = v) } }, summary = stringResource(R.string.c_touch_block_sum))
        }
        ControlSection.GESTURES -> {
            SwitchRow(stringResource(R.string.c_gestures), s.gestures, { v -> update { it.copy(gestures = v) } }, summary = stringResource(R.string.c_gestures_sum))
            if (s.gestures) {
                val buttons = listOf(
                    GestureButton.LEFT to stringResource(R.string.c_button_left),
                    GestureButton.RIGHT to stringResource(R.string.c_button_right),
                    GestureButton.MIDDLE to stringResource(R.string.c_button_middle),
                )
                ChoiceRow(stringResource(R.string.c_gesture_tap), s.gestureTap, buttons, { v -> update { it.copy(gestureTap = v) } })
                ChoiceRow(stringResource(R.string.c_gesture_long), s.gestureLongPress, buttons, { v -> update { it.copy(gestureLongPress = v) } })
                SliderRow(stringResource(R.string.c_gesture_long_ms), s.gestureLongPressMs, 100..1000, { v -> update { it.copy(gestureLongPressMs = v) } }, step = 50, format = ::ms)
            }
        }
        ControlSection.HOTBAR -> {
            ChoiceRow(stringResource(R.string.c_hotbar_rule), s.hotbar, listOf(
                HotbarRule.AUTO to stringResource(R.string.c_hotbar_auto),
                HotbarRule.CUSTOM to stringResource(R.string.c_hotbar_custom),
                HotbarRule.OFF to stringResource(R.string.c_hotbar_off),
            ), { v -> update { it.copy(hotbar = v) } })
            if (s.hotbar == HotbarRule.CUSTOM) {
                SliderRow(stringResource(R.string.c_hotbar_width), s.hotbarWidth, 50..1000, { v -> update { it.copy(hotbarWidth = v) } }, step = 10, format = { "${it / 10}%" })
                SliderRow(stringResource(R.string.c_hotbar_height), s.hotbarHeight, 20..500, { v -> update { it.copy(hotbarHeight = v) } }, step = 10, format = { "${it / 10}%" })
            }
            if (s.hotbar != HotbarRule.OFF) {
                SwitchRow(stringResource(R.string.c_hotbar_double), s.hotbarDoubleTap, { v -> update { it.copy(hotbarDoubleTap = v) } })
                SwitchRow(stringResource(R.string.c_hotbar_long), s.hotbarLongPress, { v -> update { it.copy(hotbarLongPress = v) } })
                if (s.hotbarLongPress) SliderRow(stringResource(R.string.c_hotbar_long_ms), s.hotbarLongPressMs, 100..1000, { v -> update { it.copy(hotbarLongPressMs = v) } }, step = 50, format = ::ms)
            }
        }
        ControlSection.GYRO -> {
            if (!gyroAvailable) Text(
                stringResource(R.string.c_gyro_unavailable), Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SwitchRow(stringResource(R.string.c_gyro), s.gyroscope && gyroAvailable, { v -> update { it.copy(gyroscope = v) } }, enabled = gyroAvailable)
            if (s.gyroscope && gyroAvailable) {
                SliderRow(stringResource(R.string.c_gyro_sensitivity), s.gyroSensitivity, 25..300, { v -> update { it.copy(gyroSensitivity = v) } }, step = 5, format = ::pct)
                SwitchRow(stringResource(R.string.c_gyro_invert_x), s.gyroInvertX, { v -> update { it.copy(gyroInvertX = v) } })
                SwitchRow(stringResource(R.string.c_gyro_invert_y), s.gyroInvertY, { v -> update { it.copy(gyroInvertY = v) } })
                SwitchRow(stringResource(R.string.c_gyro_smoothing), s.gyroSmoothing, { v -> update { it.copy(gyroSmoothing = v) } })
                SliderRow(stringResource(R.string.c_gyro_sample), s.gyroSampleMs, 5..50, { v -> update { it.copy(gyroSampleMs = v) } }, format = ::ms, summary = stringResource(R.string.c_gyro_sample_sum))
            }
        }
        ControlSection.PHYSICAL -> {
            SwitchRow(stringResource(R.string.c_physical_mouse), s.physicalMouse, { v -> update { it.copy(physicalMouse = v) } }, summary = stringResource(R.string.c_physical_mouse_sum))
        }
        ControlSection.GAMEPAD -> {
            SwitchRow(stringResource(R.string.c_gamepad), s.gamepad != GamepadMode.OFF, { v -> update { it.copy(gamepad = if (v) GamepadMode.MAPPED else GamepadMode.OFF) } }, summary = stringResource(R.string.c_gamepad_sum))
            if (s.gamepad != GamepadMode.OFF) {
                SliderRow(stringResource(R.string.c_deadzone), s.gamepadDeadZone, 50..200, { v -> update { it.copy(gamepadDeadZone = v) } }, step = 5, format = ::pct)
                SliderRow(stringResource(R.string.c_gamepad_camera), s.gamepadCameraSensitivity, 25..300, { v -> update { it.copy(gamepadCameraSensitivity = v) } }, step = 5, format = ::pct)
                SliderRow(stringResource(R.string.c_gamepad_cursor), s.gamepadCursorSensitivity, 25..300, { v -> update { it.copy(gamepadCursorSensitivity = v) } }, step = 5, format = ::pct)
            }
        }
    }
}
