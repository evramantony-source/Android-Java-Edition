/*
 * Port of Zalith Launcher 2 game/account/offline/OfflineYggdrasilServer.kt (GPL-3.0).
 * Same routes, metadata and signed texture payloads; upstream uses Ktor CIO, this uses a
 * plain ServerSocket on 127.0.0.1 so the engine needs no server framework.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.launch

import com.movtery.zalithlauncher.utils.logging.Logger
import dev.verdant.core.model.Account
import dev.verdant.engine.internal.EnginePaths
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import java.io.BufferedInputStream
import java.io.File
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

/**
 * Local Yggdrasil server that serves an offline account's own skin (and cape) to the game
 * through authlib-injector. Runs only when the offline account has a skin or cape file.
 */
class OfflineSkinServer private constructor(private val socket: ServerSocket) {
    private data class Character(val uuid: String, val name: String, val skin: ByteArray?, val skinHash: String?, val cape: ByteArray?, val capeHash: String?, val slim: Boolean)

    private val byUuid = ConcurrentHashMap<String, Character>()
    private val byName = ConcurrentHashMap<String, Character>()
    private val keyPair: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.genKeyPair()
    val port: Int get() = socket.localPort
    private val root get() = "http://localhost:$port"

    fun add(account: Account) {
        val skin = account.skinPath?.let(::File)?.takeIf { it.isFile }?.readBytes()
        val cape = account.capePath?.let(::File)?.takeIf { it.isFile }?.readBytes()
        val c = Character(account.uuid.replace("-", "").lowercase(), account.username, skin, skin?.let(::sha256), cape, cape?.let(::sha256), account.slimModel)
        byUuid[c.uuid] = c
        byName[c.name.lowercase()] = c
        Logger.info(TAG, "Serving skin for ${c.name} (${c.uuid}) on port $port")
    }

    private fun serve() {
        thread(name = "OfflineSkinServer", isDaemon = true) {
            while (!socket.isClosed) {
                val client = runCatching { socket.accept() }.getOrNull() ?: break
                thread(name = "OfflineSkinServer-conn", isDaemon = true) { runCatching { handle(client) }.onFailure { Logger.warning(TAG, "Request failed", it) } }
            }
        }
    }

    fun stop() = runCatching { socket.close() }

    private fun handle(s: Socket) = s.use { sock ->
        sock.soTimeout = 15_000
        val input = BufferedInputStream(sock.getInputStream())
        val requestLine = readLine(input) ?: return
        val headers = HashMap<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val i = line.indexOf(':'); if (i > 0) headers[line.take(i).trim().lowercase()] = line.substring(i + 1).trim()
        }
        val body = headers["content-length"]?.toIntOrNull()?.takeIf { it in 1..1_000_000 }?.let { n ->
            val buf = ByteArray(n); var read = 0
            while (read < n) { val r = input.read(buf, read, n - read); if (r < 0) break; read += r }
            String(buf, 0, read, Charsets.UTF_8)
        }
        val (method, target) = requestLine.split(' ').let { (it.getOrNull(0) ?: "") to (it.getOrNull(1) ?: "/") }
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { it.contains('=') }
            .associate { URLDecoder.decode(it.substringBefore('='), "UTF-8") to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        val out = sock.getOutputStream()
        when {
            method == "GET" && (path == "/" || path.isEmpty()) -> json(out, rootMeta())
            method == "GET" && path == "/status" -> json(out, """{"user.count":${byUuid.size},"token.count":0}""")
            method == "POST" && path == "/api/profiles/minecraft" -> json(out, profiles(body))
            method == "GET" && path == "/sessionserver/session/minecraft/hasJoined" ->
                byName[query["username"]?.lowercase()]?.let { json(out, complete(it)) } ?: respond(out, 204, "text/plain", ByteArray(0))
            method == "POST" && path == "/sessionserver/session/minecraft/join" -> respond(out, 204, "text/plain", ByteArray(0))
            method == "GET" && path.startsWith("/sessionserver/session/minecraft/profile/") ->
                byUuid[path.substringAfterLast('/').replace("-", "").lowercase()]?.let { json(out, complete(it)) } ?: respond(out, 204, "text/plain", ByteArray(0))
            method == "GET" && path.startsWith("/textures/") -> {
                val hash = path.substringAfterLast('/')
                val bytes = byUuid.values.firstNotNullOfOrNull { c -> when (hash) { c.skinHash -> c.skin; c.capeHash -> c.cape; else -> null } }
                if (bytes != null) respond(out, 200, "image/png", bytes, mapOf("Cache-Control" to "max-age=2592000, public", "ETag" to "\"$hash\""))
                else respond(out, 404, "text/plain", ByteArray(0))
            }
            else -> respond(out, 404, "application/json", """{"error":"Not Found"}""".toByteArray())
        }
    }

    private fun rootMeta() = buildJsonObject {
        put("skinDomains", JsonArray(listOf(JsonPrimitive("127.0.0.1"), JsonPrimitive("localhost"))))
        put("meta", buildJsonObject {
            put("serverName", JsonPrimitive("${com.movtery.zalithlauncher.BuildKeys.LAUNCHER_IDENTIFIER}_Offline"))
            put("implementationName", JsonPrimitive(com.movtery.zalithlauncher.BuildKeys.LAUNCHER_IDENTIFIER))
            put("implementationVersion", JsonPrimitive("1.0"))
            put("feature.non_email_login", JsonPrimitive(true))
        })
        put("signaturePublickey", JsonPrimitive("-----BEGIN PUBLIC KEY-----\n" + Base64.getEncoder().encodeToString(keyPair.public.encoded) + "\n-----END PUBLIC KEY-----"))
    }.toString()

    private fun profiles(body: String?): String {
        val names = runCatching { Json.parseToJsonElement(body ?: "[]").jsonArray.map { it.jsonPrimitive.content } }.getOrDefault(emptyList())
        return buildJsonArray {
            names.distinct().mapNotNull { byName[it.lowercase()] }.forEach { c ->
                add(buildJsonObject { put("id", JsonPrimitive(c.uuid)); put("name", JsonPrimitive(c.name)) })
            }
        }.toString()
    }

    private fun complete(c: Character): String {
        val textures = buildJsonObject {
            put("timestamp", JsonPrimitive(System.currentTimeMillis()))
            put("profileId", JsonPrimitive(c.uuid))
            put("profileName", JsonPrimitive(c.name))
            put("textures", buildJsonObject {
                c.skinHash?.let { h ->
                    put("SKIN", buildJsonObject {
                        put("url", JsonPrimitive("$root/textures/$h"))
                        // Only slim (Alex) skins carry metadata; classic (Steve) has none.
                        if (c.slim) put("metadata", buildJsonObject { put("model", JsonPrimitive("slim")) })
                    })
                }
                c.capeHash?.let { h -> put("CAPE", buildJsonObject { put("url", JsonPrimitive("$root/textures/$h")) }) }
            })
        }.toString()
        val encoded = Base64.getEncoder().encodeToString(textures.toByteArray(Charsets.UTF_8))
        val sig = Signature.getInstance("SHA1withRSA").run { initSign(keyPair.private); update(encoded.toByteArray(Charsets.UTF_8)); Base64.getEncoder().encodeToString(sign()) }
        return buildJsonObject {
            put("id", JsonPrimitive(c.uuid)); put("name", JsonPrimitive(c.name))
            put("properties", buildJsonArray {
                add(buildJsonObject { put("name", JsonPrimitive("textures")); put("value", JsonPrimitive(encoded)); put("signature", JsonPrimitive(sig)) })
            })
        }.toString()
    }

    private fun json(out: OutputStream, text: String) = respond(out, 200, "application/json; charset=utf-8", text.toByteArray(Charsets.UTF_8))

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray, extra: Map<String, String> = emptyMap()) {
        val reason = when (code) { 200 -> "OK"; 204 -> "No Content"; 404 -> "Not Found"; else -> "Error" }
        val head = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            append("Content-Type: $type\r\n")
            append("Content-Length: ${body.size}\r\n")
            append("Connection: close\r\n")
            extra.forEach { (k, v) -> append("$k: $v\r\n") }
            append("\r\n")
        }
        out.write(head.toByteArray(Charsets.ISO_8859_1)); out.write(body); out.flush()
    }

    private fun readLine(input: BufferedInputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = input.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 8192) return null
            sb.append(b.toChar())
        }
    }

    companion object {
        private const val TAG = "OfflineSkinServer"

        private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        /** Starts a server on a free loopback port. */
        fun start(): OfflineSkinServer = OfflineSkinServer(ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))).also { it.serve() }

        /**
         * JVM arguments for [account]: starts the server when an offline account has a skin or cape.
         * Returns the running server (keep it alive for the game's lifetime) and its args.
         */
        fun forAccount(account: Account): Pair<OfflineSkinServer, List<String>>? {
            val hasTexture = listOfNotNull(account.skinPath, account.capePath).any { File(it).isFile }
        if (!account.isOffline || !hasTexture) return null
            return runCatching {
                val server = start().also { it.add(account) }
                server to listOf(
                    "-javaagent:${EnginePaths.authlibInjector.absolutePath}=http://localhost:${server.port}",
                    "-Dauthlibinjector.side=client",
                )
            }.onFailure { Logger.warning(TAG, "Failed to start offline skin server", it) }.getOrNull()
        }
    }
}
