package dev.verdant.core.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO

class SkinsTest {
    private fun png(w: Int, h: Int) = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB), "png", it) }.toByteArray()

    @Test fun readsPngSize() {
        assertEquals(64 to 64, Skins.pngSize(png(64, 64)))
        assertEquals(64 to 32, Skins.pngSize(png(64, 32)))
    }

    @Test fun rejectsNonPng() {
        assertNull(Skins.pngSize("GIF89a not a png at all...".toByteArray()))
        assertNull(Skins.pngSize(ByteArray(4)))
    }

    @Test fun capeSizes() {
        assertTrue(Skins.isCapeSize(64, 32))
        assertTrue(Skins.isCapeSize(128, 64))
        assertTrue(Skins.isCapeSize(22, 17))
        assertFalse(Skins.isCapeSize(64, 64))
        assertFalse(Skins.isCapeSize(100, 50))
    }
}
