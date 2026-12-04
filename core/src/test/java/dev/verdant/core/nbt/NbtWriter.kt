package dev.verdant.core.nbt

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.util.zip.GZIPOutputStream

/** Test helper: writes NBT the way Minecraft does. */
object NbtWriter {
    fun write(root: Map<String, Any?>, gzip: Boolean): ByteArray {
        val bytes = ByteArrayOutputStream()
        val sink = if (gzip) GZIPOutputStream(bytes) else bytes
        DataOutputStream(sink).use { d -> d.writeByte(10); d.writeUTF(""); payload(d, root) }
        return bytes.toByteArray()
    }

    private fun type(v: Any?): Int = when (v) {
        is Byte -> 1; is Short -> 2; is Int -> 3; is Long -> 4; is Float -> 5; is Double -> 6
        is ByteArray -> 7; is String -> 8; is List<*> -> 9; is Map<*, *> -> 10; is IntArray -> 11; is LongArray -> 12
        else -> error("unsupported $v")
    }

    @Suppress("UNCHECKED_CAST")
    private fun payload(d: DataOutputStream, v: Any?) {
        when (v) {
            is Byte -> d.writeByte(v.toInt()); is Short -> d.writeShort(v.toInt()); is Int -> d.writeInt(v); is Long -> d.writeLong(v)
            is Float -> d.writeFloat(v); is Double -> d.writeDouble(v); is String -> d.writeUTF(v)
            is ByteArray -> { d.writeInt(v.size); d.write(v) }
            is IntArray -> { d.writeInt(v.size); v.forEach(d::writeInt) }
            is LongArray -> { d.writeInt(v.size); v.forEach(d::writeLong) }
            is List<*> -> { d.writeByte(if (v.isEmpty()) 0 else type(v[0])); d.writeInt(v.size); v.forEach { payload(d, it) } }
            is Map<*, *> -> { (v as Map<String, Any?>).forEach { (k, x) -> d.writeByte(type(x)); d.writeUTF(k); payload(d, x) }; d.writeByte(0) }
        }
    }
}
