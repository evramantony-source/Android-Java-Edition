package dev.verdant.core.auth

import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.util.Base64

class MojangPlayerApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: MojangPlayerApi

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        val root = server.url("/").toString().trimEnd('/')
        api = MojangPlayerApi(api = root, session = root)
    }

    @After fun tearDown() = server.close()

    private fun json(code: Int, body: String = "") = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun profile(slim: Boolean, cape: Boolean): String {
        val tex = buildString {
            append("""{"textures":{"SKIN":{"url":"http://textures.minecraft.net/texture/abc123"""")
            if (slim) append(""","metadata":{"model":"slim"}""")
            append("}")
            if (cape) append(""","CAPE":{"url":"http://textures.minecraft.net/texture/cafe01"}""")
            append("}}")
        }
        val v = Base64.getEncoder().encodeToString(tex.toByteArray())
        return """{"id":"069a79f444e94726a5befca90e38aaf5","name":"Notch","properties":[{"name":"textures","value":"$v"}]}"""
    }

    @Test fun looksUpByName() = runTest {
        server.enqueue(json(200, """{"id":"069a79f444e94726a5befca90e38aaf5","name":"Notch"}"""))
        server.enqueue(json(200, profile(slim = true, cape = true)))
        val p = api.lookup("Notch")!!
        assertEquals("/users/profiles/minecraft/Notch", server.takeRequest().url.encodedPath)
        assertEquals("/session/minecraft/profile/069a79f444e94726a5befca90e38aaf5", server.takeRequest().url.encodedPath)
        assertEquals("Notch", p.name)
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", p.uuid)
        assertTrue(p.slim)
        assertEquals("http://textures.minecraft.net/texture/abc123", p.skinUrl)
        assertEquals("http://textures.minecraft.net/texture/cafe01", p.capeUrl)
    }

    @Test fun uuidSkipsTheNameLookup() = runTest {
        server.enqueue(json(200, profile(slim = false, cape = false)))
        val p = api.lookup("069a79f4-44e9-4726-a5be-fca90e38aaf5")!!
        assertEquals(1, server.requestCount)
        assertFalse(p.slim); assertNull(p.capeUrl)
    }

    @Test fun unknownPlayerIsNull() = runTest {
        server.enqueue(json(204))
        assertNull(api.lookup("NoSuchPlayer_1"))
    }

    @Test fun badNamesAreRefusedWithoutARequest() = runTest {
        try { api.lookup("a b"); fail("expected an error") } catch (e: MojangPlayerApi.LookupException) { assertTrue(e.message!!.contains("3–16")) }
        assertEquals(0, server.requestCount)
    }

    @Test fun onlyMojangTextureUrlsAreDownloaded() = runTest {
        try { api.texture("https://evil.example/texture/abc"); fail("expected refusal") } catch (_: IllegalArgumentException) { }
    }
}

class YggdrasilTextureUploadTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() = server.close()

    private fun account() = Account(
        id = "a", type = AccountType.AUTHLIB_INJECTOR, username = "Alex", uuid = "11111111-2222-3333-4444-555555555555",
        accessToken = "tok", authServerUrl = server.url("/api/yggdrasil/").toString(), authServerName = "Test skins",
    )

    @Test fun uploadsTheSkinWithItsModel() = runTest {
        server.enqueue(MockResponse.Builder().code(204).build())
        YggdrasilAuth().uploadTexture(account(), "skin", byteArrayOf(1, 2, 3), slim = true)
        val r = server.takeRequest()
        assertEquals("PUT", r.method)
        assertEquals("/api/yggdrasil/api/user/profile/11111111222233334444555555555555/skin", r.url.encodedPath)
        assertEquals("Bearer tok", r.headers["Authorization"])
        val body = r.body!!.utf8()
        assertTrue(body.contains("name=\"model\"") && body.contains("slim"))
        assertTrue(body.contains("name=\"file\""))
    }

    @Test fun serversThatRefuseUploadsSaySo() = runTest {
        server.enqueue(MockResponse.Builder().code(405).build())
        try {
            YggdrasilAuth().uploadTexture(account(), "cape", byteArrayOf(1), slim = false)
            fail("expected an error")
        } catch (e: LoginException) {
            assertTrue(e.message!!.contains("doesn't let launchers change the cape"))
        }
    }
}
