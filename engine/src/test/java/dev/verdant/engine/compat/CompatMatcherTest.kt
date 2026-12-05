package dev.verdant.engine.compat

import dev.verdant.core.compat.CompatJson
import dev.verdant.core.compat.Match
import dev.verdant.engine.versions.GameVersions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CompatMatcherTest {
    @Before fun manifest() {
        GameVersions.useManifestForTest(
            """{"versions": [
              {"id": "26.2-snapshot-1", "type": "snapshot", "releaseTime": "2026-12-01T10:00:00+00:00"},
              {"id": "26.1",            "type": "release",  "releaseTime": "2026-09-01T10:00:00+00:00"},
              {"id": "26.1-rc-1",       "type": "snapshot", "releaseTime": "2026-08-25T10:00:00+00:00"},
              {"id": "26.1-pre-1",      "type": "snapshot", "releaseTime": "2026-08-10T10:00:00+00:00"},
              {"id": "1.21.11",         "type": "release",  "releaseTime": "2025-12-09T10:00:00+00:00"},
              {"id": "1.20.1",          "type": "release",  "releaseTime": "2023-06-12T13:25:51+00:00"}
            ]}"""
        )
    }

    @Test fun rangesUseReleaseTimes() {
        val m = Match(from = "26.1-pre-1", to = "26.1")
        assertTrue(CompatMatcher.matches(m, "26.1-rc-1", "vanilla"))
        assertTrue(CompatMatcher.matches(m, "26.1", "vanilla"))
        assertFalse(CompatMatcher.matches(m, "1.21.11", "vanilla"))
        assertFalse(CompatMatcher.matches(m, "26.2-snapshot-1", "vanilla"))
    }

    @Test fun unknownVersionCountsAsNewest() {
        assertTrue(CompatMatcher.matches(Match(from = "26.1"), "26.9-snapshot-3", "vanilla"))
        assertFalse(CompatMatcher.matches(Match(to = "26.1"), "26.9-snapshot-3", "vanilla"))
        // An unknown bound never matches, so a typo can't apply a rule everywhere.
        assertFalse(CompatMatcher.matches(Match(from = "26.x"), "26.1", "vanilla"))
    }

    @Test fun typesLoadersAndPatterns() {
        assertTrue(CompatMatcher.matches(Match(types = listOf("snapshot")), "26.1-rc-1", "vanilla"))
        assertFalse(CompatMatcher.matches(Match(types = listOf("snapshot")), "26.1", "vanilla"))
        assertTrue(CompatMatcher.matches(Match(loaders = listOf("Fabric")), "26.1", "fabric"))
        assertFalse(CompatMatcher.matches(Match(loaders = listOf("neoforge")), "26.1", "fabric"))
        assertTrue(CompatMatcher.matches(Match(pattern = "^26\\.2"), "26.2-snapshot-1", "vanilla"))
        assertFalse(CompatMatcher.matches(Match(pattern = "[broken"), "26.1", "vanilla"))
    }

    @Test fun resolveMergesInFileOrder() {
        val file = CompatJson.parse(
            """{"rules": [
                {"comment": "all 26.x", "match": {"pattern": "^26\\."}, "jvmArgs": ["-Da=1"], "graphicsApi": "opengl"},
                {"comment": "snapshots", "match": {"types": ["snapshot"]}, "graphicsApi": "vulkan", "java": 25},
                {"comment": "old", "match": {"to": "1.20.1"}, "jvmArgs": ["-Dold=1"]}
            ]}"""
        )
        val r = CompatMatcher.resolve(file, "26.2-snapshot-1", "vanilla")
        assertEquals(listOf("all 26.x", "snapshots"), r.applied)
        assertEquals("vulkan", r.graphicsApi)
        assertEquals(25, r.java)
        assertEquals(listOf("-Da=1"), r.jvmArgs)
        assertTrue(CompatMatcher.resolve(file, "1.21.11", "vanilla").isEmpty)
    }
}
