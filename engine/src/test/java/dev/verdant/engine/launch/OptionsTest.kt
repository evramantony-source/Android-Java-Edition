package dev.verdant.engine.launch

import org.junit.Assert.assertEquals
import org.junit.Test

class OptionsTest {
    private val defaults = listOf("renderDistance:4", "mipmapLevels:0", "fancyGraphics:false")

    @Test fun newFileGetsPhoneDefaults() {
        val m = Options.startingOptions(emptyList()) { defaults }
        assertEquals("4", m["renderDistance"]); assertEquals("0", m["mipmapLevels"])
    }

    @Test fun packTurnedOnBeforeFirstStartKeepsDefaultsAndPack() {
        val m = Options.startingOptions(listOf("resourcePacks:[\"vanilla\",\"file/A.zip\"]")) { defaults }
        assertEquals("4", m["renderDistance"])
        assertEquals("[\"vanilla\",\"file/A.zip\"]", m["resourcePacks"])
    }

    @Test fun gameSavedFileIsLeftAlone() {
        val m = Options.startingOptions(listOf("renderDistance:12", "resourcePacks:[]")) { defaults }
        assertEquals("12", m["renderDistance"])
        assertEquals(null, m["mipmapLevels"])
    }
}
