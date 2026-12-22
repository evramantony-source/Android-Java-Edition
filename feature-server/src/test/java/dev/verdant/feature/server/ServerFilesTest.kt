package dev.verdant.feature.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.net.ServerSocket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlin.concurrent.thread

class ServerFilesTest {
    private fun dir() = Files.createTempDirectory("server").toFile()

    @Test
    fun propertiesKeepPlayerLinesAndSetManagedOnes() {
        val d = dir()
        File(d, "server.properties").writeText("#Minecraft server properties\nspawn-protection=0\ngamemode=creative\nonline-mode=true\n")
        ServerFiles.writeProperties(d, ServerSettings(gameMode = "survival", onlineMode = false, port = 25570, motd = "Café"), "pw", "My pack")
        val p = ServerFiles.readProperties(d)
        assertEquals("0", p["spawn-protection"])
        assertEquals("survival", p["gamemode"])
        assertEquals("false", p["online-mode"])
        assertEquals("25570", p["server-port"])
        assertEquals("25580", p["rcon.port"])
        assertEquals("true", p["enable-rcon"])
        assertEquals("pw", p["rcon.password"])
        assertEquals("Caf\\u00e9", p["motd"]) // escaped for Java properties
        assertTrue(File(d, "server.properties").readText().startsWith("#Minecraft server properties"))
        assertEquals(1, File(d, "server.properties").readLines().count { it.startsWith("gamemode=") })
    }

    @Test
    fun argFilesSplitLikeJava() {
        val args = ServerFiles.argFile("# comment\n-Xmx2G\n-DlibraryDirectory=libraries\n-p \"a b.jar:c.jar\" --add-modules ALL-MODULE-PATH\n\nnet.minecraftforge.bootstrap.ForgeBootstrap --launchTarget forge_server\n")
        assertEquals(listOf("-Xmx2G", "-DlibraryDirectory=libraries", "-p", "a b.jar:c.jar", "--add-modules", "ALL-MODULE-PATH",
            "net.minecraftforge.bootstrap.ForgeBootstrap", "--launchTarget", "forge_server"), args)
    }

    @Test
    fun consoleLinesTrackPlayersAndReadiness() {
        var players = emptyList<String>()
        players = ServerFiles.playersAfter("[12:00:01] [Server thread/INFO]: Steve joined the game", players)
        players = ServerFiles.playersAfter("[12:00:02] [Server thread/INFO]: Alex joined the game", players)
        players = ServerFiles.playersAfter("[12:00:03] [Server thread/INFO]: Steve left the game", players)
        assertEquals(listOf("Alex"), players)
        assertTrue(ServerFiles.isReady("[12:00:00] [Server thread/INFO]: Done (4.512s)! For help, type \"help\""))
        assertFalse(ServerFiles.isReady("[12:00:00] [Server thread/INFO]: Preparing spawn area: 40%"))
        assertEquals(listOf("Alex", "Steve"), ServerFiles.parseList("There are 2 of a max of 5 players online: Alex, Steve"))
        assertEquals(emptyList<String>(), ServerFiles.parseList("There are 0 of a max of 5 players online: "))
        assertNull(ServerFiles.parseList("Unknown command"))
        assertEquals("[MOTD]My (pack)[/MOTD][AD]25565[/AD]", ServerFiles.lanAnnouncement("My [pack]", 25565))
    }

    @Test
    fun clientOnlyModsStayOffTheServerAndOwnJarsAreKept() {
        val inst = dir(); val server = dir()
        fun jar(name: String, json: String) = File(inst, name).also { f ->
            java.util.zip.ZipOutputStream(f.outputStream()).use { z -> z.putNextEntry(java.util.zip.ZipEntry("fabric.mod.json")); z.write(json.toByteArray()); z.closeEntry() }
        }
        jar("lithium.jar", """{"schemaVersion":1,"id":"lithium","version":"1","environment":"*"}""")
        jar("sodium.jar", """{"schemaVersion":1,"id":"sodium","version":"1","environment":"client"}""")
        File(server, "mods").mkdirs(); File(server, "mods/players-own.jar").writeText("x")
        val mods = ServerFiles.syncMods(inst, server)
        assertEquals(setOf("lithium.jar"), mods.filter { it.onServer }.map { it.file }.toSet())
        assertTrue(File(server, "mods/lithium.jar").isFile)
        assertFalse(File(server, "mods/sodium.jar").isFile)
        // A mod removed from the instance leaves the server too; the player's own jar stays.
        File(inst, "lithium.jar").delete()
        ServerFiles.syncMods(inst, server)
        assertFalse(File(server, "mods/lithium.jar").isFile)
        assertTrue(File(server, "mods/players-own.jar").isFile)
    }

    @Test
    fun worldBackupsAreZippedAndPruned() {
        val d = dir()
        assertNull(ServerFiles.backupWorld(d, "world", 2))
        File(d, "world/region").mkdirs(); File(d, "world/level.dat").writeText("l"); File(d, "world/region/r.0.0.mca").writeText("r"); File(d, "world/session.lock").writeText("")
        for (i in 0 until 4) ServerFiles.backupWorld(d, "world", 2, now = 1_700_000_000_000L + i * 1000L)
        val zips = File(d, "backups").listFiles().orEmpty().filter { it.name.endsWith(".zip") }
        assertEquals(2, zips.size)
        ZipFile(zips.first()).use { z -> assertTrue(z.getEntry("world/level.dat") != null); assertNull(z.getEntry("world/session.lock")) }
    }

    @Test
    fun backupsInTheSameSecondAreBothKept() {
        val d = dir()
        File(d, "world").mkdirs()
        File(d, "world/level.dat").writeText("old"); val a = ServerFiles.backupWorld(d, "world", 5, now = 1_700_000_000_000L)!!
        File(d, "world/level.dat").writeText("new"); val b = ServerFiles.backupWorld(d, "world", 5, now = 1_700_000_000_000L)!!
        fun level(f: File) = ZipFile(f).use { z -> z.getInputStream(z.getEntry("world/level.dat")).readBytes().decodeToString() }
        assertEquals("old", level(a)); assertEquals("new", level(b))
    }

    @Test
    fun tailWaitsForWholeLines() {
        val f = File(dir(), "log")
        val t = LineTail(f)
        assertEquals(emptyList<String>(), t.next())
        f.writeText("one\n[12:00:00] [Server thread/INFO]: Done (4.5")
        assertEquals(listOf("one"), t.next())
        f.appendText("12s)! For help, type \"help\"\n")
        assertTrue(t.next().single().let(ServerFiles::isReady))
        assertEquals(emptyList<String>(), t.next())
        assertTrue(ServerFiles.isNoise("[14:31:57] [RCON Listener #1/INFO]: Thread RCON Client /127.0.0.1 started"))
    }

    @Test
    fun rconLoginAndCommand() {
        val ss = ServerSocket(0)
        val t = thread {
            ss.accept().use { c ->
                val input = DataInputStream(c.getInputStream()); val out = c.getOutputStream()
                fun read(): Triple<Int, Int, String> {
                    val len = Integer.reverseBytes(input.readInt()); val data = ByteArray(len); input.readFully(data)
                    val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
                    return Triple(b.int, b.int, String(data, 8, len - 10))
                }
                fun send(id: Int, type: Int, body: String) {
                    val bytes = body.toByteArray()
                    val buf = ByteBuffer.allocate(14 + bytes.size).order(ByteOrder.LITTLE_ENDIAN)
                    buf.putInt(10 + bytes.size).putInt(id).putInt(type).put(bytes).put(0).put(0)
                    out.write(buf.array()); out.flush()
                }
                val (lid, ltype, pw) = read()
                assertEquals(3, ltype)
                send(if (pw == "secret") lid else -1, 2, "")
                val (cid, _, cmd) = read()
                send(cid, 0, if (cmd == "list") "There are 0 of a max of 5 players online: " else "?")
            }
        }
        Rcon("127.0.0.1", ss.localPort, "secret").use { r -> r.connect(); assertEquals(emptyList<String>(), ServerFiles.parseList(r.command("list"))) }
        t.join(); ss.close()

        val bad = ServerSocket(0)
        val t2 = thread { bad.accept().use { c ->
            val input = DataInputStream(c.getInputStream()); val len = Integer.reverseBytes(input.readInt()); input.readFully(ByteArray(len))
            val buf = ByteBuffer.allocate(14).order(ByteOrder.LITTLE_ENDIAN).putInt(10).putInt(-1).putInt(2).put(0).put(0)
            c.getOutputStream().write(buf.array())
        } }
        var refused = false
        try { Rcon("127.0.0.1", bad.localPort, "wrong").use { it.connect() } } catch (_: IOException) { refused = true }
        assertTrue(refused)
        t2.join(); bad.close()
    }
}
