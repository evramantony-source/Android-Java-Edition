package dev.verdant.controls

import android.view.KeyEvent
import android.view.Surface
import androidx.compose.ui.unit.IntSize
import dev.verdant.core.model.HotbarRule
import dev.verdant.core.model.TouchBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InputMappingTest {
    @Test fun parsesOptions() {
        val o = McOptions.parse("guiScale:3\nkey_key.drop:key.keyboard.q\nbad line\n  fov : 0.5 ")
        assertEquals("3", o["guiScale"])
        assertEquals("key.keyboard.q", o["key_key.drop"])
        assertEquals("0.5", o["fov"])
        assertEquals(3, o.size)
    }

    @Test fun guiScaleFollowsMinecraftsRule() {
        assertEquals(4, McOptions.guiScale(0, 1920, 1080)) // auto: min(1920/320, 1080/240)
        assertEquals(2, McOptions.guiScale(2, 1920, 1080))
        assertEquals(4, McOptions.guiScale(9, 1920, 1080)) // capped
        assertEquals(1, McOptions.guiScale(0, 300, 200)) // never below 1
    }

    @Test fun hotbarSizes() {
        val screen = IntSize(2400, 1080)
        assertEquals(IntSize(720, 80), hotbarSize(HotbarRule.AUTO, screen, 1f, 4, 0, 0))
        // Game drawn at half resolution: each game pixel is two screen pixels.
        assertEquals(IntSize(1440, 160), hotbarSize(HotbarRule.AUTO, screen, 0.5f, 4, 0, 0))
        assertEquals(IntSize(1200, 108), hotbarSize(HotbarRule.CUSTOM, screen, 1f, 4, 500, 100))
        assertNull(hotbarSize(HotbarRule.OFF, screen, 1f, 4, 500, 100))
        // Custom game resolution with different x and y scales.
        assertEquals(IntSize(720, 160), hotbarSize(HotbarRule.AUTO, screen, 1f, 4, 0, 0, gameScaleY = 0.5f))
    }

    @Test fun touchBlockHalves() {
        assertEquals(false, blocked(TouchBlock.NONE, 10f, 1000))
        assertEquals(true, blocked(TouchBlock.LEFT, 499f, 1000))
        assertEquals(false, blocked(TouchBlock.LEFT, 500f, 1000))
        assertEquals(true, blocked(TouchBlock.RIGHT, 500f, 1000))
        assertEquals(false, blocked(TouchBlock.RIGHT, 10f, 1000))
    }

    @Test fun hotbarSlots() {
        assertEquals(0, hotbarSlot(0f, 900))
        assertEquals(4, hotbarSlot(450f, 900))
        assertEquals(8, hotbarSlot(899f, 900))
        assertEquals(8, hotbarSlot(5000f, 900))
        assertEquals(0, hotbarSlot(-10f, 900))
    }

    @Test fun gamepadUsesZalithsDefaultMapping() {
        assertEquals(PadAction.Key(32), GamepadInput.mapKey(KeyEvent.KEYCODE_BUTTON_A, inGame = true))
        assertEquals(PadAction.Mouse(Glfw.MOUSE_LEFT), GamepadInput.mapKey(KeyEvent.KEYCODE_BUTTON_A, inGame = false))
        assertEquals(PadAction.Key(340), GamepadInput.mapKey(KeyEvent.KEYCODE_BUTTON_B, inGame = true))
        assertEquals(PadAction.Key(Glfw.KEY_ESCAPE), GamepadInput.mapKey(KeyEvent.KEYCODE_BUTTON_B, inGame = false))
        assertEquals(PadAction.Mouse(Glfw.MOUSE_LEFT), GamepadInput.mapKey(KeyEvent.KEYCODE_BUTTON_R2, inGame = true))
        assertEquals(PadAction.Mouse(Glfw.MOUSE_RIGHT), GamepadInput.mapKey(KeyEvent.KEYCODE_BUTTON_L2, inGame = true))
        assertEquals(PadAction.Scroll(1), GamepadInput.mapKey(KeyEvent.KEYCODE_BUTTON_L1, inGame = true))
        assertEquals(PadAction.Key(294), GamepadInput.mapKey(KeyEvent.KEYCODE_DPAD_UP, inGame = true)) // F5
        assertNull(GamepadInput.mapKey(KeyEvent.KEYCODE_VOLUME_UP, inGame = true))
    }

    @Test fun gyroLooksThroughTheScreenInBothLandscapes() {
        // Top of the phone to the left: device x points up, y points left.
        // Turning left is a positive turn about x and must look left (dx < 0).
        val (dx90, _) = GyroAim.screenRates(Surface.ROTATION_90, 1f, 0f)
        assertTrue(dx90 < 0)
        // Tilting the top towards you is a negative turn about y and must look up (dy < 0).
        val (_, dy90) = GyroAim.screenRates(Surface.ROTATION_90, 0f, -1f)
        assertTrue(dy90 < 0)
        // Top to the right: x points down, so turning left is a negative turn about x.
        val (dx270, _) = GyroAim.screenRates(Surface.ROTATION_270, -1f, 0f)
        assertTrue(dx270 < 0)
        val (_, dy270) = GyroAim.screenRates(Surface.ROTATION_270, 0f, 1f)
        assertTrue(dy270 < 0)
    }

    @Test fun modifiersTrackHeldKeys() {
        val m = Modifiers()
        assertEquals(Glfw.MOD_SHIFT, m.onKey(340, true))
        assertEquals(Glfw.MOD_SHIFT or Glfw.MOD_CONTROL, m.onKey(341, true))
        assertEquals(Glfw.MOD_SHIFT or Glfw.MOD_CONTROL, m.onKey(65, true))
        assertEquals(Glfw.MOD_CONTROL, m.onKey(340, false))
        assertEquals(0, m.onKey(341, false))
    }

    @Test fun keyLabels() {
        assertEquals("LMB", KeyNames.label("GLFW_MOUSE_BUTTON_LEFT"))
        assertTrue(KeyNames.KEYBOARD.contains("GLFW_KEY_SPACE"))
        assertTrue(KeyNames.KEYBOARD.none { it.startsWith("GLFW_MOD_") || it == "GLFW_KEY_UNKNOWN" })
    }
}
