package dev.verdant.engine.compat

import dev.verdant.core.compat.CompatJson
import dev.verdant.core.compat.Match
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VulkanDriverTest {
    private fun report(api: String?, missing: List<String> = emptyList()) = VulkanReport(
        api, "System driver", listOf(VulkanItem("VK_KHR_swapchain", "extension", true)) + missing.map { VulkanItem(it, "feature", false) }, "1.2",
    )

    private fun choose(api: String = "vulkan", rule: String? = null, turnip: Boolean = true, zink: Boolean = false, zinkSystem: Boolean = false, sys: VulkanReport = report("1.3.284")) =
        VulkanDriverPolicy.choose(api, zink, zinkSystem, rule, "Turnip (bundled)", turnip) { sys }

    @Test fun minecraftVulkanUsesTheSystemDriverWhenItHasEverything() {
        val c = choose()
        assertTrue(c.preferSystem); assertEquals("System driver", c.driver); assertEquals("system-first", c.rule)
        assertTrue(c.reason, c.reason.contains("1.3.284"))
    }

    @Test fun turnipOnlyWhenTheSystemDriverFails() {
        val none = choose(sys = report(null))
        assertFalse(none.preferSystem); assertEquals("Turnip (bundled)", none.driver)
        assertTrue(none.reason, none.reason.contains("found no Vulkan GPU"))
        val lacking = choose(sys = report("1.3.0", listOf("vertexAttributeInstanceRateDivisor")))
        assertFalse(lacking.preferSystem); assertTrue(lacking.reason.contains("vertexAttributeInstanceRateDivisor"))
        val old = choose(sys = report("1.1.0"))
        assertFalse(old.preferSystem); assertTrue(old.reason.contains("needs 1.2"))
    }

    @Test fun systemDriverWhenTurnipCantRun() {
        val c = choose(sys = report(null), turnip = false)
        assertTrue(c.preferSystem); assertTrue(c.reason.contains("Turnip can't run"))
    }

    @Test fun turnipFirstRule() {
        assertFalse(choose(rule = "turnip-first").preferSystem)
        assertTrue(choose(rule = "turnip-first", turnip = false).preferSystem)
    }

    @Test fun unknownRuleFallsBackToSystemFirst() {
        val c = choose(rule = "sometimes")
        assertTrue(c.preferSystem); assertTrue(c.reason.contains("unknown rule"))
    }

    @Test fun zinkKeepsItsOwnSetting() {
        val c = choose(api = "opengl", zink = true)
        assertFalse(c.preferSystem); assertEquals("zink", c.rule)
        assertTrue(choose(api = "opengl", zink = true, zinkSystem = true).preferSystem)
        // With Graphics API Vulkan the game's own renderer decides, even with Zink selected.
        assertTrue(choose(api = "vulkan", zink = true).preferSystem)
    }

    @Test fun turnipNeedsAnAdrenoGpu() {
        assertTrue(VulkanDriverPolicy.turnipCanRun("Adreno (TM) 830", 36, true))
        assertFalse(VulkanDriverPolicy.turnipCanRun("Mali-G715", 36, true))
        assertFalse(VulkanDriverPolicy.turnipCanRun("Adreno (TM) 830", 27, true))
        assertFalse(VulkanDriverPolicy.turnipCanRun("Adreno (TM) 830", 36, false))
        assertFalse(VulkanDriverPolicy.turnipCanRun(null, 36, true))
    }

    @Test fun watcherReportsTheS25UltraFallback() {
        var got: VulkanOutcome? = null
        val w = VulkanBackendWatcher("26.4") { got = it }
        listOf(
            "EGLBridge: LWJGL-side Vulkan loader requested the Vulkan handle",
            "AdrenoSupp: Loaded Turnip, loader address: 0xaa687ed6d79e6cdb",
            "[20:46:53] [Render thread/INFO]: Backend library: LWJGL version 3.4.1-snapshot",
            "[20:46:53] [Render thread/ERROR]: Failed to create backend Vulkan",
            "com.mojang.renderpearl.api.device.BackendCreationException: VK_ERROR_INITIALIZATION_FAILED: Failed to get number of physical devices",
            "\tat knot//com.mojang.renderpearl.backend.vulkan.VulkanUtils.throwIfFailure(VulkanUtils.java:28)",
            "[20:46:53] [Render thread/INFO]: Using graphics backend OpenGL, using drivers: 4.0.0 MobileGlues 2.0.1",
        ).forEach(w::feed)
        val o = got!!
        assertEquals("fallback", o.state)
        assertEquals("Turnip", o.loadedDriver)
        assertEquals("Vulkan failed → OpenGL fallback (VK_ERROR_INITIALIZATION_FAILED: Failed to get number of physical devices; driver: Turnip)", o.text)
    }

    @Test fun watcherReportsVulkanActiveOnce() {
        val seen = mutableListOf<VulkanOutcome>()
        val w = VulkanBackendWatcher("26.4") { seen += it }
        w.feed("OSMDroid: Loading Vulkan regularly...\nOSMDroid: Loaded Vulkan, ptr=0x7b2c\n")
        w.feed("[12:00:00] [Render thread/INFO]: Using graphics backend Vulkan, using drivers: Qualcomm 0.800")
        w.feed("[12:00:01] [Render thread/INFO]: Using graphics backend OpenGL")
        assertEquals(1, seen.size)
        assertEquals("Vulkan active (system libvulkan.so)", seen[0].text)
    }

    @Test fun watcherOpenGlWithoutVulkan() {
        var got: VulkanOutcome? = null
        VulkanBackendWatcher(null) { got = it }.feed("[x] [Render thread/INFO]: Using graphics backend OpenGL, using drivers: 4.0")
        assertEquals("opengl", got!!.state); assertNull(got!!.loadedDriver)
    }

    @Test fun rulesMatchDevicesAndGpus() {
        val adreno = CompatMatcher.Device("SM-S938B", "Adreno (TM) 830")
        val mali = CompatMatcher.Device("SM-S936B", "Mali-G925-Immortalis MC12")
        val m = Match(gpus = listOf("Adreno \\(TM\\) 8[0-9]{2}"))
        assertTrue(CompatMatcher.matches(m, "26.4", "vanilla", adreno))
        assertFalse(CompatMatcher.matches(m, "26.4", "vanilla", mali))
        assertFalse(CompatMatcher.matches(m, "26.4", "vanilla"))
        assertTrue(CompatMatcher.matches(Match(devices = listOf("sm-s938")), "26.4", "vanilla", adreno))
        assertFalse(CompatMatcher.matches(Match(devices = listOf("SM-S938")), "26.4", "vanilla", mali))
        // A broken expression never matches.
        assertFalse(CompatMatcher.matches(Match(gpus = listOf("Adreno (")), "26.4", "vanilla", adreno))
    }

    @Test fun bundledFileAsksForSystemFirst() {
        val f = CompatJson.parse(File("../compat/overrides.json").readText())
        assertEquals("system-first", CompatMatcher.resolve(f, "26.4", "fabric", CompatMatcher.Device("SM-S938B", "Adreno (TM) 830")).vulkanDriver)
        val later = CompatJson.parse("""{"rules": [{"vulkanDriver": "system-first"}, {"match": {"gpus": ["Adreno \\(TM\\) 6"]}, "vulkanDriver": "turnip-first"}]}""")
        assertEquals("turnip-first", CompatMatcher.resolve(later, "26.4", "vanilla", CompatMatcher.Device("X", "Adreno (TM) 650")).vulkanDriver)
        assertEquals("system-first", CompatMatcher.resolve(later, "26.4", "vanilla", CompatMatcher.Device("X", "Adreno (TM) 830")).vulkanDriver)
    }
}
