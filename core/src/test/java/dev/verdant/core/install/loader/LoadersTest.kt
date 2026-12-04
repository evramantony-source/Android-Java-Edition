package dev.verdant.core.install.loader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LoadersTest {
    @Test fun fabricVersionsUseStableFlag() {
        val json = """[
            {"loader":{"version":"0.16.0-beta.1","stable":false}},
            {"loader":{"version":"0.15.11","stable":true}},
            {"loader":{"version":"0.15.10","stable":true}}
        ]"""
        val list = FabricLikeProvider.parseVersions(json)
        assertEquals(listOf("0.16.0-beta.1", "0.15.11", "0.15.10"), list.map { it.version })
        assertFalse(list[0].stable)
        assertTrue(list[1].recommended)
        assertEquals(1, list.count { it.recommended })
    }

    @Test fun quiltVersionsWithoutStableFlagUseTheName() {
        val json = """[{"loader":{"version":"0.27.0-beta.1"}},{"loader":{"version":"0.26.4"}}]"""
        val list = FabricLikeProvider.parseVersions(json)
        assertFalse(list[0].stable)
        assertTrue(list[1].stable && list[1].recommended)
    }

    @Test fun fabricWithOnlyBetasRecommendsTheNewest() {
        val list = FabricLikeProvider.parseVersions("""[{"loader":{"version":"1.0-rc1","stable":false}}]""")
        assertTrue(list.single().recommended)
    }

    @Test fun mavenMetadata() {
        val xml = "<metadata><versioning><versions><version>1.20.1-47.3.0</version><version> 1.20.1-47.2.0 </version></versions></versioning></metadata>"
        assertEquals(listOf("1.20.1-47.3.0", "1.20.1-47.2.0"), ForgeLikeProvider.parseMavenMetadata(xml))
    }

    @Test fun shortForgeNames() {
        assertEquals("47.3.0", ForgeLikeProvider.shortForge("1.20.1-47.3.0", "1.20.1"))
        assertEquals("10.13.4.1614", ForgeLikeProvider.shortForge("1.7.10-10.13.4.1614-1.7.10", "1.7.10"))
    }

    @Test fun stability() {
        assertTrue(ForgeLikeProvider.isStable("21.1.77"))
        assertFalse(ForgeLikeProvider.isStable("21.2.0-beta"))
        assertFalse(ForgeLikeProvider.isStable("20.2.3-RC1"))
    }

    @Test fun neoForgeMatchesTheGameVersion() {
        val all = listOf("20.4.237", "21.0.167", "21.1.77", "21.1.200", "21.10.5", "26.1.0.1-beta", "26.1.1.3")
        assertEquals(listOf("21.1.77", "21.1.200"), ForgeLikeProvider.neoForgeFor("1.21.1", all))
        assertEquals(listOf("21.0.167"), ForgeLikeProvider.neoForgeFor("1.21", all))
        assertEquals(listOf("20.4.237"), ForgeLikeProvider.neoForgeFor("1.20.4", all))
        assertEquals(listOf("21.10.5"), ForgeLikeProvider.neoForgeFor("1.21.10", all))
        assertEquals(listOf("26.1.0.1-beta"), ForgeLikeProvider.neoForgeFor("26.1", all))
        assertEquals(listOf("26.1.1.3"), ForgeLikeProvider.neoForgeFor("26.1.1", all))
        assertTrue(ForgeLikeProvider.neoForgeFor("1.19.2", all).isEmpty())
    }

    @Test fun versionOrderIsNumericAndTagAware() {
        val sorted = listOf("47.10.0", "47.9.1", "47.10.0-beta", "47.2", "47.10.0.1").sortedWith(VersionOrder)
        assertEquals(listOf("47.2", "47.9.1", "47.10.0-beta", "47.10.0", "47.10.0.1"), sorted)
        assertEquals(0, VersionOrder.compare("1.2.3", "1.2.3"))
        assertTrue(VersionOrder.compare("0.15.11", "0.15.9") > 0)
    }
}
