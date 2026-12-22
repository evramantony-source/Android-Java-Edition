package dev.verdant.feature.sync

import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.Instance
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SyncEngineTest {
    private val global = GlobalGameSettings()

    /** One launcher install ("device") sharing [shared] as its backup folder. */
    private inner class Device(name: String, shared: File) {
        val root: File = Files.createTempDirectory("dev-$name").toFile()
        val repo = InstanceRepository(LauncherPaths(root))
        val engine = SyncEngine(FileSyncFolder(shared), repo, name.lowercase() + "id", name, File(root, "cache"))
        fun game(i: Instance) = repo.gameDirFor(i, global)
        fun world(i: Instance, w: String) = File(game(i), "saves/$w")
        fun writeWorld(i: Instance, w: String, data: String) {
            val d = world(i, w)
            File(d, "region").mkdirs()
            File(d, "level.dat").writeText("level:$w")
            File(d, "region/r.0.0.mca").writeText(data)
            File(d, "session.lock").writeText("${System.nanoTime()}") // changes every session; ignored
        }
        fun region(i: Instance, w: String) = File(world(i, w), "region/r.0.0.mca").readText()
    }

    private fun shared() = Files.createTempDirectory("syncfolder").toFile()

    @Test
    fun phoneToTabletAndBackWithConflict() = runTest {
        val folder = shared()
        val phone = Device("Phone", folder)
        val tablet = Device("Tablet", folder)

        // Phone: an instance with a world and options.
        val inst = phone.repo.create("Survival", "1.21.1")
        phone.writeWorld(inst, "World1", "v1")
        File(phone.game(inst), "options.txt").writeText("renderDistance:12\n")
        val b1 = phone.engine.backup(inst, global, includeMods = false, keep = 5)
        assertFalse(b1.skipped)
        assertEquals(setOf("World1"), b1.snapshot!!.worlds.keys)

        // Nothing changed (session.lock aside): skipped.
        phone.writeWorld(inst, "World1", "v1")
        assertTrue(phone.engine.backup(inst, global, false, 5).skipped)

        // Tablet: the instance isn't there yet; restore makes it.
        tablet.repo.reload()
        val remote = tablet.engine.remote().single()
        assertEquals(inst.id, remote.syncId)
        val plan = tablet.engine.plan(remote.latest, global)
        assertNull(plan.local)
        assertEquals(WorldStatus.NEW, plan.worlds.single().status)
        val r = tablet.engine.restore(plan, emptyMap(), settings = false, mods = false, global = global)
        val tInst = r.instance
        assertEquals("v1", tablet.region(tInst, "World1"))
        assertEquals("renderDistance:12\n", File(tablet.game(tInst), "options.txt").readText())
        assertEquals(inst.id, tablet.engine.syncId(tInst))

        // Tablet plays and backs up into the same timeline.
        tablet.writeWorld(tInst, "World1", "v2-tablet")
        val b2 = tablet.engine.backup(tInst, global, false, 5)
        assertEquals(inst.id, b2.snapshot!!.syncId)
        assertTrue(b2.warnings.isEmpty())

        // Phone hasn't played since: the tablet's copy is simply newer and is taken by default.
        phone.repo.reload()
        val p2 = phone.engine.plan(phone.engine.remote().single().latest, global)
        assertEquals(WorldStatus.BACKUP_NEWER, p2.worlds.single().status)
        phone.engine.restore(p2, emptyMap(), false, false, global)
        assertEquals("v2-tablet", phone.region(inst, "World1"))
        assertEquals("v1", File(phone.game(inst), ".verdant/sync-replaced/World1/region/r.0.0.mca").readText())

        // Both play without syncing: a conflict.
        phone.writeWorld(inst, "World1", "v3-phone")
        phone.engine.backup(inst, global, false, 5)
        tablet.writeWorld(tInst, "World1", "v3-tablet")
        val b3 = tablet.engine.backup(tInst, global, false, 5)
        assertEquals(1, b3.warnings.size) // "also changed on Phone": both copies kept
        tablet.repo.reload()
        val phoneSnap = tablet.engine.snapshots(inst.id).first { it.device == "Phone" }
        val p3 = tablet.engine.plan(phoneSnap, global)
        assertEquals(WorldStatus.CONFLICT, p3.worlds.single().status)
        // Default for a conflict is to leave it alone.
        assertEquals(WorldChoice.SKIP, p3.defaults()["World1"])
        tablet.engine.restore(p3, emptyMap(), false, false, global)
        assertEquals("v3-tablet", tablet.region(tInst, "World1"))
        // Keep both: the phone's copy arrives under another name, the tablet's stays.
        val r3 = tablet.engine.restore(p3, mapOf("World1" to WorldChoice.KEEP_BOTH), false, false, global)
        assertEquals(listOf("World1 (Phone)"), r3.keptBoth)
        assertEquals("v3-phone", tablet.region(tInst, "World1 (Phone)"))
        assertEquals("v3-tablet", tablet.region(tInst, "World1"))
    }

    @Test
    fun deviceNewerIsNotReplacedByDefault() = runTest {
        val folder = shared()
        val a = Device("A", folder)
        val inst = a.repo.create("Pack", "1.20.1")
        a.writeWorld(inst, "W", "old")
        a.engine.backup(inst, global, false, 5)
        a.writeWorld(inst, "W", "newer-here")
        a.repo.reload()
        val p = a.engine.plan(a.engine.remote().single().latest, global)
        assertEquals(WorldStatus.DEVICE_NEWER, p.worlds.single().status)
        a.engine.restore(p, emptyMap(), false, false, global)
        assertEquals("newer-here", a.region(inst, "W"))
    }

    @Test
    fun pruneKeepsOnlyThisDevicesNewest() = runTest {
        val folder = shared()
        val a = Device("A", folder)
        val b = Device("B", folder)
        val inst = a.repo.create("P", "1.20.1")
        for (k in 1..4) {
            a.writeWorld(inst, "W", "v$k")
            a.engine.backup(inst, global, false, keep = 2)
        }
        assertEquals(2, a.engine.snapshots(inst.id).size)
        // B's snapshots are never pruned by A.
        b.repo.reload()
        val restored = b.engine.restore(b.engine.plan(b.engine.remote().single().latest, global), emptyMap(), false, false, global).instance
        b.writeWorld(restored, "W", "b1")
        b.engine.backup(restored, global, false, keep = 2)
        a.writeWorld(inst, "W", "v5")
        a.engine.backup(inst, global, false, keep = 1)
        val snaps = a.engine.snapshots(inst.id)
        assertEquals(1, snaps.count { it.deviceId == "aid" })
        assertEquals(1, snaps.count { it.deviceId == "bid" })
        // Every listed snapshot has its zip.
        snaps.forEach { assertTrue(File(folder, "instances/${inst.id}/${it.file}").isFile) }
    }

    @Test
    fun modsAreOnlyAddedAndSettingsKeepDeviceValues() = runTest {
        val folder = shared()
        val a = Device("A", folder)
        val b = Device("B", folder)
        val inst = a.repo.update(a.repo.create("Modded", "1.20.1").id) { it.copy(settings = it.settings.copy(ramMb = 6000, renderer = "x")) }!!
        File(a.game(inst), "mods").mkdirs()
        File(a.game(inst), "mods/sodium.jar").writeText("s")
        File(a.game(inst), "mods/iris.jar").writeText("i")
        a.engine.backup(inst, global, includeMods = true, keep = 5)

        b.repo.reload()
        val p = b.engine.plan(b.engine.remote().single().latest, global)
        val bi = b.engine.restore(p, emptyMap(), settings = true, mods = true, global = global).instance
        assertNull(bi.settings.ramMb) // a new device starts with its own memory setting
        assertEquals(2, File(b.game(bi), "mods").list()!!.size)
        // A jar B turned off stays off; a jar only B has stays.
        File(b.game(bi), "mods/iris.jar").renameTo(File(b.game(bi), "mods/iris.jar.disabled"))
        File(b.game(bi), "mods/extra.jar").writeText("e")
        b.repo.reload()
        val p2 = b.engine.plan(b.engine.remote().single().latest, global)
        val r2 = b.engine.restore(p2, emptyMap(), settings = true, mods = true, global = global)
        assertEquals(0, r2.mods)
        assertTrue(File(b.game(bi), "mods/extra.jar").isFile)
        assertFalse(File(b.game(bi), "mods/iris.jar").exists())
        // Settings from A, but B's renderer and memory stay B's.
        b.repo.update(bi.id) { it.copy(settings = it.settings.copy(ramMb = 3000, renderer = "mine")) }
        b.repo.reload()
        b.engine.restore(b.engine.plan(b.engine.remote().single().latest, global), emptyMap(), settings = true, mods = false, global = global)
        val after = b.repo.get(bi.id)!!
        assertEquals(3000, after.settings.ramMb)
        assertEquals("mine", after.settings.renderer)
    }

    /** Two backups within one second must be two snapshots (the second once replaced the first). */
    @Test
    fun backupsInTheSameSecondDoNotOverwriteEachOther() = runTest {
        val folder = shared()
        val a = Device("A", folder)
        val inst = a.repo.create("P", "1.20.1")
        for (k in 1..5) { a.writeWorld(inst, "W", "v$k"); a.engine.backup(inst, global, false, keep = 10) }
        val snaps = a.engine.snapshots(inst.id)
        assertEquals(5, snaps.size)
        assertEquals(5, snaps.map { it.worlds.getValue("W").hash }.toSet().size)
        assertEquals(5, File(folder, "instances/${inst.id}").listFiles().orEmpty().count { it.name.endsWith(".zip") })
        for (k in 1..3) assertTrue(a.engine.backupLauncherSettings("""{"n":$k}""", keep = 10))
        assertEquals(3, File(folder, "launcher").listFiles().orEmpty().size)
        assertEquals("""{"n":3}""", a.engine.latestLauncherSettings()!!.third)
    }

    @Test
    fun launcherSettingsRoundTrip() {
        val folder = shared()
        val a = Device("A", folder)
        val b = Device("B", folder)
        assertTrue(a.engine.backupLauncherSettings("""{"theme":"LIGHT"}""", keep = 2))
        assertFalse(a.engine.backupLauncherSettings("""{"theme":"LIGHT"}""", keep = 2)) // unchanged
        val latest = b.engine.latestLauncherSettings()
        assertNotNull(latest)
        assertEquals("A", latest!!.second)
        assertEquals("""{"theme":"LIGHT"}""", latest.third)
    }
}
