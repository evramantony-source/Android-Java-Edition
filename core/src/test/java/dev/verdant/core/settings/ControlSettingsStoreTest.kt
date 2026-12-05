package dev.verdant.core.settings

import dev.verdant.core.model.ControlSettings
import dev.verdant.core.model.MouseMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ControlSettingsStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun missingFileGivesDefaults() {
        assertEquals(ControlSettings(), ControlSettingsStore(tmp.newFolder()).current)
    }

    @Test fun changesAreSavedAndSeenByASecondReader() {
        val dir = tmp.newFolder()
        val a = ControlSettingsStore(dir)
        val b = ControlSettingsStore(dir) // e.g. the game process
        a.update { it.copy(opacity = 40, mouseMode = MouseMode.CLICK, layout = "mine.json") }
        assertEquals(100, b.current.opacity)
        val seen = b.reload()
        assertEquals(40, seen.opacity)
        assertEquals(MouseMode.CLICK, seen.mouseMode)
        assertEquals("mine.json", seen.layout)
        // An update from the second reader starts from the file, not from its stale copy.
        b.update { it.copy(vibrate = false) }
        val c = ControlSettingsStore(dir).current
        assertEquals(40, c.opacity)
        assertFalse(c.vibrate)
        assertFalse(File(dir, "settings.json.tmp").exists())
    }

    @Test fun brokenFileGivesDefaults() {
        val dir = tmp.newFolder()
        File(dir, "settings.json").writeText("{ not json")
        assertEquals(ControlSettings(), ControlSettingsStore(dir).current)
    }

    @Test fun unknownFieldsAreIgnored() {
        val dir = tmp.newFolder()
        File(dir, "settings.json").writeText("""{"opacity":55,"fromTheFuture":true}""")
        assertEquals(55, ControlSettingsStore(dir).current.opacity)
    }
}
