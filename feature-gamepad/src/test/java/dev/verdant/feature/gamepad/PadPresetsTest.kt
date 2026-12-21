package dev.verdant.feature.gamepad

import android.view.KeyEvent
import dev.verdant.controls.GamepadInput
import dev.verdant.controls.McOptions
import dev.verdant.controls.PadAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PadPresetsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val codes = PadButton.entries.map { it.keyCode } + listOf(KeyEvent.KEYCODE_BUTTON_MODE, KeyEvent.KEYCODE_BUTTON_C)

    @Test fun xboxPresetIsTheOldBuiltInMapping() {
        val m = ProfileMapping(PadPresets.xbox, null)
        for (inGame in listOf(true, false)) for (c in codes) {
            assertEquals("code $c inGame=$inGame", GamepadInput.mapKey(c, inGame), m.map(c, inGame))
        }
    }

    @Test fun playstationAndGenericMatchXbox() {
        for (p in listOf(PadPresets.playstation, PadPresets.generic)) {
            assertEquals(PadPresets.xbox.game, p.game)
            assertEquals(PadPresets.xbox.menu, p.menu)
        }
    }

    @Test fun switchConfirmsWithTheRightButton() {
        // Android reports by position: the right face button is BUTTON_B, printed "A" on a Switch controller.
        val s = PadPresets.switch
        assertEquals(PadCommand.JUMP, s.command(KeyEvent.KEYCODE_BUTTON_B, true))
        assertEquals(PadCommand.SNEAK, s.command(KeyEvent.KEYCODE_BUTTON_A, true))
        assertEquals(PadCommand.MENU_CLICK, s.command(KeyEvent.KEYCODE_BUTTON_B, false))
        assertEquals(PadCommand.MENU_BACK, s.command(KeyEvent.KEYCODE_BUTTON_A, false))
        assertEquals("A", PadLabels.label(PadButton.B, PadFamily.SWITCH))
        assertEquals("B", PadLabels.label(PadButton.A, PadFamily.SWITCH))
        // The prompt for "Jump" shows the button printed A.
        assertEquals("A", PadLabels.label(s.buttonFor(PadCommand.JUMP, true)!!, PadFamily.SWITCH))
    }

    @Test fun swapFixesControllersThatReportLabels() {
        val s = PadPresets.switch.copy(swapFaceButtons = true)
        // Such a controller sends BUTTON_A for the button printed A (on the right): that should jump.
        assertEquals(PadCommand.JUMP, s.command(KeyEvent.KEYCODE_BUTTON_A, true))
        assertEquals(PadCommand.INVENTORY, s.command(KeyEvent.KEYCODE_BUTTON_X, true))
        assertEquals(PadCommand.PAUSE, s.command(KeyEvent.KEYCODE_BUTTON_START, true))
    }

    @Test fun gameActionsFollowThePlayersKeyBindings() {
        val dir = tmp.newFolder()
        File(dir, "options.txt").writeText("key_key.jump:key.keyboard.j\nkey_key.inventory:key.keyboard.i\n")
        val m = ProfileMapping(PadPresets.xbox, McOptions(dir))
        assertEquals(PadAction.Key(74), m.map(KeyEvent.KEYCODE_BUTTON_A, true))
        assertEquals(PadAction.Key(73), m.map(KeyEvent.KEYCODE_BUTTON_Y, true))
        assertEquals(PadAction.Mouse(0), m.map(KeyEvent.KEYCODE_BUTTON_R2, true))
    }

    @Test fun noneAndUnmappedButtonsDoNothing() {
        val p = PadPresets.xbox.copy(game = PadPresets.GAME + (PadButton.A to PadCommand.NONE))
        assertNull(p.command(KeyEvent.KEYCODE_BUTTON_A, true))
        assertNull(p.command(KeyEvent.KEYCODE_BUTTON_THUMBR, true))
        assertNull(ProfileMapping(p, null).map(KeyEvent.KEYCODE_BUTTON_MODE, false))
    }

    @Test fun familyDetection() {
        assertEquals(PadFamily.XBOX, PadDetect.family(0x045E, "Xbox Wireless Controller"))
        assertEquals(PadFamily.PLAYSTATION, PadDetect.family(0x054C, "DualSense Wireless Controller"))
        assertEquals(PadFamily.SWITCH, PadDetect.family(0x057E, "Pro Controller"))
        assertEquals(PadFamily.PLAYSTATION, PadDetect.family(0, "Wireless Controller"))
        assertEquals(PadFamily.XBOX, PadDetect.family(0x20D6, "PowerA Xbox Series X Controller"))
        assertEquals(PadFamily.SWITCH, PadDetect.family(0x0F0D, "HORI Pro Controller for Nintendo Switch"))
        assertEquals(PadFamily.GENERIC, PadDetect.family(0x2DC8, "8BitDo Ultimate 2C"))
        assertEquals(PadFamily.GENERIC, PadDetect.family(0, null))
    }

    @Test fun labelsPerFamily() {
        assertEquals("✕", PadLabels.label(PadButton.A, PadFamily.PLAYSTATION))
        assertEquals("△", PadLabels.label(PadButton.Y, PadFamily.PLAYSTATION))
        assertEquals("LB", PadLabels.label(PadButton.L1, PadFamily.XBOX))
        assertEquals("ZR", PadLabels.label(PadButton.R2, PadFamily.SWITCH))
        assertEquals("+", PadLabels.label(PadButton.START, PadFamily.SWITCH))
        assertEquals("L2", PadLabels.label(PadButton.L2, PadFamily.GENERIC))
        assertTrue(PadButton.entries.all { b -> PadFamily.entries.all { PadLabels.label(b, it).isNotBlank() } })
    }

    @Test fun storeRoundTripAndResolveOrder() {
        val store = PadProfileStore.inControls(tmp.newFolder())
        assertEquals(PadSettings(), store.load())
        val mine = PadSettings.copyOf(PadPresets.xbox, "Mine").copy(deadZone = 150, invertY = true, game = PadPresets.GAME + (PadButton.R3 to PadCommand.SCREENSHOT))
        val other = PadSettings.copyOf(PadPresets.generic, "Other")
        var s = PadSettings().withProfile(mine).withProfile(other).copy(familyDefaults = mapOf(PadFamily.XBOX to other.id), hideTouchControls = false)
        store.save(s)
        s = store.load()
        assertEquals(listOf(mine, other), s.custom)
        assertEquals(false, s.hideTouchControls)
        // Instance choice first, then the family default, then the family's preset.
        assertEquals(mine, s.resolve(mine.id, PadFamily.XBOX))
        assertEquals(other, s.resolve(null, PadFamily.XBOX))
        assertEquals(other, s.resolve("custom:deleted", PadFamily.XBOX))
        assertEquals(PadPresets.playstation, s.resolve(null, PadFamily.PLAYSTATION))
        assertEquals(PadPresets.switch, s.resolve(PadPresets.switch.id, PadFamily.XBOX))
        // Deleting a profile also clears it as a default.
        assertEquals(PadPresets.xbox, s.without(other.id).resolve(null, PadFamily.XBOX))
    }

    @Test fun damagedFileReadsAsDefaults() {
        val dir = tmp.newFolder()
        File(dir, "gamepad").mkdirs()
        File(dir, "gamepad/profiles.json").writeText("{not json")
        assertEquals(PadSettings(), PadProfileStore.inControls(dir).load())
        File(dir, "gamepad/profiles.json").writeText("""{"custom":[],"futureField":1,"showPrompts":false}""")
        assertEquals(false, PadProfileStore.inControls(dir).load().showPrompts)
    }

    @Test fun profileSettingsReachTheMapping() {
        val p = PadPresets.xbox.copy(deadZone = 40, cameraSensitivity = 250, cursorSensitivity = 60, invertY = true)
        val m = ProfileMapping(p, null)
        assertEquals(40, m.deadZone); assertEquals(250, m.cameraSensitivity); assertEquals(60, m.cursorSensitivity); assertTrue(m.invertY)
    }
}
