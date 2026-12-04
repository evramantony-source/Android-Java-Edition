package dev.verdant.core.nbt

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.GZIPInputStream

/**
 * Minimal NBT reader (Minecraft's binary tag format) for level.dat and servers.dat.
 * Read-only; values become Kotlin types: Byte, Short, Int, Long, Float, Double, String,
 * ByteArray, IntArray, LongArray, List<Any?> and Map<String, Any?>.
 */
object Nbt {
    /** Reads a file that may or may not be gzip-compressed. Returns the root compound. */
    fun read(file: File): Map<String, Any?> = file.inputStream().use { read(it) }

    fun read(input: InputStream): Map<String, Any?> {
        val buffered = BufferedInputStream(input).apply { mark(2) }
        val b0 = buffered.read(); val b1 = buffered.read()
        buffered.reset()
        val stream: InputStream = if (b0 == 0x1f && b1 == 0x8b) GZIPInputStream(buffered) else buffered
        val d = DataInputStream(stream)
        val type = d.readUnsignedByte()
        if (type != 10) throw IOException("Not an NBT compound (tag $type)")
        d.readUTF()
        @Suppress("UNCHECKED_CAST")
        return readPayload(d, 10, 0) as Map<String, Any?>
    }

    private fun readPayload(d: DataInputStream, type: Int, depth: Int): Any? {
        if (depth > 512) throw IOException("NBT nested too deep")
        return when (type) {
            1 -> d.readByte()
            2 -> d.readShort()
            3 -> d.readInt()
            4 -> d.readLong()
            5 -> d.readFloat()
            6 -> d.readDouble()
            7 -> ByteArray(checkedLength(d.readInt())).also { d.readFully(it) }
            8 -> d.readUTF()
            9 -> {
                val t = d.readUnsignedByte(); val n = checkedLength(d.readInt())
                List(n) { readPayload(d, t, depth + 1) }
            }
            10 -> {
                val map = LinkedHashMap<String, Any?>()
                while (true) {
                    val t = d.readUnsignedByte()
                    if (t == 0) break
                    map[d.readUTF()] = readPayload(d, t, depth + 1)
                }
                map
            }
            11 -> IntArray(checkedLength(d.readInt())) { d.readInt() }
            12 -> LongArray(checkedLength(d.readInt())) { d.readLong() }
            else -> throw IOException("Unknown NBT tag $type")
        }
    }

    private fun checkedLength(n: Int): Int = if (n < 0 || n > 16_000_000) throw IOException("Bad NBT length $n") else n
}

@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.compound(key: String): Map<String, Any?>? = this[key] as? Map<String, Any?>

fun Map<String, Any?>.number(key: String): Number? = this[key] as? Number
