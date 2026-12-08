package dev.verdant.engine.renderer

import dev.verdant.engine.versions.GameVersions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderersTest {
    private val manifest = """{"versions":[
        {"id":"1.20.1","type":"release","releaseTime":"2023-06-12T13:25:51+00:00"},
        {"id":"21w10a","type":"snapshot","releaseTime":"2021-03-10T15:24:38+00:00"},
        {"id":"21w08b","type":"snapshot","releaseTime":"2021-02-25T11:46:34+00:00"},
        {"id":"1.16.5","type":"release","releaseTime":"2021-01-14T16:05:32+00:00"},
        {"id":"1.8.9","type":"release","releaseTime":"2015-12-03T09:24:39+00:00"},
        {"id":"b1.7.3","type":"old_beta","releaseTime":"2011-07-07T22:00:00+00:00"}]}"""

    @Test fun oldFixedFunctionVersionsAreLegacy() {
        GameVersions.useManifestForTest(manifest)
        listOf("b1.7.3", "1.8.9", "1.16.5", "21w08b").forEach { assertTrue(it, Renderers.legacyGl(it)) }
        listOf("21w10a", "1.20.1", "26.9-not-in-manifest").forEach { assertFalse(it, Renderers.legacyGl(it)) }
    }

    @Test fun legacyVersionsTryKryptonWrapperFirst() {
        assertEquals(listOf(KryptonWrapper, MobileGlues, GL4ES), Renderers.order(legacy = true, gpu = "ranchu"))
        assertEquals(listOf(MobileGlues, KryptonWrapper, GL4ES), Renderers.order(legacy = false, gpu = "ranchu"))
        assertEquals(listOf(MobileGlues, KryptonWrapper, KopperZink, GL4ES), Renderers.order(legacy = false, gpu = "qcom kona"))
    }
}
