package dev.verdant.engine.launch

import dev.verdant.core.model.OfflineAccounts
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.net.HttpURLConnection
import java.net.URL
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

class OfflineSkinServerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = OfflineSkinServer.start()
    private val skin = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3, 4)

    @After fun tearDown() { server.stop() }

    private fun get(path: String, method: String = "GET", body: String? = null): Pair<Int, ByteArray> {
        val c = URL("http://127.0.0.1:${server.port}$path").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection
        c.requestMethod = method
        if (body != null) { c.doOutput = true; c.setRequestProperty("Content-Type", "application/json"); c.outputStream.use { it.write(body.toByteArray()) } }
        val code = c.responseCode
        val bytes = (if (code < 400) c.inputStream else c.errorStream)?.use { it.readBytes() } ?: ByteArray(0)
        return code to bytes
    }

    private fun addSteve(slim: Boolean) = OfflineAccounts.create("Steve").copy(
        skinPath = tmp.newFile("steve.png").apply { writeBytes(skin) }.absolutePath, slimModel = slim,
    ).also { server.add(it) }

    @Test fun servesSignedProfileWithSkin() {
        val acc = addSteve(slim = true)
        val meta = Json.parseToJsonElement(String(get("/").second)).jsonObject
        val pem = meta["signaturePublickey"]!!.jsonPrimitive.content
        val key = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getMimeDecoder().decode(pem.lines().filterNot { it.startsWith("-----") }.joinToString(""))))

        val uuid = acc.uuid.replace("-", "")
        val (code, body) = get("/sessionserver/session/minecraft/profile/$uuid?unsigned=false")
        assertEquals(200, code)
        val prop = Json.parseToJsonElement(String(body)).jsonObject["properties"]!!.jsonArray[0].jsonObject
        val value = prop["value"]!!.jsonPrimitive.content
        val ok = Signature.getInstance("SHA1withRSA").run {
            initVerify(key); update(value.toByteArray()); verify(Base64.getDecoder().decode(prop["signature"]!!.jsonPrimitive.content))
        }
        assertTrue("texture signature must verify", ok)

        val textures = Json.parseToJsonElement(String(Base64.getDecoder().decode(value))).jsonObject["textures"]!!.jsonObject
        val skinObj = textures["SKIN"]!!.jsonObject
        assertEquals("slim", skinObj["metadata"]!!.jsonObject["model"]!!.jsonPrimitive.content)
        val url = skinObj["url"]!!.jsonPrimitive.content
        val (tCode, tBytes) = get(url.substringAfter(":${server.port}"))
        assertEquals(200, tCode)
        assertArrayEquals(skin, tBytes)
    }

    @Test fun classicSkinHasNoMetadata() {
        val acc = addSteve(slim = false)
        val body = String(get("/sessionserver/session/minecraft/hasJoined?username=steve&serverId=x").second)
        val value = Json.parseToJsonElement(body).jsonObject["properties"]!!.jsonArray[0].jsonObject["value"]!!.jsonPrimitive.content
        val skinObj = Json.parseToJsonElement(String(Base64.getDecoder().decode(value))).jsonObject["textures"]!!.jsonObject["SKIN"]!!.jsonObject
        assertTrue(skinObj["metadata"] == null)
        assertEquals(acc.uuid.replace("-", ""), Json.parseToJsonElement(body).jsonObject["id"]!!.jsonPrimitive.content)
    }

    @Test fun profileLookupByName() {
        addSteve(slim = false)
        val arr = Json.parseToJsonElement(String(get("/api/profiles/minecraft", "POST", """["Steve","Nobody"]""").second)).jsonArray
        assertEquals(1, arr.size)
        assertEquals("Steve", arr[0].jsonObject["name"]!!.jsonPrimitive.content)
    }

    @Test fun unknownPlayerAndPath() {
        assertEquals(204, get("/sessionserver/session/minecraft/profile/00000000000000000000000000000000").first)
        assertEquals(404, get("/nope").first)
        assertEquals(204, get("/sessionserver/session/minecraft/join", "POST", "{}").first)
    }

    @Test fun offlineAccountWithoutSkinNeedsNoServer() {
        assertEquals(null, OfflineSkinServer.forAccount(OfflineAccounts.create("Alex")))
    }
}
