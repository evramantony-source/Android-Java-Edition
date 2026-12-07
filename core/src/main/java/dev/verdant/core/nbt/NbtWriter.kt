package dev.verdant.core.nbt

import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.GZIPOutputStream

/**
 * Writes NBT. Kotlin values map to tags as [Nbt] reads them: Byte, Short, Int, Long, Float, Double,
 * String, ByteArray, IntArray, LongArray, List (all one type) and Map<String, Any?> (compound).
 */
object NbtWriter {
    /** Writes [root] as a gzip-compressed file (level.dat's format), through a temporary file. */
    fun writeGzip(file: File, root: Map<String, Any?>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        GZIPOutputStream(tmp.outputStream().buffered()).use { write(it, root) }
        if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
    }

    /** [root] as bytes, gzip-compressed if [gzip] (level.dat) or plain (servers.dat). */
    fun write(root: Map<String, Any?>, gzip: Boolean): ByteArray {
        val bytes = java.io.ByteArrayOutputStream()
        if (gzip) GZIPOutputStream(bytes).use { write(it, root) } else write(bytes, root)
        return bytes.toByteArray()
    }

    fun write(out: OutputStream, root: Map<String, Any?>, name: String = "") {
        val d = DataOutputStream(out)
        d.writeByte(10); d.writeUTF(name)
        payload(d, root)
        d.flush()
    }

    private fun type(v: Any?): Int = when (v) {
        is Byte -> 1; is Short -> 2; is Int -> 3; is Long -> 4; is Float -> 5; is Double -> 6
        is ByteArray -> 7; is String -> 8; is List<*> -> 9; is Map<*, *> -> 10; is IntArray -> 11; is LongArray -> 12
        is Boolean -> 1
        else -> throw IOException("No NBT tag for ${v?.let { it::class.simpleName }}")
    }

    private fun payload(d: DataOutputStream, v: Any?) {
        when (v) {
            is Boolean -> d.writeByte(if (v) 1 else 0)
            is Byte -> d.writeByte(v.toInt())
            is Short -> d.writeShort(v.toInt())
            is Int -> d.writeInt(v)
            is Long -> d.writeLong(v)
            is Float -> d.writeFloat(v)
            is Double -> d.writeDouble(v)
            is ByteArray -> { d.writeInt(v.size); d.write(v) }
            is String -> d.writeUTF(v)
            is List<*> -> {
                val t = v.firstOrNull()?.let(::type) ?: 0
                require(v.all { it != null && type(it) == t }) { "NBT lists hold one tag type" }
                d.writeByte(t); d.writeInt(v.size); v.forEach { payload(d, it) }
            }
            is Map<*, *> -> {
                v.forEach { (k, x) -> if (x != null) { d.writeByte(type(x)); d.writeUTF(k as String); payload(d, x) } }
                d.writeByte(0)
            }
            is IntArray -> { d.writeInt(v.size); v.forEach(d::writeInt) }
            is LongArray -> { d.writeInt(v.size); v.forEach(d::writeLong) }
            else -> throw IOException("No NBT tag for $v")
        }
    }
}
