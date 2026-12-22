package dev.verdant.feature.server

import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minecraft's remote console protocol (Source RCON): little-endian packets of
 * length, request id, type, body and two zero bytes. The launcher talks to the server it started,
 * on the phone itself, for the console and the player list.
 */
class Rcon(private val host: String, private val port: Int, private val password: String) : AutoCloseable {
    private var socket: Socket? = null
    private var nextId = 1

    fun connect(timeoutMs: Int = 3000) {
        val s = Socket()
        s.connect(InetSocketAddress(host, port), timeoutMs)
        s.soTimeout = 10_000
        socket = s
        val id = send(TYPE_LOGIN, password)
        val reply = read()
        // A failed login answers with id -1.
        if (reply.first != id) { close(); throw IOException("RCON login refused") }
    }

    /** Runs [command]; returns the server's reply (may be empty). */
    @Synchronized
    fun command(command: String): String {
        if (socket == null) connect()
        val id = send(TYPE_COMMAND, command)
        val sb = StringBuilder()
        while (true) {
            val (rid, body) = read()
            if (rid == id) { sb.append(body); break }
        }
        return sb.toString()
    }

    private fun send(type: Int, body: String): Int {
        val id = nextId++
        val bytes = body.toByteArray(Charsets.UTF_8)
        val buf = ByteBuffer.allocate(4 + 4 + 4 + bytes.size + 2).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(4 + 4 + bytes.size + 2).putInt(id).putInt(type).put(bytes).put(0).put(0)
        val out = socket!!.getOutputStream()
        out.write(buf.array()); out.flush()
        return id
    }

    private fun read(): Pair<Int, String> {
        val input = DataInputStream(socket!!.getInputStream())
        val len = Integer.reverseBytes(input.readInt())
        if (len !in 10..1_048_576) throw IOException("Bad RCON packet length $len")
        val data = ByteArray(len)
        input.readFully(data)
        val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val id = b.int
        b.int // type
        val body = String(data, 8, (len - 10).coerceAtLeast(0), Charsets.UTF_8)
        return id to body
    }

    override fun close() {
        runCatching { socket?.close() }
        socket = null
    }

    companion object {
        const val TYPE_LOGIN = 3
        const val TYPE_COMMAND = 2
    }
}
