package dev.verdant.core.nbt

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.IOException

class NbtTest {
    private val level = mapOf(
        "Data" to mapOf(
            "LevelName" to "My World",
            "LastPlayed" to 1_700_000_000_000L,
            "GameType" to 1,
            "hardcore" to 0.toByte(),
            "Version" to mapOf("Name" to "1.21.4", "Id" to 4189),
            "Player" to mapOf("Pos" to listOf(1.5, 64.0, -3.25)),
            "DataPacks" to mapOf("Enabled" to listOf("vanilla"), "Disabled" to emptyList<String>()),
            "Seeds" to longArrayOf(1L, -2L),
        ),
    )

    @Test fun readsGzippedLevelDat() {
        val root = Nbt.read(ByteArrayInputStream(NbtWriter.write(level, gzip = true)))
        val data = root.compound("Data")!!
        assertEquals("My World", data["LevelName"])
        assertEquals(1_700_000_000_000L, data.number("LastPlayed"))
        assertEquals(1, data.number("GameType"))
        assertEquals("1.21.4", data.compound("Version")!!["Name"])
        assertEquals(listOf(1.5, 64.0, -3.25), data.compound("Player")!!["Pos"])
        assertArrayEquals(longArrayOf(1L, -2L), data["Seeds"] as LongArray)
    }

    @Test fun readsUncompressedServersDat() {
        val servers = mapOf("servers" to listOf(mapOf("name" to "Hub", "ip" to "play.example.net"), mapOf("ip" to "10.0.0.2:25566")))
        val root = Nbt.read(ByteArrayInputStream(NbtWriter.write(servers, gzip = false)))
        val list = root["servers"] as List<*>
        assertEquals(2, list.size)
        assertEquals("play.example.net", (list[0] as Map<*, *>)["ip"])
    }

    @Test fun rejectsGarbage() {
        try { Nbt.read(ByteArrayInputStream(byteArrayOf(1, 2, 3, 4))); fail() } catch (_: IOException) { }
    }

    @Test fun rejectsHugeLengths() {
        // Compound with a byte array claiming 2 GB.
        val bad = byteArrayOf(10, 0, 0, 7, 0, 1, 'x'.code.toByte(), 0x7f, 0xff.toByte(), 0xff.toByte(), 0xff.toByte())
        try { Nbt.read(ByteArrayInputStream(bad)); fail() } catch (_: IOException) { }
    }
}
