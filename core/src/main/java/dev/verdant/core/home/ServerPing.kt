package dev.verdant.core.home

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Base64

/** A server's answer to the server list ping: what the game's multiplayer screen shows. */
data class ServerStatus(
    val motd: String,
    val online: Int,
    val max: Int,
    val version: String,
    val protocol: Int,
    /** The server icon (64×64 PNG), if it sends one. */
    val icon: ByteArray?,
    val pingMs: Long,
    val players: List<String> = emptyList(),
)

/**
 * The game's own server list ping: the 1.7+ status protocol (handshake, status request, ping),
 * falling back to the old 0xFE ping for servers from before 1.7. Only the system resolver is
 * used, so addresses that exist only as an SRV record need their real host and port.
 */
object ServerPing {
    data class Address(val host: String, val port: Int)

    /** "host", "host:port" or "[v6]:port". */
    fun parse(address: String): Address {
        val a = address.trim()
        if (a.startsWith("[")) {
            val host = a.substringAfter('[').substringBefore(']')
            return Address(host, a.substringAfter("]:", "").toIntOrNull() ?: 25565)
        }
        val colon = a.lastIndexOf(':')
        return if (colon > 0 && a.indexOf(':') == colon) Address(a.substring(0, colon), a.substring(colon + 1).toIntOrNull() ?: 25565) else Address(a, 25565)
    }

    suspend fun ping(address: String, timeoutMs: Int = 5000): ServerStatus = withContext(Dispatchers.IO) {
        val a = parse(address)
        runCatching { modern(a, timeoutMs) }.getOrElse { first ->
            runCatching { legacy(a, timeoutMs) }.getOrElse { throw IOException(first.message ?: "No answer", first) }
        }
    }

    private fun modern(a: Address, timeoutMs: Int): ServerStatus = Socket().use { s ->
        s.connect(InetSocketAddress(a.host, a.port), timeoutMs)
        s.soTimeout = timeoutMs
        val out = DataOutputStream(s.getOutputStream())
        val input = DataInputStream(s.getInputStream())
        val hs = ByteArrayOutputStream().also { b ->
            val d = DataOutputStream(b)
            writeVarInt(d, 0x00); writeVarInt(d, -1); writeString(d, a.host); d.writeShort(a.port); writeVarInt(d, 1)
        }.toByteArray()
        writeVarInt(out, hs.size); out.write(hs)
        writeVarInt(out, 1); writeVarInt(out, 0x00) // status request
        out.flush()
        val start = System.nanoTime()
        readVarInt(input) // length
        if (readVarInt(input) != 0x00) throw IOException("Unexpected answer")
        val len = readVarInt(input)
        if (len !in 0..(1 shl 21)) throw IOException("Answer too long")
        val json = String(ByteArray(len).also { input.readFully(it) }, Charsets.UTF_8)
        val statusMs = (System.nanoTime() - start) / 1_000_000
        // A ping round trip, as the game measures it; some servers close instead of answering.
        val pingMs = runCatching {
            val t = System.currentTimeMillis()
            writeVarInt(out, 9); writeVarInt(out, 0x01); out.writeLong(t); out.flush()
            val t0 = System.nanoTime()
            readVarInt(input); readVarInt(input); input.readLong()
            (System.nanoTime() - t0) / 1_000_000
        }.getOrDefault(statusMs)
        parseStatus(json, pingMs)
    }

    fun parseStatus(json: String, pingMs: Long): ServerStatus {
        val o = Json.parseToJsonElement(json).jsonObject
        val players = o["players"] as? JsonObject
        val version = o["version"] as? JsonObject
        val icon = (o["favicon"] as? JsonPrimitive)?.content?.substringAfter("base64,", "")?.takeIf { it.isNotEmpty() }
            ?.let { runCatching { Base64.getMimeDecoder().decode(it) }.getOrNull() }
        return ServerStatus(
            motd = stripCodes(chatText(o["description"])).trim(),
            online = players?.get("online")?.jsonPrimitive?.intOrNull ?: 0,
            max = players?.get("max")?.jsonPrimitive?.intOrNull ?: 0,
            version = stripCodes(version?.get("name")?.jsonPrimitive?.content.orEmpty()),
            protocol = version?.get("protocol")?.jsonPrimitive?.intOrNull ?: -1,
            icon = icon,
            pingMs = pingMs,
            players = (players?.get("sample") as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.get("name")?.jsonPrimitive?.content }.map(::stripCodes),
        )
    }

    /** Plain text of a chat component (string, object with text/extra, or array). */
    fun chatText(e: JsonElement?): String = when (e) {
        null -> ""
        is JsonPrimitive -> e.content
        is JsonArray -> e.joinToString("") { chatText(it) }
        is JsonObject -> ((e["text"] as? JsonPrimitive)?.content ?: (e["translate"] as? JsonPrimitive)?.content.orEmpty()) +
            (e["extra"] as? JsonArray).orEmpty().joinToString("") { chatText(it) }
    }

    fun stripCodes(s: String) = s.replace(Regex("§."), "")

    /** The 1.4–1.6 ping (servers before 1.7 don't speak the status protocol). */
    private fun legacy(a: Address, timeoutMs: Int): ServerStatus = Socket().use { s ->
        s.connect(InetSocketAddress(a.host, a.port), timeoutMs)
        s.soTimeout = timeoutMs
        val t0 = System.nanoTime()
        s.getOutputStream().apply { write(byteArrayOf(0xFE.toByte(), 0x01)); flush() }
        val d = DataInputStream(s.getInputStream())
        if (d.readUnsignedByte() != 0xFF) throw IOException("Not a Minecraft server")
        val n = d.readUnsignedShort()
        val text = String(ByteArray(n * 2).also { d.readFully(it) }, Charsets.UTF_16BE)
        val ms = (System.nanoTime() - t0) / 1_000_000
        return parseLegacy(text, ms)
    }

    fun parseLegacy(text: String, pingMs: Long): ServerStatus = if (text.startsWith("§1\u0000")) {
        val p = text.split('\u0000')
        ServerStatus(stripCodes(p.getOrElse(3) { "" }), p.getOrNull(4)?.toIntOrNull() ?: 0, p.getOrNull(5)?.toIntOrNull() ?: 0, p.getOrElse(2) { "" }, p.getOrNull(1)?.toIntOrNull() ?: -1, null, pingMs)
    } else {
        val p = text.split('§')
        ServerStatus(p.dropLast(2).joinToString("§"), p.getOrNull(p.size - 2)?.toIntOrNull() ?: 0, p.lastOrNull()?.toIntOrNull() ?: 0, "", -1, null, pingMs)
    }

    private fun writeVarInt(d: DataOutputStream, value: Int) {
        var v = value
        while (true) {
            if (v and 0x7F.inv() == 0) { d.writeByte(v); return }
            d.writeByte((v and 0x7F) or 0x80); v = v ushr 7
        }
    }

    private fun readVarInt(input: InputStream): Int {
        var result = 0
        for (i in 0 until 5) {
            val b = input.read()
            if (b < 0) throw IOException("Connection closed")
            result = result or ((b and 0x7F) shl (7 * i))
            if (b and 0x80 == 0) return result
        }
        throw IOException("VarInt too long")
    }

    private fun writeString(d: DataOutputStream, s: String) { val b = s.toByteArray(Charsets.UTF_8); writeVarInt(d, b.size); d.write(b) }
}
