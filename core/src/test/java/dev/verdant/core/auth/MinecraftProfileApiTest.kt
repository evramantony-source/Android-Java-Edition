package dev.verdant.core.auth

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class MinecraftProfileApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: MinecraftProfileApi

    private val profile = """{"id":"0123456789abcdef0123456789abcdef","name":"Steve",
        "skins":[{"id":"s1","state":"ACTIVE","url":"http://textures/s1","variant":"SLIM"}],
        "capes":[{"id":"11111111-2222-3333-4444-555555555555","state":"INACTIVE","url":"http://textures/c1","alias":"Migrator"},
                 {"id":"66666666-7777-8888-9999-000000000000","state":"ACTIVE","url":"http://textures/c2","alias":"Vanilla"}]}"""

    @Before fun setUp() {
        server = MockWebServer().also { it.start() }
        api = MinecraftProfileApi(server.url("/").toString().trimEnd('/'))
    }

    @After fun tearDown() = server.close()

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test fun readsTheProfile() = runTest {
        server.enqueue(json(200, profile))
        val p = api.profile("tok")
        val r = server.takeRequest()
        assertEquals("/minecraft/profile", r.url.encodedPath)
        assertEquals("Bearer tok", r.headers["Authorization"])
        assertEquals("Steve", p.name)
        assertTrue(p.activeSkin!!.slim)
        assertEquals("Vanilla", p.activeCape!!.alias)
    }

    @Test fun uploadsTheSkinAsMultipart() = runTest {
        server.enqueue(json(200, profile))
        api.uploadSkin("tok", byteArrayOf(1, 2, 3), slim = true)
        val r = server.takeRequest()
        assertEquals("POST", r.method)
        assertEquals("/minecraft/profile/skins", r.url.encodedPath)
        assertTrue(r.headers["Content-Type"]!!.startsWith("multipart/form-data"))
        val body = r.body!!.utf8()
        assertTrue(body.contains("name=\"variant\""))
        assertTrue(body.contains("slim"))
        assertTrue(body.contains("filename=\"skin.png\""))
    }

    @Test fun showsAndHidesCapes() = runTest {
        server.enqueue(json(200, profile))
        server.enqueue(json(200, profile))
        api.setCape("tok", "11111111-2222-3333-4444-555555555555")
        val put = server.takeRequest()
        assertEquals("PUT", put.method)
        assertEquals("/minecraft/profile/capes/active", put.url.encodedPath)
        assertEquals("""{"capeId":"11111111-2222-3333-4444-555555555555"}""", put.body!!.utf8())
        api.setCape("tok", null)
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test fun refusesCapeIdsThatAreNotUuids() = runTest {
        assertTrue(MinecraftProfileApi.isValidCapeId("0123456789abcdef0123456789abcdef"))
        assertFalse(MinecraftProfileApi.isValidCapeId("\",\"x\":\""))
        try { api.setCape("tok", "abc\"}"); fail() } catch (_: IllegalArgumentException) {}
        assertEquals(0, server.requestCount)
    }

    @Test fun explainsErrors() = runTest {
        server.enqueue(json(401, "{}"))
        try { api.profile("tok"); fail() } catch (e: LoginException) { assertTrue(e.sessionExpired) }
        server.enqueue(json(400, """{"errorMessage":"Invalid skin dimensions"}"""))
        try { api.uploadSkin("tok", byteArrayOf(0), false); fail() } catch (e: LoginException) {
            assertTrue(e.message!!.contains("Invalid skin dimensions"))
        }
        server.enqueue(json(404, "{}"))
        try { api.profile("tok"); fail() } catch (e: LoginException) { assertTrue(e.message!!.contains("Java Edition")) }
    }
}
