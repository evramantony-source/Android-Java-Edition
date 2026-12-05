package dev.verdant.core.install

import dev.verdant.core.paths.LauncherPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AssetCleanerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun obj(p: LauncherPaths, hash: String) = File(p.assets, "objects/${hash.take(2)}/$hash").apply { parentFile!!.mkdirs(); writeText(hash) }

    private fun setup(): LauncherPaths {
        val p = LauncherPaths(tmp.newFolder("root")).also { it.ensure() }
        File(p.versions, "1.20.1").mkdirs()
        File(p.versions, "1.20.1/1.20.1.json").writeText("""{"id":"1.20.1","assetIndex":{"id":"5"}}""")
        // A loader profile inherits its index.
        File(p.versions, "fabric-1.20.1").mkdirs()
        File(p.versions, "fabric-1.20.1/fabric-1.20.1.json").writeText("""{"id":"fabric-1.20.1","inheritsFrom":"1.20.1"}""")
        File(p.versions, "1.8.9").mkdirs()
        File(p.versions, "1.8.9/1.8.9.json").writeText("""{"id":"1.8.9","assets":"1.8"}""")
        File(p.assets, "indexes").mkdirs()
        File(p.assets, "indexes/5.json").writeText("""{"objects":{"a/b.png":{"hash":"aa11","size":4},"c.ogg":{"hash":"bb22","size":4}}}""")
        File(p.assets, "indexes/1.8.json").writeText("""{"objects":{"x":{"hash":"cc33","size":4}}}""")
        File(p.assets, "indexes/old.json").writeText("""{"objects":{"y":{"hash":"dd44","size":4}}}""")
        return p
    }

    @Test fun findsIndexesThroughInheritance() {
        val p = setup()
        assertEquals(setOf("5", "1.8"), AssetCleaner.usedIndexIds(p.versions))
    }

    @Test fun deletesOnlyUnusedObjects() {
        val p = setup()
        listOf("aa11", "bb22", "cc33").forEach { obj(p, it) }
        val stale = obj(p, "dd44")
        val result = AssetCleaner.clean(p)
        assertEquals(1, result.files)
        assertEquals(4L, result.bytes)
        assertFalse(stale.exists())
        assertFalse("its empty folder goes too", stale.parentFile!!.exists())
        listOf("aa11", "bb22", "cc33").forEach { assertTrue(File(p.assets, "objects/${it.take(2)}/$it").isFile) }
    }

    @Test fun refusesWhenAnIndexIsMissing() {
        val p = setup()
        File(p.assets, "indexes/1.8.json").delete()
        val keep = obj(p, "dd44")
        assertTrue(runCatching { AssetCleaner.clean(p) }.exceptionOrNull() is AssetCleaner.CannotCleanException)
        assertTrue(keep.isFile)
    }
}
