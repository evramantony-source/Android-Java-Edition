package dev.verdant.engine

import dev.verdant.engine.launch.lwjglVersionDir
import dev.verdant.engine.launch.splitPreservingQuotes
import dev.verdant.engine.renderer.McVersions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineHelpersTest {
    @Test fun releaseOrdering() {
        assertEquals(0, McVersions.compare("1.21", "1.21.0"))
        assertTrue(McVersions.compare("1.21", "1.21.4") < 0)
        assertTrue(McVersions.compare("1.21.10", "1.21.4") > 0)
        assertTrue(McVersions.compare("1.12.2", "1.16.5") < 0)
        assertTrue(McVersions.compare("1.20.1-pre1", "1.20.1") < 0)
        assertTrue(McVersions.compare("1.21-rc1", "1.20.6") > 0)
        assertTrue(McVersions.compare("24w14a", "1.21.4") > 0)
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
