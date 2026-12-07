package dev.verdant.core.home

import dev.verdant.core.nbt.Nbt
import dev.verdant.core.nbt.NbtWriter
import dev.verdant.core.nbt.compound
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.ServerSocket
import java.util.zip.DeflaterOutputStream
import kotlin.concurrent.thread

class HomeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun nbtWriterRoundTrip() {
        val root = mapOf("Data" to linkedMapOf("a" to 1.toByte(), "b" to 2.toShort(), "c" to 3, "d" to 4L, "e" to 1.5f, "f" to 2.5, "g" to "hi",
            "h" to byteArrayOf(1, 2), "i" to intArrayOf(3, 4), "j" to longArrayOf(5L), "k" to listOf(1, 2, 3), "l" to listOf(mapOf("x" to "y"))))
        val f = File(tmp.root, "t.dat"); NbtWriter.writeGzip(f, root)
        val back = Nbt.read(f).compound("Data")!!
        assertEquals(3, back["c"]); assertEquals(4L, back["d"]); assertEquals("hi", back["g"])
        assertArrayEquals(intArrayOf(3, 4), back["i"] as IntArray); assertEquals(listOf(1, 2, 3), back["k"])
        assertEquals("y", (back["l"] as List<*>).filterIsInstance<Map<*, *>>().single()["x"])
    }

    @Test fun seedWorldIsReadableWithItsSeed() {
        val game = tmp.newFolder("game")
        assertEquals(12345L, Worlds.parseSeed(" 12345 "))
        assertEquals("Glacier".hashCode().toLong(), Worlds.parseSeed("Glacier"))
        val w = Worlds.createSeedWorld(game, "My seed", 12345L, gameMode = 1)
        val d = Worlds.details(w)
        assertEquals(12345L, d.seed); assertEquals("My seed", d.info.name); assertEquals(1, d.info.gameMode)
        val data = Nbt.read(File(w, "level.dat")).compound("Data")!!
        assertEquals(0.toByte(), data["initialized"]); assertEquals("default", data["generatorName"]); assertNull(data["DataVersion"])
        assertTrue(Worlds.createSeedWorld(game, "My seed", 1L, 0).name.endsWith("(2)"))
        // 1.16+ keeps the seed in WorldGenSettings
        assertEquals(99L, Worlds.seed(mapOf("WorldGenSettings" to mapOf("seed" to 99L))))
    }

    @Test fun playTimeFromEveryStatsLayout() {
        val w = tmp.newFolder("w"); val s = File(w, "stats").apply { mkdirs() }
        File(s, "a.json").writeText("""{"stats":{"minecraft:custom":{"minecraft:play_time":2400}},"DataVersion":3465}""")
        File(s, "b.json").writeText("""{"stats":{"minecraft:custom":{"minecraft:play_one_minute":1200}}}""")
        File(s, "c.json").writeText("""{"stat.playOneMinute":400,"stat.leaveGame":1}""")
        assertEquals(4000L, Worlds.playTicks(w))
        assertNull(Worlds.playTicks(tmp.newFolder("empty")))
    }

    @Test fun backupRestoreAndCopyNeverOverwrite() {
        val game = tmp.newFolder("g1"); val other = tmp.newFolder("g2")
        val w = Worlds.createSeedWorld(game, "World", 5L, 0)
        File(w, "region").mkdirs(); File(w, "region/r.0.0.mca").writeBytes(ByteArray(10)); File(w, "session.lock").writeText("x")
        val zip = Worlds.backup(w, File(tmp.root, "backups"))
        assertEquals(1, Worlds.backups(File(tmp.root, "backups")).size)
        val restored = Worlds.restore(zip, game)
        assertTrue(restored.name != w.name && File(restored, "region/r.0.0.mca").isFile && !File(restored, "session.lock").exists())
        val copy = Worlds.copy(w, other)
        assertEquals(5L, Worlds.details(copy).seed); assertTrue(!File(copy, "session.lock").exists())
    }

    /** One region file with one chunk in [chunk]'s layout. */
    private fun region(world: File, chunk: Map<String, Any?>) {
        val nbt = ByteArrayOutputStream().also { b -> DeflaterOutputStream(b).use { NbtWriter.write(it, chunk) } }.toByteArray()
        val f = File(world, "region/r.0.0.mca").apply { parentFile.mkdirs() }
        DataOutputStream(f.outputStream()).use { d ->
            d.writeInt((2 shl 8) or 1) // chunk 0,0 at sector 2, 1 sector
            d.write(ByteArray(4096 - 4)); d.write(ByteArray(4096))
            d.writeInt(nbt.size + 1); d.writeByte(2); d.write(nbt); d.write(ByteArray(4096 - (nbt.size + 5) % 4096))
        }
    }

    /** Packs values like 1.16+ chunks (no value spans two longs). */
    private fun pack(values: IntArray, bits: Int): LongArray {
        val per = 64 / bits
        return LongArray((values.size + per - 1) / per) { li -> (0 until per).fold(0L) { acc, k -> val i = li * per + k; if (i < values.size) acc or (values[i].toLong() shl (k * bits)) else acc } }
    }

    @Test fun mapOfModernChunk() {
        val w = tmp.newFolder("modern")
        // Surface at y=63 (heightmap stores y+1-minY = 63+1+64 = 128): grass on the left half, water on the right.
        val heights = IntArray(256) { 128 }
        val blocks = IntArray(4096) { i -> if ((i shr 8) == 15) (if ((i and 15) < 8) 1 else 2) else 0 } // section Y=3 covers 48..63
        region(w, mapOf("DataVersion" to 3465, "Status" to "minecraft:full", "yPos" to -4,
            "Heightmaps" to mapOf("WORLD_SURFACE" to pack(heights, 9)),
            "sections" to listOf(mapOf("Y" to 3.toByte(), "block_states" to mapOf(
                "palette" to listOf(mapOf("Name" to "minecraft:air"), mapOf("Name" to "minecraft:grass_block"), mapOf("Name" to "minecraft:water")),
                "data" to pack(blocks, 4)))))
        )
        val p = WorldMap.render(w, 0, 0)!!
        assertEquals(16, p.width); assertEquals(16, p.height); assertEquals(0, p.minX)
        assertEquals(WorldMap.colourOf("minecraft:grass_block"), p.pixels[0])
        assertEquals(WorldMap.colourOf("minecraft:water"), p.pixels[15])
    }

    @Test fun mapOfLegacyChunk() {
        val w = tmp.newFolder("legacy")
        val blocks = ByteArray(4096) { i -> if ((i shr 8) == 4) 12 else 0 } // sand at y=4
        region(w, mapOf("Level" to mapOf("HeightMap" to IntArray(256) { 6 }, "Sections" to listOf(mapOf("Y" to 0.toByte(), "Blocks" to blocks)))))
        val p = WorldMap.render(w, 5, 5)!!
        assertEquals(WorldMap.colourOf("sand"), p.pixels[0])
        assertNull(WorldMap.render(tmp.newFolder("nothing"), 0, 0))
    }

    @Test fun pingSpeaksTheStatusProtocol() = runTest {
        ServerSocket(0).use { server ->
            val t = thread {
                server.accept().use { s ->
                    val i = DataInputStream(s.getInputStream()); val o = DataOutputStream(s.getOutputStream())
                    fun varInt(): Int { var r = 0; for (k in 0 until 5) { val b = i.read(); r = r or ((b and 0x7F) shl (7 * k)); if (b and 0x80 == 0) break }; return r }
                    i.readFully(ByteArray(varInt())) // handshake
                    i.readFully(ByteArray(varInt())) // status request
                    val json = """{"version":{"name":"1.21.4","protocol":769},"players":{"max":20,"online":3,"sample":[{"name":"§aSteve","id":"x"}]},"description":{"text":"Hello ","extra":[{"text":"§lworld"}]},"favicon":"data:image/png;base64,iVBORw0KGgo="}""".toByteArray()
                    val body = ByteArrayOutputStream().also { b -> b.write(0); var n = json.size; while (n >= 0x80) { b.write((n and 0x7F) or 0x80); n = n ushr 7 }; b.write(n); b.write(json) }.toByteArray()
                    var n = body.size; while (n >= 0x80) { o.write((n and 0x7F) or 0x80); n = n ushr 7 }; o.write(n)
                    o.write(body); o.flush()
                    runCatching { i.readFully(ByteArray(varInt())); o.write(9); o.write(1); o.writeLong(0); o.flush() }
                }
            }
            val st = ServerPing.ping("127.0.0.1:${server.localPort}")
            t.join()
            assertEquals("Hello world", st.motd); assertEquals(3, st.online); assertEquals(20, st.max)
            assertEquals("1.21.4", st.version); assertEquals(listOf("Steve"), st.players); assertNotNull(st.icon)
        }
        assertEquals(ServerPing.Address("::1", 25570), ServerPing.parse("[::1]:25570"))
        assertEquals(ServerPing.Address("mc.example.org", 25565), ServerPing.parse("mc.example.org"))
        val old = ServerPing.parseLegacy("§1\u000061\u00001.5.2\u0000A server\u00002\u000010", 5)
        assertEquals("A server", old.motd); assertEquals(2, old.online); assertEquals(10, old.max)
        assertEquals(4, ServerPing.parseLegacy("Old§4§8", 5).online)
    }

    @Test fun storesKeepTheirLists() {
        val home = tmp.newFolder("home")
        val servers = ServerBook(home); val a = SavedServer(name = "A", address = "a.example")
        servers.save(a); servers.save(a.copy(name = "A2")); assertEquals(listOf("A2"), servers.all().map { it.name })
        servers.delete(a.id); assertTrue(servers.all().isEmpty())
        val seeds = SeedBook(home); seeds.save(SavedSeed(text = "x", value = 1)); assertEquals(1, seeds.all().size)
        val h = LaunchHistory(home); repeat(3) { h.add(LaunchRecord(it.toLong(), "i", "I", "1.20.1", "VANILLA")) }
        assertEquals(3, h.all().size)
    }

    @Test fun newsReadsMojangFeeds() = runTest {
        MockWebServer().use { srv ->
            srv.enqueue(MockResponse.Builder().body("""{"version":1,"entries":[{"title":"Minecraft 1.21","version":"1.21","type":"release","date":"2024-06-13T10:00:00Z","image":{"title":"i","url":"/v2/images/a.jpg"},"contentPath":"javaPatchNotes/x.json","extra":1},{"title":"Old","version":"1.20","date":"2023-06-07T10:00:00Z"}]}""").build())
            srv.enqueue(MockResponse.Builder().body("""{"version":2,"entries":[{"title":"Bedrock thing","category":"Minecraft for Windows","date":"2024-01-01"},{"title":"Java thing","category":"Minecraft: Java Edition","date":"2024-02-01","readMoreLink":"https://www.minecraft.net/x"}]}""").build())
            srv.start()
            val news = MinecraftNews(srv.url("/").toString().trimEnd('/'))
            val notes = news.patchNotes()
            assertEquals(listOf("1.21", "1.20"), notes.map { it.version })
            assertTrue(news.imageUrl(notes[0].image)!!.endsWith("/v2/images/a.jpg"))
            assertEquals(listOf("Java thing"), news.articles().map { it.title })
        }
    }
}
