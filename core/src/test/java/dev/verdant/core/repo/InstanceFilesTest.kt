package dev.verdant.core.repo

import dev.verdant.core.nbt.NbtWriter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.GZIPOutputStream

class InstanceFilesTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun file(path: String, text: String = "x") = File(tmp.root, path).apply { parentFile!!.mkdirs(); writeText(text) }

    @Test fun listsContentAndIgnoresOtherFiles() {
        file("mods/sodium.jar"); file("mods/old.jar.disabled"); file("mods/readme.txt"); file("mods/config/x.toml")
        file("resourcepacks/Faithful.zip"); File(tmp.root, "resourcepacks/Folder Pack").mkdirs()
        val mods = InstanceFiles.content(tmp.root, ContentKind.MODS)
        assertEquals(listOf("old.jar", "sodium.jar"), mods.map { it.displayName })
        assertEquals(listOf(false, true), mods.map { it.enabled })
        assertEquals(2, InstanceFiles.content(tmp.root, ContentKind.RESOURCE_PACKS).size)
    }

    @Test fun togglingRenames() {
        file("mods/a.jar")
        val item = InstanceFiles.content(tmp.root, ContentKind.MODS).single()
        val off = InstanceFiles.setEnabled(item, false)
        assertEquals("a.jar.disabled", off.name)
        val back = InstanceFiles.setEnabled(InstanceFiles.content(tmp.root, ContentKind.MODS).single(), true)
        assertEquals("a.jar", back.name)
    }

    @Test fun importSanitisesAndAvoidsOverwrite() {
        file("mods/mod.jar", "old")
        val f = InstanceFiles.import(tmp.root, ContentKind.MODS, "../../evil/mod.jar", "new".byteInputStream())
        assertEquals(File(tmp.root, "mods"), f.parentFile)
        assertEquals("mod (2).jar", f.name)
        assertEquals("old", File(tmp.root, "mods/mod.jar").readText())
        try { InstanceFiles.import(tmp.root, ContentKind.SHADER_PACKS, "x.exe", "".byteInputStream()); fail() } catch (_: IllegalArgumentException) { }
    }

    @Test fun readsWorldsAndServers() {
        File(tmp.root, "saves/w1").mkdirs()
        File(tmp.root, "saves/w1/level.dat").writeBytes(NbtWriter.write(mapOf("Data" to mapOf("LevelName" to "Castle", "LastPlayed" to 5L, "GameType" to 0, "hardcore" to 1.toByte())), true))
        File(tmp.root, "saves/broken").mkdirs(); File(tmp.root, "saves/broken/level.dat").writeText("not nbt")
        File(tmp.root, "saves/no-level").mkdirs()
        val worlds = InstanceFiles.worlds(tmp.root)
        assertEquals(2, worlds.size)
        val castle = worlds.first { it.name == "Castle" }
        assertTrue(castle.hardcore); assertEquals(0, castle.gameMode); assertEquals(5L, castle.lastPlayed)
        assertEquals("broken", worlds.first { it.folder.name == "broken" }.name)

        File(tmp.root, "servers.dat").writeBytes(NbtWriter.write(mapOf("servers" to listOf(mapOf("name" to "", "ip" to "a.example"))), false))
        assertEquals(listOf(ServerEntry("a.example", "a.example")), InstanceFiles.servers(tmp.root))
    }

    @Test fun logsAndTail() {
        file("logs/latest.log", "a\n".repeat(10) + "END")
        File(tmp.root, "logs/2024-01-01-1.log.gz").outputStream().use { o -> GZIPOutputStream(o).use { it.write("zipped".toByteArray()) } }
        file("crash-reports/crash-1.txt", "boom")
        val logs = InstanceFiles.logs(tmp.root)
        assertEquals(3, logs.size)
        assertTrue(logs.single { it.crash }.file.name.startsWith("crash"))
        assertEquals("a\nEND", InstanceFiles.readLog(File(tmp.root, "logs/latest.log"), maxBytes = 5))
        assertEquals("zipped", InstanceFiles.readLog(File(tmp.root, "logs/2024-01-01-1.log.gz")))
        assertFalse(InstanceFiles.readLog(File(tmp.root, "crash-reports/crash-1.txt")).isEmpty())
    }
}
