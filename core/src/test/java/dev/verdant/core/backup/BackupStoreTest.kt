package dev.verdant.core.backup

import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

class BackupStoreTest {
    @get:Rule val tmp = TemporaryFolder()

    private val isolated = GlobalGameSettings(versionIsolation = true)

    private fun setup(): Triple<LauncherPaths, InstanceRepository, BackupStore> {
        val paths = LauncherPaths(tmp.newFolder("root")).also { it.ensure() }
        val repo = InstanceRepository(paths)
        return Triple(paths, repo, BackupStore(paths, repo))
    }

    @Test fun backupAndReplaceRestoresTheOldFiles() = runTest {
        val (paths, repo, store) = setup()
        val inst = repo.create("Survival", "1.20.1")
        val dir = paths.instanceDir(inst.id)
        File(dir, "saves/World/level.dat").apply { parentFile!!.mkdirs(); writeText("v1") }
        File(dir, "mods/a.jar").apply { parentFile!!.mkdirs(); writeText("a") }
        File(dir, "logs/latest.log").apply { parentFile!!.mkdirs(); writeText("log") }

        val b = store.create(inst, isolated, note = "before update")
        assertEquals("before update", b.info.note)
        assertFalse(b.info.shared)
        ZipFile(b.file).use { z ->
            assertTrue(z.getEntry("instance/saves/World/level.dat") != null)
            assertNull(z.getEntry("instance/logs/latest.log"))
        }

        File(dir, "saves/World/level.dat").writeText("v2")
        File(dir, "mods/b.jar").writeText("b")
        val restored = store.restore(store.list(inst.id).single(), replace = true, newName = null, global = isolated)
        assertEquals(inst.id, restored.id)
        assertEquals("v1", File(dir, "saves/World/level.dat").readText())
        assertFalse("files added after the backup are gone", File(dir, "mods/b.jar").exists())
        assertEquals(1, repo.reload().size)
    }

    @Test fun restoreAsNewMakesASecondInstance() = runTest {
        val (paths, repo, store) = setup()
        val inst = repo.create("Creative", "1.21")
        File(paths.instanceDir(inst.id), "options.txt").writeText("fov:90")
        val b = store.create(inst, isolated, includeWorlds = false)
        val copy = store.restore(b, replace = false, newName = "Creative copy", global = isolated)
        assertNotEquals(inst.id, copy.id)
        assertEquals("Creative copy", copy.name)
        assertEquals("fov:90", File(paths.instanceDir(copy.id), "options.txt").readText())
        assertEquals(2, repo.reload().size)
    }

    @Test fun sharedFolderBackupSkipsDownloadsAndRestoresIsolated() = runTest {
        val (paths, repo, store) = setup()
        val shared = GlobalGameSettings(versionIsolation = false)
        val inst = repo.create("Shared", "1.16.5")
        File(paths.gameHome, "saves/W/level.dat").apply { parentFile!!.mkdirs(); writeText("w") }
        File(paths.libraries, "big.jar").apply { parentFile!!.mkdirs(); writeText("lib") }
        val b = store.create(inst, shared)
        assertTrue(b.info.shared)
        ZipFile(b.file).use { z ->
            assertTrue(z.getEntry("shared/saves/W/level.dat") != null)
            assertNull(z.getEntry("shared/libraries/big.jar"))
        }
        val copy = store.restore(b, replace = false, newName = "Isolated", global = shared)
        assertEquals(true, copy.settings.versionIsolation)
        assertEquals("w", File(paths.instanceDir(copy.id), "saves/W/level.dat").readText())
    }

    @Test fun unsafeEntriesAreRefusedAndNothingChanges() = runTest {
        val (paths, repo, store) = setup()
        val inst = repo.create("Target", "1.20.1")
        File(paths.instanceDir(inst.id), "keep.txt").writeText("keep")
        val good = store.create(inst, isolated)
        val evil = File(good.file.parentFile, "evil.zip")
        ZipOutputStream(evil.outputStream()).use { z ->
            ZipFile(good.file).use { src -> src.entries().toList().forEach { e -> z.putNextEntry(ZipEntry(e.name)); z.write(src.getInputStream(e).readBytes()); z.closeEntry() } }
            z.putNextEntry(ZipEntry("instance/../../escape.txt")); z.write("x".toByteArray()); z.closeEntry()
        }
        val bad = store.list(inst.id).first { it.file == evil }
        assertTrue(runCatching { store.restore(bad, replace = true, newName = null, global = isolated) }.isFailure)
        assertEquals("keep", File(paths.instanceDir(inst.id), "keep.txt").readText())
        assertFalse(File(paths.root, "escape.txt").exists())
        assertTrue(paths.instances.listFiles()!!.none { it.name.startsWith(".") })
    }

    @Test fun importRejectsOtherZips() = runTest {
        val (_, _, store) = setup()
        val other = tmp.newFile("other.zip")
        ZipOutputStream(other.outputStream()).use { z -> z.putNextEntry(ZipEntry("a.txt")); z.closeEntry() }
        assertNull(store.importFile(other))
    }
}
