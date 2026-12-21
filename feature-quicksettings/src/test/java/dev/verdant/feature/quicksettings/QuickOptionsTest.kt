package dev.verdant.feature.quicksettings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class QuickOptionsTest {
    private fun dir() = Files.createTempDirectory("qs").toFile()

    @Test fun formatsLikeTheGame() {
        assertEquals("0.75", QuickOption.SENSITIVITY.format(0.749f))
        assertEquals("32", QuickOption.RENDER_DISTANCE.format(99f))
        assertEquals("260", QuickOption.FPS.format(260f))
        assertEquals(2f, QuickOption.RENDER_DISTANCE.parse("1"))
    }

    @Test fun pendingChangesAreWrittenIntoOptionsTxtKeepingEverythingElse() {
        val d = dir()
        File(d, "options.txt").writeText("version:3465\nrenderDistance:12\nlang:en_us\nkey_key.jump:key.keyboard.space\n")
        val store = PendingOptions(d)
        store.put(mapOf("renderDistance" to "6", "maxFps" to "60"))
        store.put(mapOf("guiScale" to "3"))
        val applied = store.apply()
        assertEquals(setOf("renderDistance", "maxFps", "guiScale"), applied.keys)
        val lines = File(d, "options.txt").readLines()
        assertEquals(listOf("version:3465", "renderDistance:6", "lang:en_us", "key_key.jump:key.keyboard.space"), lines.take(4))
        assertEquals(setOf("maxFps:60", "guiScale:3"), lines.drop(4).toSet())
        assertTrue(store.read().isEmpty())
    }

    @Test fun withoutOptionsTxtTheChangesWait() {
        val d = dir()
        val store = PendingOptions(d)
        store.put(mapOf("renderDistance" to "6"))
        assertTrue(store.apply().isEmpty())
        assertFalse(File(d, "options.txt").exists())
        assertEquals("6", store.read()["renderDistance"])
    }

    @Test fun resolutionScaleIsTakenOnceBeforeLaunch() {
        val d = dir()
        PendingOptions(d).put(mapOf(PendingOptions.RESOLUTION to "60", "renderDistance" to "6"))
        assertEquals(60, QuickSettingsLaunch.takeResolutionScale(d))
        assertEquals(null, QuickSettingsLaunch.takeResolutionScale(d))
        assertEquals(mapOf("renderDistance" to "6"), PendingOptions(d).read())
    }

    @Test fun irisShadersOnDisk() {
        val d = dir()
        File(d, "mods").mkdirs(); File(d, "mods/iris-1.7.2+mc1.21.1.jar").writeText("x")
        File(d, "config").mkdirs(); File(d, "config/iris.properties").writeText("shaderPack=Complementary.zip\nenableShaders=true\n")
        assertEquals(Shaders.Kind.IRIS, Shaders.detect(d))
        assertEquals(true, Shaders.isOnDisk(d))
        Shaders.setOnDisk(d, false)
        assertEquals(false, Shaders.isOnDisk(d))
        assertTrue(File(d, "config/iris.properties").readText().contains("shaderPack=Complementary.zip"))
    }

    @Test fun optifineShadersRememberThePack() {
        val d = dir()
        File(d, "mods").mkdirs(); File(d, "mods/OptiFine_1.20.1_HD_U_I6.jar").writeText("x")
        File(d, "optionsshaders.txt").writeText("shaderPack=BSL_v8.2.09.zip\nantialiasingLevel=0\n")
        assertEquals(true, Shaders.isOnDisk(d))
        Shaders.setOnDisk(d, false)
        assertEquals("OFF", PendingOptions.readOptions(File(d, "optionsshaders.txt"), '=')["shaderPack"])
        assertEquals(false, Shaders.isOnDisk(d))
        Shaders.setOnDisk(d, true)
        assertEquals("BSL_v8.2.09.zip", PendingOptions.readOptions(File(d, "optionsshaders.txt"), '=')["shaderPack"])
        assertTrue(File(d, "optionsshaders.txt").readText().contains("antialiasingLevel=0"))
    }

    @Test fun noShaderModMeansNoShaderSwitch() {
        assertEquals(null, Shaders.detect(dir()))
        assertEquals(null, Shaders.isOnDisk(dir()))
    }
}
