package dev.verdant.core.repo

import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.InstanceSettings
import dev.verdant.core.paths.LauncherPaths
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

class InstanceRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun repo() = InstanceRepository(LauncherPaths(tmp.root).also { it.ensure() })

    @Test fun createWritesFolderAndJson() = runTest {
        val r = repo()
        val a = r.create("My World!", "1.21.4")
        assertEquals("my-world", a.id)
        assertTrue(File(tmp.root, "instances/my-world/instance.json").isFile)
        val b = r.create("My World!", "1.21.4")
        assertEquals("my-world-2", b.id)
        assertEquals(2, repo().reload().size)
    }

    @Test fun fixedIdReusesExistingInstance() = runTest {
        val r = repo()
        val a = r.create("Debug 1.21.4", "1.21.4", id = "debug-1.21.4")
        val b = r.create("Other name", "1.21.4", id = "debug-1.21.4")
        assertEquals(a, b)
    }

    @Test fun updateRenamePinAndSort() = runTest {
        val r = repo()
        val a = r.create("Alpha", "1.20.1")
        val b = r.create("Beta", "1.20.1")
        r.setPinned(b.id, true)
        r.rename(a.id, "  ")
        assertEquals("Alpha", r.get(a.id)!!.name)
        assertEquals(listOf(b.id, a.id), r.instances.value.map { it.id })
        r.update(a.id) { it.copy(settings = InstanceSettings(ramMb = 3072)) }
        assertEquals(3072, repo().reload().first { it.id == a.id }.settings.ramMb)
    }

    @Test fun duplicateCopiesFilesAndResetsStats() = runTest {
        val r = repo()
        val a = r.create("Survival", "1.20.1")
        File(tmp.root, "instances/${a.id}/saves/world/level.dat").apply { parentFile!!.mkdirs(); writeText("x") }
        InstanceRepository.addPlayTime(File(tmp.root, "instances/${a.id}"), 5000)
        val copy = r.duplicate(a.id, "Survival copy")!!
        assertNotEquals(a.id, copy.id)
        assertTrue(File(tmp.root, "instances/${copy.id}/saves/world/level.dat").isFile)
        assertEquals(0L, copy.playTimeMs)
    }

    @Test fun deleteRemovesFolder() = runTest {
        val r = repo()
        val a = r.create("Gone", "1.16.5")
        r.delete(a.id)
        assertFalse(File(tmp.root, "instances/${a.id}").exists())
        assertNull(r.get(a.id))
    }

    @Test fun playTimeAddsUp() = runTest {
        val r = repo()
        val a = r.create("Timed", "1.12.2")
        val dir = File(tmp.root, "instances/${a.id}")
        InstanceRepository.addPlayTime(dir, 60_000)
        InstanceRepository.addPlayTime(dir, 30_000)
        InstanceRepository.addPlayTime(dir, -5)
        assertEquals(90_000L, r.reload().first().playTimeMs)
    }

    @Test fun gameDirFollowsIsolation() = runTest {
        val paths = LauncherPaths(tmp.root).also { it.ensure() }
        val r = InstanceRepository(paths)
        val a = r.create("Iso", "1.21.4")
        assertEquals(paths.instanceDir(a.id), r.gameDirFor(a, GlobalGameSettings(versionIsolation = true)))
        assertEquals(paths.gameHome, r.gameDirFor(a, GlobalGameSettings(versionIsolation = false)))
        val forced = a.copy(settings = InstanceSettings(versionIsolation = true))
        assertEquals(paths.instanceDir(a.id), r.gameDirFor(forced, GlobalGameSettings(versionIsolation = false)))
    }

    @Test fun slugs() {
        assertEquals("fabric-1.21-sodium", InstanceRepository.slug("Fabric 1.21 + Sodium"))
        assertEquals("instance", InstanceRepository.slug("!!!"))
    }

    @Test fun corruptJsonIsSkipped() = runTest {
        File(tmp.root, "instances/bad").mkdirs()
        File(tmp.root, "instances/bad/instance.json").writeText("{not json")
        val r = repo()
        r.create("Good", "1.21.4")
        assertEquals(listOf("good"), r.reload().map { it.id })
    }
}
