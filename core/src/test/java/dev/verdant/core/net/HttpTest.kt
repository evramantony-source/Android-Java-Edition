package dev.verdant.core.net

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

class HttpTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var a: MockWebServer
    private lateinit var b: MockWebServer
    private val body = "hello verdant".toByteArray()
    private val sha1 = MessageDigest.getInstance("SHA-1").digest(body).toHex()

    @Before fun setUp() { a = MockWebServer().also { it.start() }; b = MockWebServer().also { it.start() } }
    @After fun tearDown() { a.close(); b.close() }

    private fun ok() = MockResponse.Builder().code(200).body(Buffer().write(body)).build()
    private fun status(code: Int) = MockResponse.Builder().code(code).build()

    @Test fun downloadVerifiesSha1() = runTest {
        a.enqueue(ok())
        val f = tmp.newFile("x.bin").also { it.delete() }
        Http.download(listOf(a.url("/x").toString()), f, sha1, body.size.toLong())
        assertTrue(f.isValid(sha1, body.size.toLong()))
        assertFalse(java.io.File(f.path + ".part").exists())
    }

    @Test fun notFoundFallsBackToNextUrl() = runTest {
        a.enqueue(status(404)); b.enqueue(ok())
        val f = tmp.newFile("y.bin").also { it.delete() }
        Http.download(listOf(a.url("/y").toString(), b.url("/y").toString()), f, sha1)
        assertEquals(1, a.requestCount); assertEquals(1, b.requestCount)
        assertEquals(sha1, f.sha1())
    }

    @Test fun serverErrorIsRetried() = runTest {
        a.enqueue(status(500)); a.enqueue(ok())
        val f = tmp.newFile("z.bin").also { it.delete() }
        Http.download(listOf(a.url("/z").toString()), f, sha1)
        assertEquals(2, a.requestCount)
    }

    @Test fun rateLimitGetsMoreTriesAndHonoursRetryAfter() = runTest {
        // Four 429s would exhaust the normal three tries; throttling adds more.
        repeat(4) { a.enqueue(MockResponse.Builder().code(429).addHeader("Retry-After", "1").build()) }
        a.enqueue(ok())
        val f = tmp.newFile("r.bin").also { it.delete() }
        Http.download(listOf(a.url("/r").toString()), f, sha1)
        assertEquals(5, a.requestCount)
        assertEquals(sha1, f.sha1())
    }

    @Test fun downloadsWaitOutALongRateLimit() = runTest {
        // Ten 429s: more than an interactive call waits for, within what a file download waits.
        repeat(10) { a.enqueue(status(429)) }
        a.enqueue(ok())
        val f = tmp.newFile("l.bin").also { it.delete() }
        Http.download(listOf(a.url("/l").toString()), f, sha1)
        assertEquals(11, a.requestCount)
    }

    @Test fun wrongHashFailsWithVisibleError() = runTest {
        repeat(3) { a.enqueue(ok()) }
        val f = tmp.newFile("w.bin").also { it.delete() }
        try {
            Http.download(listOf(a.url("/w").toString()), f, "0".repeat(40))
            fail("expected failure")
        } catch (e: DownloadFailedException) {
            assertTrue(e.message!!.contains("SHA-1 mismatch"))
            assertFalse(f.exists())
        }
    }
}
