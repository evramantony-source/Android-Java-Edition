package dev.verdant.core.skins

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class MineSkinApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: MineSkinApi

    @Before fun setUp() { server = MockWebServer().also { it.start() }; api = MineSkinApi(server.url("/").toString().trimEnd('/')) }
    @After fun tearDown() = server.close()

    private fun json(code: Int, body: String) = MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    // Shape copied from a real api.mineskin.org/v2/skins answer (2026-12-07).
    private val page = """{"success":true,"skins":[
        {"uuid":"cf47e476b3cd41848dd191a9330a2408","shortId":"1774d7a8","name":"Knight","texture":"e8ce2b20f1cc77d1853dd41bc3295ca3489d6488986ea369d88b221ea6d0ee69","timestamp":1796662553954},
        {"uuid":"bad","name":"x","texture":"not-a-hash"}],
        "pagination":{"current":{},"next":{"after":"cf47e476b3cd41848dd191a9330a2408"}},
        "warnings":[{"code":"no_api_key","message":"No API Key provided"}]}"""

    @Test fun listsAndPages() = runTest {
        server.enqueue(json(200, page))
        val p = api.list("knight blue", after = "abc")
        val r = server.takeRequest()
        assertEquals("/v2/skins", r.url.encodedPath)
        assertEquals("knight blue", r.url.queryParameter("filter"))
        assertEquals("abc", r.url.queryParameter("after"))
        assertEquals(1, p.skins.size) // the malformed texture hash is dropped
        assertEquals("Knight", p.skins[0].name)
        assertEquals("https://textures.minecraft.net/texture/e8ce2b20f1cc77d1853dd41bc3295ca3489d6488986ea369d88b221ea6d0ee69", p.skins[0].imageUrl)
        assertEquals("cf47e476b3cd41848dd191a9330a2408", p.next)
    }

    @Test fun readsTheModel() = runTest {
        server.enqueue(json(200, """{"success":true,"skin":{"uuid":"cf47e476b3cd41848dd191a9330a2408","variant":"slim"}}"""))
        assertTrue(api.isSlim("cf47e476b3cd41848dd191a9330a2408")!!)
        assertNull(api.isSlim("../etc")) // refused without a request
        assertEquals(1, server.requestCount)
    }

    @Test fun rateLimitIsExplained() = runTest {
        repeat(10) { server.enqueue(json(429, "{}")) } // HTTP calls retry 429 before giving up
        try { api.list(); fail("expected an error") } catch (e: MineSkinApi.GalleryException) { assertTrue(e.message!!.contains("limiting")) }
    }
}
