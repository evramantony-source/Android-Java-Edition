package dev.verdant.feature.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ResolutionTest {
    @Test fun parsesSizes() {
        assertEquals(1920 to 1080, parseResolution("1920x1080"))
        assertEquals(1280 to 720, parseResolution(" 1280 × 720 "))
        assertEquals(800 to 600, parseResolution("800*600"))
        assertNull(parseResolution("1920"))
        assertNull(parseResolution("0x720"))
        assertNull(parseResolution("99999x720"))
        assertNull(parseResolution("abc"))
    }
}
