package dev.verdant.core.launch

import dev.verdant.core.model.LoaderType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PreLaunchCheckerTest {
    private val base = CheckInput(mcVersion = "1.20.1", loader = LoaderType.VANILLA, allocatedRamMb = 2048)
    private fun ids(i: CheckInput) = PreLaunchChecker.check(i).map { it.id }

    @Test fun healthyLaunchHasNoIssues() {
        assertEquals(emptyList<String>(), ids(base.copy(freeStorageBytes = 8L shl 30, missingFiles = 0, totalRamMb = 8192, availableRamMb = 4000, requiredJava = 17, chosenJava = 17)))
    }

    @Test fun storage() {
        val gb = 1L shl 30
        assertEquals(listOf("storage"), ids(base.copy(freeStorageBytes = gb / 2, missingFiles = 100)))
        assertEquals(emptyList<String>(), ids(base.copy(freeStorageBytes = gb / 2, missingFiles = 0)))
        val tiny = PreLaunchChecker.check(base.copy(freeStorageBytes = 50L shl 20, missingFiles = 0)).single()
        assertEquals(IssueLevel.BLOCKER, tiny.level)
        assertEquals(LaunchFix.OpenStorageSettings, tiny.fix)
        // Offline with files left to download can't work at all.
        assertEquals(listOf("offline"), ids(base.copy(freeStorageBytes = 8 * gb, missingFiles = 3, online = false)))
        assertEquals(emptyList<String>(), ids(base.copy(freeStorageBytes = 8 * gb, missingFiles = 0, online = false)))
    }

    @Test fun memory() {
        assertEquals(2560, PreLaunchChecker.safeMaxMemory(4096))
        val high = PreLaunchChecker.check(base.copy(totalRamMb = 4096, allocatedRamMb = 3800)).single()
        assertEquals("memory-high", high.id)
        assertEquals(IssueLevel.BLOCKER, high.level)
        assertEquals(LaunchFix.SetMemory(2048), high.fix)
        assertEquals(IssueLevel.WARNING, PreLaunchChecker.check(base.copy(totalRamMb = 4096, allocatedRamMb = 3072)).single().level)

        val mods = (1..60).map { ModJar("m$it.jar", "m$it", "Fabric", 0) }
        val low = PreLaunchChecker.check(base.copy(loader = LoaderType.FABRIC, totalRamMb = 12288, allocatedRamMb = 2048, mods = mods)).single()
        assertEquals("memory-low", low.id)
        assertEquals(LaunchFix.SetMemory(4096), low.fix)
        // Small devices are never told to use more than they can.
        assertEquals(2560, PreLaunchChecker.recommendedMemory(4096, LoaderType.FORGE, 120))

        assertEquals(listOf("memory-busy"), ids(base.copy(totalRamMb = 8192, availableRamMb = 1500, allocatedRamMb = 2048)))
    }

    @Test fun java() {
        val old = PreLaunchChecker.check(base.copy(requiredJava = 17, chosenJava = 8)).single()
        assertEquals(IssueLevel.BLOCKER, old.level)
        assertEquals(LaunchFix.AutomaticJava, old.fix)
        assertEquals(listOf("java-new"), ids(base.copy(mcVersion = "1.12.2", loader = LoaderType.FORGE, requiredJava = 8, chosenJava = 17)))
        assertEquals(emptyList<String>(), ids(base.copy(mcVersion = "1.12.2", requiredJava = 8, chosenJava = 17)))
        assertEquals(emptyList<String>(), ids(base.copy(requiredJava = 17, chosenJava = null)))
    }

    @Test fun renderer() {
        val r = PreLaunchChecker.check(base.copy(chosenRenderer = Triple("gl4es", "GL4ES", false), bestRenderer = "mobileglues" to "MobileGlues")).single()
        assertEquals(LaunchFix.UseRenderer("mobileglues", "MobileGlues"), r.fix)
        assertEquals(emptyList<String>(), ids(base.copy(chosenRenderer = Triple("gl4es", "GL4ES", true))))
    }

    @Test fun modsForTheWrongLoaderOrTwice() {
        val mods = listOf(
            ModJar("sodium.jar", "sodium", "Fabric", 1),
            ModJar("jei.jar", "jei", "Forge", 1),
            ModJar("jei-old.jar", "jei", "Forge", 0),
            ModJar("jei-new.jar", "jei", "Forge", 5),
            ModJar("lib.jar", null, null, 0),
        )
        val issues = PreLaunchChecker.check(base.copy(loader = LoaderType.FORGE, mods = mods))
        assertEquals(LaunchFix.DisableMods(listOf("sodium.jar")), issues.first { it.id == "mods-loader" }.fix)
        assertEquals(LaunchFix.DisableMods(listOf("jei.jar", "jei-old.jar")), issues.first { it.id == "mods-duplicate" }.fix)
        assertTrue(issues.all { it.level == IssueLevel.BLOCKER })
        // Quilt runs Fabric mods; NeoForge 1.20.1 runs Forge mods.
        assertEquals(emptyList<String>(), ids(base.copy(loader = LoaderType.QUILT, mods = listOf(ModJar("a.jar", "a", "Fabric", 0)))))
        assertEquals(emptyList<String>(), ids(base.copy(loader = LoaderType.NEOFORGE, mods = listOf(ModJar("a.jar", "a", "Forge", 0)))))
        assertEquals(listOf("mods-loader"), ids(base.copy(mcVersion = "1.21.1", loader = LoaderType.NEOFORGE, mods = listOf(ModJar("a.jar", "a", "Forge", 0)))))
    }

    @Test fun blockersComeFirst() {
        val issues = PreLaunchChecker.check(base.copy(powerSaveMode = true, requiredJava = 21, chosenJava = 17))
        assertEquals(listOf("java-old", "power-save"), issues.map { it.id })
    }

    @Test fun loaderKnownNotToWork() {
        val p = dev.verdant.core.install.loader.LoaderProblem(true, "Too old.", "0.30.0")
        val i = base.copy(mcVersion = "26.4.1", loader = LoaderType.QUILT, loaderVersion = "0.24.0", loaderProblem = p)
        val issue = PreLaunchChecker.check(i.copy(loaderUpdate = "0.30.2" to "0.30.2")).single()
        assertEquals("loader-old", issue.id)
        assertEquals(IssueLevel.BLOCKER, issue.level)
        assertEquals(LaunchFix.UpdateLoader("Quilt", "0.30.2", "0.30.2"), issue.fix)
        // Offline: the oldest build known to work.
        assertEquals(LaunchFix.UpdateLoader("Quilt", "0.30.0", "0.30.0"), PreLaunchChecker.check(i).single().fix)
        val none = PreLaunchChecker.check(i.copy(loaderProblem = p.copy(unsupported = true))).single()
        assertEquals("loader-unsupported", none.id)
        assertEquals(null, none.fix)
        assertTrue(none.detail.contains("Fabric"))
        // Works, only outdated: nothing stops the launch.
        assertEquals(emptyList<String>(), ids(i.copy(loaderProblem = p.copy(blocks = false))))
    }

    @Test fun packFilesStopPlayOnlyWhileTheCheckerModIsOn() {
        val missing = MissingPackFiles(listOf("A", "B", "C", "D"), canDownload = true, hasKey = true)
        val i = base.copy(loader = LoaderType.FABRIC, packFiles = missing, mods = listOf(ModJar("checker.jar", "missingmodschecker", "Fabric", 0)))
        val issues = PreLaunchChecker.check(i).associateBy { it.id }
        assertEquals(LaunchFix.GetPackFiles(4), issues.getValue("pack-files").fix)
        assertEquals(LaunchFix.DisableMods(listOf("checker.jar")), issues.getValue("pack-files-checker").fix)
        val noKey = PreLaunchChecker.check(i.copy(packFiles = missing.copy(canDownload = false, hasKey = false))).first { it.id == "pack-files" }
        assertEquals(null, noKey.fix)
        assertTrue(noKey.detail, "Settings → CurseForge" in noKey.detail)
        assertTrue(PreLaunchChecker.check(i.copy(mods = emptyList())).none { it.id.startsWith("pack-files") })
    }
}
