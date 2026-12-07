package dev.verdant.core.home

import dev.verdant.core.nbt.Nbt
import dev.verdant.core.nbt.compound
import dev.verdant.core.nbt.number
import java.io.ByteArrayInputStream
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.InflaterInputStream


/**
 * A top-down picture of a world's explored area, one pixel per block, read from its region files
 * (`region/r.X.Z.mca`). Each column is coloured by its top block, shaded by height like an
 * in-game map. Reads the three chunk layouts: 1.18+ (`sections`/`block_states`), 1.13–1.17
 * (`Level.Sections` with a palette) and before 1.13 (`Level.Sections` with numeric block ids).
 */
object WorldMap {
    class Picture(val width: Int, val height: Int, val pixels: IntArray, val minX: Int, val minZ: Int)

    /**
     * Renders up to [radius] regions around the region holding ([centerX], [centerZ]) — at most
     * (2·radius+1)² regions of 512×512 blocks — cropped to the area that has chunks. Null when
     * nothing has been explored there.
     */
    fun render(world: File, centerX: Int, centerZ: Int, radius: Int = 1): Picture? {
        val dir = File(world, "region")
        val crx = Math.floorDiv(centerX, 512); val crz = Math.floorDiv(centerZ, 512)
        val side = (2 * radius + 1) * 512
        val px = IntArray(side * side)
        val heights = IntArray(side * side) { Int.MIN_VALUE }
        var any = false
        for (rz in crz - radius..crz + radius) for (rx in crx - radius..crx + radius) {
            val f = File(dir, "r.$rx.$rz.mca").takeIf { it.isFile && it.length() >= 8192 } ?: continue
            val ox = (rx - (crx - radius)) * 512; val oz = (rz - (crz - radius)) * 512
            runCatching { renderRegion(f) { x, z, colour, y -> val i = (oz + z) * side + ox + x; px[i] = colour; heights[i] = y; any = true } }
        }
        if (!any) return null
        shade(px, heights, side)
        // Crop to the explored area.
        var x0 = side; var z0 = side; var x1 = -1; var z1 = -1
        for (z in 0 until side) for (x in 0 until side) if (px[z * side + x] != 0) { if (x < x0) x0 = x; if (x > x1) x1 = x; if (z < z0) z0 = z; if (z > z1) z1 = z }
        val w = x1 - x0 + 1; val h = z1 - z0 + 1
        val out = IntArray(w * h)
        for (z in 0 until h) System.arraycopy(px, (z0 + z) * side + x0, out, z * w, w)
        return Picture(w, h, out, (crx - radius) * 512 + x0, (crz - radius) * 512 + z0)
    }

    /** Calls [put] for every column of every chunk in a region: block x/z within the region, colour, top y. */
    fun renderRegion(file: File, put: (Int, Int, Int, Int) -> Unit) = RandomAccessFile(file, "r").use { raf ->
        val header = ByteArray(4096).also { raf.readFully(it) }
        for (i in 0 until 1024) {
            val off = ((header[i * 4].toInt() and 255) shl 16) or ((header[i * 4 + 1].toInt() and 255) shl 8) or (header[i * 4 + 2].toInt() and 255)
            if (off < 2) continue
            val chunk = runCatching { readChunk(raf, off.toLong() * 4096) }.getOrNull() ?: continue
            val cx = (i % 32) * 16; val cz = (i / 32) * 16
            columns(chunk)?.let { (colours, ys) -> for (j in 0 until 256) if (colours[j] != 0) put(cx + (j and 15), cz + (j shr 4), colours[j], ys[j]) }
        }
    }

    private fun readChunk(raf: RandomAccessFile, pos: Long): Map<String, Any?>? {
        raf.seek(pos)
        val len = raf.readInt()
        if (len <= 1 || len > 1 shl 20) return null
        val type = raf.readUnsignedByte()
        val data = ByteArray(len - 1).also { raf.readFully(it) }
        val input = when (type) {
            1 -> ByteArrayInputStream(data) // gzip: Nbt.read detects it
            2 -> InflaterInputStream(ByteArrayInputStream(data))
            3 -> ByteArrayInputStream(data)
            else -> return null // 4 (LZ4) and external chunk files are skipped
        }
        return Nbt.read(input)
    }

    /** The top block's colour and y for each of the chunk's 256 columns (index z·16+x); null if unreadable. */
    @Suppress("UNCHECKED_CAST")
    fun columns(chunk: Map<String, Any?>): Pair<IntArray, IntArray>? {
        val dataVersion = chunk.number("DataVersion")?.toInt() ?: 0
        val level = chunk.compound("Level")
        val colours = IntArray(256); val ys = IntArray(256)
        if (level == null) { // 1.18+
            val status = chunk["Status"] as? String
            if (status != null && !status.endsWith("full")) return null
            val minY = (chunk.number("yPos")?.toInt() ?: -4) * 16
            val hm = chunk.compound("Heightmaps")?.get("WORLD_SURFACE") as? LongArray ?: return null
            val heights = unpack(hm, 9, 256, spanning = false)
            val sections = (chunk["sections"] as? List<Map<String, Any?>>).orEmpty().associateBy { (it["Y"] as Number).toInt() }
            for (j in 0 until 256) {
                if (heights[j] == 0) continue
                val y = heights[j] - 1 + minY
                val s = sections[Math.floorDiv(y, 16)]?.compound("block_states") ?: continue
                val name = paletteBlock(s["palette"] as? List<Map<String, Any?>>, s["data"] as? LongArray, (y and 15) * 256 + j, spanning = false) ?: continue
                colours[j] = colourOf(name); ys[j] = y
            }
            return colours to ys
        }
        val sectionsList = (level["Sections"] as? List<Map<String, Any?>>).orEmpty()
        val sections = sectionsList.associateBy { (it["Y"] as Number).toInt() }
        val hm = level.compound("Heightmaps")?.get("WORLD_SURFACE") as? LongArray
        if (hm != null || sectionsList.any { it.containsKey("Palette") }) { // 1.13–1.17
            val status = level["Status"] as? String
            if (status != null && !status.endsWith("full") && status != "postprocessed") return null
            val spanning = dataVersion < 2527 // 20w17a (1.16) stopped values spanning two longs
            val heights = hm?.let { unpack(it, 9, 256, spanning) } ?: return null
            for (j in 0 until 256) {
                if (heights[j] == 0) continue
                val y = heights[j] - 1
                val s = sections[y shr 4] ?: continue
                val name = paletteBlock(s["Palette"] as? List<Map<String, Any?>>, s["BlockStates"] as? LongArray, (y and 15) * 256 + j, spanning) ?: continue
                colours[j] = colourOf(name); ys[j] = y
            }
            return colours to ys
        }
        val heights = level["HeightMap"] as? IntArray ?: return null // before 1.13: numeric ids
        for (j in 0 until 256) {
            var y = heights[j] - 1
            // The height map skips some see-through blocks; walk down to the first block that isn't air.
            while (y >= 0) {
                val s = sections[y shr 4] ?: break
                val blocks = s["Blocks"] as? ByteArray ?: break
                val idx = (y and 15) * 256 + j
                var id = blocks[idx].toInt() and 255
                (s["Add"] as? ByteArray)?.let { add -> id = id or (((add[idx shr 1].toInt() shr ((idx and 1) * 4)) and 15) shl 8) }
                if (id != 0) { colours[j] = colourOf(LEGACY[id] ?: "unknown"); ys[j] = y; break }
                y--
            }
        }
        return colours to ys
    }

    private fun paletteBlock(palette: List<Map<String, Any?>>?, data: LongArray?, index: Int, spanning: Boolean): String? {
        if (palette.isNullOrEmpty()) return null
        if (palette.size == 1 || data == null) return palette[0]["Name"] as? String
        val bits = maxOf(4, 32 - Integer.numberOfLeadingZeros(palette.size - 1))
        val i = entry(data, bits, index, spanning)
        return palette.getOrNull(i)?.get("Name") as? String
    }

    /** Reads [count] values of [bits] bits from Minecraft's packed long arrays. */
    fun unpack(data: LongArray, bits: Int, count: Int, spanning: Boolean): IntArray = IntArray(count) { entry(data, bits, it, spanning) }

    private fun entry(data: LongArray, bits: Int, index: Int, spanning: Boolean): Int {
        val mask = (1L shl bits) - 1
        if (!spanning) {
            val per = 64 / bits
            val l = data.getOrNull(index / per) ?: return 0
            return ((l ushr ((index % per) * bits)) and mask).toInt()
        }
        val bit = index.toLong() * bits
        val li = (bit / 64).toInt(); val off = (bit % 64).toInt()
        if (li >= data.size) return 0
        var v = data[li] ushr off
        if (off + bits > 64 && li + 1 < data.size) v = v or (data[li + 1] shl (64 - off))
        return (v and mask).toInt()
    }

    /** Slightly darker where the ground falls to the north, lighter where it rises, as on in-game maps. */
    private fun shade(px: IntArray, heights: IntArray, side: Int) {
        for (z in side - 1 downTo 1) for (x in 0 until side) {
            val i = z * side + x
            if (px[i] == 0 || heights[i - side] == Int.MIN_VALUE) continue
            val d = heights[i] - heights[i - side]
            val f = when { d > 0 -> 1.12f; d < 0 -> 0.86f; else -> 1f }
            if (f != 1f) px[i] = scale(px[i], f)
        }
    }

    private fun scale(c: Int, f: Float): Int {
        fun ch(s: Int) = (((c shr s) and 255) * f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** A map colour from the block's name (works for every version's names, modded blocks included). */
    fun colourOf(name: String): Int {
        val n = name.substringAfter(':')
        val rgb = when {
            "water" in n || n == "kelp" || "seagrass" in n -> 0x3F76E4
            "lava" in n || "magma" in n -> 0xD8641C
            "snow" in n || n == "powder_snow" -> 0xF6F6F6
            "ice" in n -> 0xA0C8FF
            "leaves" in n || "vine" in n || n == "azalea" -> 0x3E7F2A
            n == "grass_block" || n == "grass" || n == "short_grass" || n == "tall_grass" || "fern" in n || n == "moss_block" -> 0x7FB238
            "red_sand" in n || "terracotta" in n || n == "hardened_clay" || n == "stained_hardened_clay" -> 0xB5643A
            "sand" in n -> 0xDBD3A0
            "mycelium" in n -> 0x7A6E80
            "podzol" in n || "dirt" in n || "mud" in n || n == "farmland" || "path" in n -> 0x8B6A47
            "gravel" in n -> 0x857F7E
            "log" in n || "wood" in n || "planks" in n || "stem" in n -> 0x8F6B3F
            "clay" in n -> 0xA4A8B8
            "netherrack" in n || "nylium" in n || "nether" in n -> 0x701717
            "end_stone" in n -> 0xE6E2A8
            "obsidian" in n || "blackstone" in n || "basalt" in n -> 0x2B2433
            "flower" in n || "poppy" in n || "dandelion" in n || "tulip" in n || "orchid" in n || "bush" in n || "cactus" in n || "sugar_cane" in n || "reeds" in n || "lily" in n -> 0x5DA02C
            "stone" in n || "andesite" in n || "diorite" in n || "granite" in n || "deepslate" in n || "tuff" in n || "cobble" in n || "ore" in n || "bedrock" in n || "calcite" in n -> 0x8A8A8A
            "air" in n -> return 0
            else -> 0x9C8F7E
        }
        return (0xFF shl 24) or rgb
    }

    /** Names for the numeric ids of worlds before 1.13, only as far as their map colour needs. */
    private val LEGACY = mapOf(
        1 to "stone", 2 to "grass_block", 3 to "dirt", 4 to "cobblestone", 5 to "planks", 7 to "bedrock", 8 to "water", 9 to "water",
        10 to "lava", 11 to "lava", 12 to "sand", 13 to "gravel", 14 to "gold_ore", 15 to "iron_ore", 16 to "coal_ore", 17 to "log",
        18 to "leaves", 24 to "sandstone", 31 to "tall_grass", 32 to "dead_bush", 37 to "dandelion", 38 to "poppy", 48 to "mossy_cobblestone",
        49 to "obsidian", 78 to "snow", 79 to "ice", 80 to "snow_block", 81 to "cactus", 82 to "clay", 83 to "reeds", 86 to "pumpkin",
        87 to "netherrack", 88 to "soul_sand", 99 to "mushroom_stem", 100 to "mushroom_stem", 106 to "vine", 110 to "mycelium", 111 to "lily_pad",
        121 to "end_stone", 159 to "stained_hardened_clay", 161 to "leaves", 162 to "log", 172 to "hardened_clay", 174 to "packed_ice",
        175 to "flower", 179 to "red_sandstone", 208 to "grass_path",
    )
}
