package dev.verdant.core.install.loader

import dev.verdant.core.compat.CompatFile
import dev.verdant.core.compat.CompatJson
import dev.verdant.core.compat.LoaderRule
import dev.verdant.core.compat.TestedLoader
import dev.verdant.core.install.LenientJson
import dev.verdant.core.model.LoaderType
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class LoadersTest {
    private fun resource(name: String) = javaClass.getResource("/loaders/$name")!!.readText()
    private fun pick(type: LoaderType, mc: String, list: List<LoaderVersion>, compat: CompatFile = CompatFile()) =
        LoaderAdvice.advise(type, mc, list, compat).filter { it.suggested }.also { assertTrue(it.size <= 1) }.firstOrNull()
    /** The rules the app ships. */
    private val shipped = CompatJson.parse(File("../compat/overrides.json").readText())

    @Test fun fabricVersionsUseStableFlag() {
        val json = """[
            {"loader":{"version":"0.16.0-beta.1","stable":false}},
            {"loader":{"version":"0.15.11","stable":true}},
            {"loader":{"version":"0.15.10","stable":true}}
        ]"""
        val list = FabricLikeProvider.parseVersions(json)
        assertEquals(listOf("0.16.0-beta.1", "0.15.11", "0.15.10"), list.map { it.version })
        assertFalse(list[0].stable)
        assertEquals("0.15.11", pick(LoaderType.FABRIC, "1.20.1", list)?.version)
    }

    /** Fabric's real list marks only the build it stands behind; the others are finished builds, not betas. */
    @Test fun fabricUnmarkedBuildsArentBetas() {
        val list = FabricLikeProvider.parseVersions("""[{"loader":{"version":"0.20.2","stable":false}},{"loader":{"version":"0.20.1","stable":true}},{"loader":{"version":"0.20.0","stable":false}}]""")
        assertTrue(list.none { it.beta })
        assertEquals("0.20.1", pick(LoaderType.FABRIC, "26.4.1", list)?.version)
    }

    /**
     * Quilt's real answer for 26.4.1 (December 2026): 313 builds in no particular order, 0.24.0 being
     * the first finished one. The launcher took that one as the newest.
     */
    @Test fun quiltsRealListIsSortedByNumber() {
        val json = resource("quilt-26.4.1.json")
        val served = Regex("\"version\": \"([^\"]+)\"\\}").findAll(json).map { it.groupValues[1] }.toList()
        assertEquals("the list no longer shows the problem", "0.24.0", served.first { !isPreRelease(it) })
        val list = FabricLikeProvider.parseVersions(json)
        assertEquals(313, list.size)
        assertEquals("0.31.0-beta.9", list.first().version)
        assertTrue(list.map { it.version }.containsAll(listOf("0.24.0", "0.30.2", "0.31.0-beta.9")))
        for (compat in listOf(CompatFile(), shipped)) for (mc in listOf("26.4.1", "1.21.11", "1.20.1")) {
            val p = pick(LoaderType.QUILT, mc, list, compat)
            assertNotEquals("0.24.0", p?.version)
            assertEquals("0.30.2", p?.version)
            assertFalse(p!!.beta)
        }
    }

    @Test fun aBetaIsPickedOnlyWhenNoFinishedBuildWorks() {
        val list = listOf("0.31.0-beta.9", "0.30.2", "0.24.0").map { LoaderVersion(it, beta = isPreRelease(it), stable = !isPreRelease(it)) }
        val needsBeta = CompatFile(loaderRules = listOf(LoaderRule("quilt", mcFrom = "26.4", min = "0.31.0-beta.1", reason = "r")))
        val beta = pick(LoaderType.QUILT, "26.4.1", list, needsBeta)!!
        assertEquals("0.31.0-beta.9", beta.version)
        assertTrue(beta.beta)
        assertEquals("0.30.2", pick(LoaderType.QUILT, "26.3", list, needsBeta)?.version)
        val broken = CompatFile(loaderRules = listOf(LoaderRule("quilt", min = "0.25.0", broken = listOf("0.30.2"), reason = "r")))
        assertEquals("0.31.0-beta.9", pick(LoaderType.QUILT, "26.4.1", list, broken)?.version)
        val none = CompatFile(loaderRules = listOf(LoaderRule("quilt", mcFrom = "26.4", unsupported = true, reason = "r")))
        assertNull(pick(LoaderType.QUILT, "26.4.1", list, none))
        assertNull(pick(LoaderType.QUILT, "26.4-pre-1", list, none))
    }

    @Test fun shippedRules() {
        fun problem(type: LoaderType, mc: String, v: String) = LoaderAdvice.problem(type, mc, v, shipped.loaderRules)
        assertTrue(problem(LoaderType.QUILT, "26.4.1", "0.24.0")!!.blocks)
        assertEquals("0.30.0", problem(LoaderType.QUILT, "26.1", "0.29.2")!!.min)
        assertNull(problem(LoaderType.QUILT, "26.4.1", "0.30.0"))
        assertNull(problem(LoaderType.QUILT, "26.4.1", "0.31.0-beta.9"))
        // Works there, so launches aren't stopped; the instance page offers the update.
        assertFalse(problem(LoaderType.QUILT, "1.21.11", "0.24.0")!!.blocks)
        assertNull(problem(LoaderType.QUILT, "1.21.11", "0.23.1"))
        assertTrue(problem(LoaderType.FABRIC, "26.1", "0.16.13")!!.blocks)
        assertNull(problem(LoaderType.FABRIC, "1.21.11", "0.16.13"))
        assertNull(problem(LoaderType.LEGACY_FABRIC, "1.12.2", "0.16.13"))
    }

    @Test fun onlyTheExactTestedBuildCountsAsTested() {
        val list = listOf("0.30.3", "0.30.2").map { LoaderVersion(it) }
        val c = CompatFile(testedLoaders = listOf(TestedLoader("quilt", "1.21.11", "0.30.2", "pass"), TestedLoader("quilt", "26.4.1", "0.30.3", "started")))
        val r = LoaderAdvice.advise(LoaderType.QUILT, "1.21.11", list, c)
        assertEquals(listOf(TestResult.NONE, TestResult.PASSED), r.map { it.tested })
        assertTrue(r[0].suggested)
        assertEquals(TestResult.STARTED, LoaderAdvice.advise(LoaderType.QUILT, "26.4.1", list, c)[0].tested)
        assertTrue(LoaderAdvice.advise(LoaderType.FABRIC, "1.21.11", list, c).all { it.tested == TestResult.NONE })
    }

    /** Quilt lists 0.30.2 for 26.4.1 but answers 404 for its profile; the one built here matches the published 0.30.1 one. */
    @Test fun profileBuiltFromTheListMatchesThePublishedOne() {
        val entry = LenientJson.parseToJsonElement(resource("quilt-26.4.1.json")).jsonArray.map { it.jsonObject }
            .associateBy { it["loader"]!!.jsonObject["version"]!!.jsonPrimitive.content }
        val published = LenientJson.parseToJsonElement(resource("quilt-0.30.1-26.4.1-profile.json")).jsonObject
        val built = FabricLikeProvider.buildProfile(LoaderType.QUILT, "26.4.1", "0.30.1", entry.getValue("0.30.1"), server = false)
        assertEquals(published.filterKeys { it != "releaseTime" && it != "time" }, built.toMap())
        val server = FabricLikeProvider.buildProfile(LoaderType.QUILT, "26.4.1", "0.30.2", entry.getValue("0.30.2"), server = true)
        assertEquals("org.quiltmc.loader.impl.launch.knot.KnotServer", server["mainClass"]!!.jsonPrimitive.content)
        assertEquals("quilt-loader-0.30.2-26.4.1", server["id"]!!.jsonPrimitive.content)
    }

    @Test fun optiFineEditionsSortByNumber() {
        val sorted = listOf("HD_U_J9", "HD_U_J10", "HD_U_J9_pre10", "HD_U_J9_pre9", "HD_U_I7").sortedWith(EditionOrder.reversed())
        assertEquals(listOf("HD_U_J10", "HD_U_J9", "HD_U_J9_pre10", "HD_U_J9_pre9", "HD_U_I7"), sorted)
    }

    @Test fun neoForgeBetasOnly() {
        val list = listOf("26.4.1.9-beta", "26.4.1.10-beta").sortedWith(VersionOrder.reversed()).map { LoaderVersion(it, stable = false, beta = true) }
        assertEquals("26.4.1.10-beta", pick(LoaderType.NEOFORGE, "26.4.1", list)?.version)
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
