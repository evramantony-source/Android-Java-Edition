package dev.verdant.engine

import dev.verdant.engine.launch.lwjglVersionDir
import dev.verdant.engine.launch.splitPreservingQuotes
import dev.verdant.engine.versions.GameVersions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineHelpersTest {
    // Release times as Mojang's manifest lists them; naming plays no part in the order.
    private val manifest = """
        {"latest":{"release":"26.3","snapshot":"26.4-rc-1"},"versions":[
         {"id":"26.4-rc-1","type":"snapshot","releaseTime":"2026-11-30T10:00:00+00:00"},
         {"id":"26.4-pre-1","type":"snapshot","releaseTime":"2026-11-20T10:00:00+00:00"},
         {"id":"26.4-snapshot-2","type":"snapshot","releaseTime":"2026-11-01T10:00:00+00:00"},
         {"id":"26.3","type":"release","releaseTime":"2026-10-01T10:00:00+00:00","futureField":{"x":1}},
         {"id":"26.3-snapshot-3","type":"snapshot","releaseTime":"2026-09-01T10:00:00+00:00"},
         {"id":"26.1","type":"release","releaseTime":"2026-03-01T10:00:00+00:00"},
         {"id":"1.21.11","type":"release","releaseTime":"2025-12-09T10:00:00+00:00"},
         {"id":"1.21.4","type":"release","releaseTime":"2024-12-03T10:00:00+00:00"},
         {"id":"24w14a","type":"snapshot","releaseTime":"2024-04-03T10:00:00+00:00"},
         {"id":"1.12.2","type":"release","releaseTime":"2017-09-18T08:39:46+00:00"}]}
    """.trimIndent()

    @Test fun releaseOrderComesFromReleaseTimes() {
        GameVersions.useManifestForTest(manifest)
        assertTrue(GameVersions.compare("26.4-snapshot-2", "26.3")!! > 0)
        assertTrue(GameVersions.compare("26.4-pre-1", "26.4-rc-1")!! < 0)
        assertTrue(GameVersions.compare("1.21.11", "1.21.4")!! > 0)
        assertTrue(GameVersions.compare("24w14a", "1.21.4")!! < 0)
        assertEquals(null, GameVersions.compare("27.1", "26.3"))
        assertEquals("snapshot", GameVersions.type("26.4-rc-1"))
        // Renderer limits: newer than the limit is refused, unknown versions are allowed.
        assertTrue(GameVersions.notNewerThan("26.3-snapshot-3", "26.3-snapshot-3"))
        assertFalse(GameVersions.notNewerThan("26.3", "26.3-snapshot-3"))
        assertTrue(GameVersions.notNewerThan("27.1-snapshot-1", "26.3-snapshot-3"))
        assertTrue(GameVersions.releasedBefore("1.12.2", "2018-07-18T15:11:46+00:00"))
        assertFalse(GameVersions.releasedBefore("26.9", "2018-07-18T15:11:46+00:00"))
    }

    @Test fun lwjglSelection() {
        assertEquals("3.3.3", lwjglVersionDir(294))
        assertEquals("3.3.3", lwjglVersionDir(333))
        assertEquals("3.4.1", lwjglVersionDir(341))
    }

    @Test fun argSplitting() {
        assertEquals(listOf("-Xmx2G", "-Dfoo=bar baz", "-XX:+UseG1GC"), "-Xmx2G  \"-Dfoo=bar baz\" -XX:+UseG1GC".splitPreservingQuotes())
        assertEquals(emptyList<String>(), "   ".splitPreservingQuotes())
    }
}
