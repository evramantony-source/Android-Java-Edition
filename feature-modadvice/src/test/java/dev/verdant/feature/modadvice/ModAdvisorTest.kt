package dev.verdant.feature.modadvice

import dev.verdant.core.compat.AndroidAlternative
import dev.verdant.core.compat.AndroidMod
import dev.verdant.core.compat.CompatJson
import dev.verdant.core.launch.IssueLevel
import dev.verdant.core.launch.LaunchFix
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.ModMeta
import dev.verdant.core.repo.ModMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ModAdvisorTest {
    private fun fabric(id: String, depends: Map<String, String> = emptyMap(), breaks: Map<String, String> = emptyMap(), version: String = "1.0.0",
                       provides: List<String> = emptyList(), nested: List<String> = emptyList()) =
        ModMeta(id, id.replaceFirstChar { it.uppercase() }, version, null, emptyList(), "Fabric", depends = depends, breaks = breaks, provides = provides, nested = nested)

    private fun on(meta: ModMeta) = InstalledMod("${meta.id}.jar", true, meta)
    private fun off(meta: ModMeta) = InstalledMod("${meta.id}.jar", false, meta)

    @Test
    fun fabricRanges() {
        assertEquals(true, VersionRanges.fabric(">=1.20 <1.21", "1.20.1"))
        assertEquals(false, VersionRanges.fabric(">=1.20 <1.21", "1.21"))
        assertEquals(true, VersionRanges.fabric("~1.20.1", "1.20.4"))
        assertEquals(false, VersionRanges.fabric("~1.20.1", "1.21.1"))
        assertEquals(true, VersionRanges.fabric("1.20.x", "1.20.6"))
        assertEquals(false, VersionRanges.fabric("1.20.x", "1.19.4"))
        assertEquals(true, VersionRanges.fabric("1.19.4 || 1.20.1", "1.20.1"))
        assertEquals(false, VersionRanges.fabric("1.20.1", "1.20.2"))
        assertEquals(true, VersionRanges.fabric("*", "26.1"))
        assertEquals(true, VersionRanges.fabric(">=1.21-alpha.24.10.a", "1.21.1"))
        assertEquals(true, VersionRanges.fabric("^1.20.1", "1.21.4"))
        assertEquals(true, VersionRanges.fabric("<2.0", "1.6.9"))
        assertEquals(false, VersionRanges.fabric("<2.0", "2.0.1-a"))
        // Snapshots and placeholders: don't know, so no warning.
        assertNull(VersionRanges.fabric(">=1.20", "24w10a"))
        assertNull(VersionRanges.fabric("\${mc_version}", "1.20.1"))
    }

    @Test
    fun mavenRanges() {
        assertEquals(true, VersionRanges.maven("[1.20.1,1.21)", "1.20.1"))
        assertEquals(false, VersionRanges.maven("[1.20.1,1.21)", "1.21"))
        assertEquals(true, VersionRanges.maven("[1.20,)", "1.21.1"))
        assertEquals(true, VersionRanges.maven("[1.20.1]", "1.20.1"))
        assertEquals(false, VersionRanges.maven("[1.20.1]", "1.20.2"))
        assertEquals(true, VersionRanges.maven("[1.18,1.18.2],[1.20,)", "1.20.4"))
        assertEquals(false, VersionRanges.maven("[1.18,1.18.2],[1.20,)", "1.19.2"))
        // A bare version in mods.toml is only a recommendation.
        assertEquals(true, VersionRanges.maven("1.20.1", "1.21"))
    }

    @Test
    fun missingDependencyOffersInstall() {
        val issues = ModAdvisor.check("1.21.1", LoaderType.FABRIC, listOf(on(fabric("sodiumextra", mapOf("sodium" to "*", "fabricloader" to ">=0.15", "minecraft" to "1.21.x")))), emptyList())
        assertEquals(1, issues.size)
        assertEquals("advice-missing:sodium", issues[0].id)
        assertEquals(IssueLevel.BLOCKER, issues[0].level)
        assertEquals(LaunchFix.InstallMod("sodium", "Sodium"), issues[0].fix)
    }

    @Test
    fun bundledAndProvidedIdsCount() {
        val api = fabric("fabric-api", provides = listOf("fabric"), nested = listOf("fabric-api-base", "fabric-rendering-v1"))
        val user = fabric("cool", mapOf("fabric-api-base" to "*", "fabric" to "*", "java" to ">=17", "mixinextras" to "*"))
        assertTrue(ModAdvisor.check("1.20.1", LoaderType.FABRIC, listOf(on(api), on(user)), emptyList()).isEmpty())
    }

    @Test
    fun disabledDependencyIsTurnedBackOn() {
        val issues = ModAdvisor.check("1.20.1", LoaderType.FABRIC, listOf(on(fabric("iris", mapOf("sodium" to "*"))), off(fabric("sodium"))), emptyList())
        assertEquals(listOf("advice-enable"), issues.map { it.id })
        assertEquals(LaunchFix.EnableMods(listOf("sodium.jar")), issues[0].fix)
    }

    @Test
    fun breaksAndGameVersion() {
        val mods = listOf(
            on(fabric("sodium", breaks = mapOf("optifabric" to "*"))),
            on(fabric("optifabric")),
            on(fabric("oldmod", mapOf("minecraft" to "~1.19.2"))),
            on(fabric("rangemod", breaks = mapOf("sodium" to "<0.5"))), // sodium 1.0.0 isn't in the range: no issue
        )
        val issues = ModAdvisor.check("1.20.1", LoaderType.FABRIC, mods, emptyList())
        assertEquals(setOf("advice-breaks:sodium:optifabric", "advice-mcversion"), issues.map { it.id }.toSet())
        assertEquals(LaunchFix.DisableMods(listOf("optifabric.jar")), issues.first { it.id.startsWith("advice-breaks") }.fix)
        assertEquals(LaunchFix.DisableMods(listOf("oldmod.jar")), issues.first { it.id == "advice-mcversion" }.fix)
    }

    @Test
    fun forgeRangesUseMavenSyntax() {
        val m = ModMeta("create", "Create", "0.5.1", null, emptyList(), "Forge", depends = mapOf("minecraft" to "[1.20.1,1.21)", "forge" to "[47,)", "flywheel" to "*"))
        val issues = ModAdvisor.check("1.20.1", LoaderType.FORGE, listOf(on(m)), emptyList())
        assertEquals(listOf("advice-missing:flywheel"), issues.map { it.id })
    }

    @Test
    fun androidListMatchesAndFixes() {
        val list = listOf(
            AndroidMod("Physics Mod", ids = listOf("physicsmod"), severity = "crash", reason = "no PhysX"),
            AndroidMod("OptiFine", ids = listOf("optifabric"), files = listOf("^optifine[^/]*\\.jar$"), severity = "warning", reason = "limits",
                alternative = AndroidAlternative("Sodium", mapOf("Fabric" to "sodium", "Forge" to "embeddium"))),
            AndroidMod("Gun Mod", ids = listOf("cgm"), severity = "broken", reason = "1.16.5 only", mcVersions = "1.16.x"),
            AndroidMod("Distant Horizons", ids = listOf("distanthorizons"), severity = "broken", reason = "<2", modVersions = "<2.0",
                alternative = AndroidAlternative("Distant Horizons 2", mapOf("*" to "distanthorizons"))),
        )
        val mods = listOf(
            on(fabric("physicsmod")), on(fabric("cgm")), on(fabric("distanthorizons", version = "1.6.11")),
            InstalledMod("OptiFine_1.20.1_HD_U_I6.jar", true, null),
        )
        val all = ModAdvisor.check("1.20.1", LoaderType.FABRIC, mods, list)
        assertEquals(setOf("advice-android:physicsmod", "advice-android:optifabric", "advice-android:distanthorizons"), all.map { it.id }.toSet())
        assertEquals(LaunchFix.DisableMods(listOf("physicsmod.jar")), all.first { it.id == "advice-android:physicsmod" }.fix)
        assertEquals(LaunchFix.ReplaceMod(listOf("OptiFine_1.20.1_HD_U_I6.jar"), "sodium", "Sodium"), all.first { it.id == "advice-android:optifabric" }.fix)
        assertEquals(LaunchFix.ReplaceMod(listOf("distanthorizons.jar"), "distanthorizons", "Distant Horizons 2"), all.first { it.id == "advice-android:distanthorizons" }.fix)
        // The launch check leaves out warnings, and what the player waved off.
        val launch = ModAdvisor.check("1.20.1", LoaderType.FABRIC, mods, list, ignored = setOf("advice-android:physicsmod"), launchOnly = true)
        assertEquals(listOf("advice-android:distanthorizons"), launch.map { it.id })
        // Distant Horizons 2.x is fine.
        assertTrue(ModAdvisor.check("1.20.1", LoaderType.FABRIC, listOf(on(fabric("distanthorizons", version = "2.3.0-b"))), list).isEmpty())
    }

    @Test
    fun otherLoaderJarsAndVanillaAreLeftToTheBaseCheck() {
        val forgeJar = InstalledMod("jei.jar", true, ModMeta("jei", "JEI", "1", null, emptyList(), "Forge", depends = mapOf("missing" to "*")))
        assertTrue(ModAdvisor.check("1.20.1", LoaderType.FABRIC, listOf(forgeJar), emptyList()).isEmpty())
        assertTrue(ModAdvisor.check("1.20.1", LoaderType.VANILLA, listOf(on(fabric("x", mapOf("y" to "*")))), emptyList()).isEmpty())
    }

    @Test
    fun browseAdviceBySlug() {
        val list = listOf(AndroidMod("WebDisplays", slugs = listOf("webdisplays"), severity = "crash", reason = "browser"))
        val a = ModAdvisor.forProject("WebDisplays", "1.20.1", LoaderType.FORGE, list)
        assertEquals(1, a.size)
        assertEquals("WebDisplays crashes on Android", a[0].title)
        assertTrue(ModAdvisor.forProject("sodium", "1.20.1", LoaderType.FABRIC, list).isEmpty())
    }

    /** The shipped compat/overrides.json parses, and every Android entry has a reason, a source and a valid severity. */
    @Test
    fun shippedAndroidListIsValid() {
        val f = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "compat/overrides.json") }.first { it.isFile }
        val list = CompatJson.parse(f.readText()).androidMods
        assertTrue(list.size >= 10)
        for (e in list) {
            assertTrue(e.name, e.reason.isNotBlank() && e.sources.isNotEmpty() && (e.ids.isNotEmpty() || e.files.isNotEmpty()))
            assertTrue(e.name, e.severity in setOf("crash", "broken", "warning"))
            e.files.forEach { Regex(it) }
            e.mcVersions?.let { assertTrue(e.name, VersionRanges.fabric(it, "1.12.2") != null) }
        }
    }

    @Test
    fun nestedJarIdsAreRead() {
        fun jar(entries: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { bo ->
            ZipOutputStream(bo).use { z -> entries.forEach { (n, b) -> z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() } }
        }.toByteArray()
        val inner2 = jar(mapOf("fabric.mod.json" to """{"id":"deep-lib","version":"1"}""".toByteArray()))
        val inner = jar(mapOf("fabric.mod.json" to """{"id":"fabric-api-base","version":"1","provides":["fabric-base"],"jars":[{"file":"META-INF/jars/deep.jar"}]}""".toByteArray(),
            "META-INF/jars/deep.jar" to inner2))
        val outer = jar(mapOf("fabric.mod.json" to """{"id":"fabric-api","name":"Fabric API","version":"0.92","jars":[{"file":"META-INF/jars/base.jar"}]}""".toByteArray(),
            "META-INF/jars/base.jar" to inner))
        val f = File.createTempFile("outer", ".jar").apply { writeBytes(outer); deleteOnExit() }
        val meta = ModMetadata.read(f)!!
        assertEquals("fabric-api", meta.id)
        assertEquals(setOf("fabric-api-base", "fabric-base", "deep-lib"), meta.nested.toSet())
        assertFalse(meta.nested.contains("fabric-api"))
    }
}
