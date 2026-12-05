package dev.verdant.core.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class FileStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var root: File
    private lateinit var store: FileStore

    @Before fun setUp() {
        root = tmp.newFolder("instance")
        File(root, "config").mkdirs()
        File(root, "config/sodium.json").writeText("{}")
        File(root, "options.txt").writeText("fov:0.5")
        store = FileStore(root)
    }

    @Test fun listsFoldersFirstAndHidesTheTrash() {
        store.trash(File(root, "options.txt"))
        File(root, "Zeta.txt").writeText("")
        File(root, "alpha.txt").writeText("")
        val names = store.list(root).map { it.name }
        assertEquals(listOf("config", "alpha.txt", "Zeta.txt"), names)
    }

    @Test fun refusesPathsOutsideTheFolder() {
        assertFalse(store.inRoot(File(root, "../outside.txt")))
        assertFalse(store.inRoot(File(root.parentFile, "instance-other")))
        assertTrue(store.inRoot(File(root, "config/../options.txt")))
        try { store.readText(File(root, "../../etc/passwd")); fail() } catch (_: IOException) {}
        try { store.list(File(root, FileStore.TRASH)); fail() } catch (_: IOException) {}
    }

    @Test fun editsTextThroughATemporaryFile() {
        val f = File(root, "options.txt")
        store.writeText(f, "fov:1.0")
        assertEquals("fov:1.0", store.readText(f))
        assertFalse(File(root, ".options.txt.tmp").exists())
    }

    @Test fun refusesToOpenBigFiles() {
        val big = File(root, "latest.log")
        big.outputStream().use { o -> o.write(ByteArray((FileStore.MAX_EDIT + 1).toInt())) }
        try { store.readText(big); fail() } catch (e: IOException) { assertTrue(e.message!!.contains("too big")) }
    }

    @Test fun trashAndRestore() {
        val f = File(root, "config/sodium.json")
        val e = store.trash(f)
        assertFalse(f.exists())
        assertEquals("config/sodium.json", e.originalPath)
        assertEquals(listOf(e.id), store.trashList().map { it.id })
        val back = store.restore(e.id)
        assertEquals(f.canonicalFile, back.canonicalFile)
        assertEquals("{}", back.readText())
        assertTrue(store.trashList().isEmpty())
    }

    @Test fun restoreDoesNotOverwrite() {
        val f = File(root, "options.txt")
        val e = store.trash(f)
        f.writeText("new")
        val back = store.restore(e.id)
        assertEquals("options (2).txt", back.name)
        assertEquals("new", f.readText())
        assertEquals("fov:0.5", back.readText())

        val dir = File(root, "config")
        val d = store.trash(dir)
        dir.mkdirs()
        assertEquals("config (2)", store.restore(d.id).name)
    }

    @Test fun trashedFoldersKeepTheirContents() {
        val e = store.trash(File(root, "config"))
        assertTrue(e.isDir)
        assertEquals(2L, e.size)
        store.emptyTrash()
        assertTrue(store.trashList().isEmpty())
        assertFalse(File(root, "config").exists())
    }

    @Test fun badTrashIdsAreRefused() {
        try { store.purge("../../config"); fail() } catch (_: IllegalArgumentException) {}
        assertTrue(File(root, "config").isDirectory)
    }

    @Test fun renameAndCreateFolderCheckNames() {
        val f = store.rename(File(root, "options.txt"), "options-old.txt")
        assertTrue(f.isFile)
        for (bad in listOf("", "..", "a/b", "a\\b")) {
            try { store.createFolder(root, bad); fail(bad) } catch (_: IOException) {}
        }
        try { store.rename(f, "config"); fail() } catch (e: IOException) { assertTrue(e.message!!.contains("already exists")) }
        assertTrue(store.createFolder(root, "shaderpacks").isDirectory)
    }

    @Test fun recognisesTextFiles() {
        assertTrue(FileStore.isText("options.txt"))
        assertTrue(FileStore.isText("sodium-mixins.PROPERTIES"))
        assertFalse(FileStore.isText("mod.jar"))
        assertFalse(FileStore.isText("level.dat"))
    }
}
