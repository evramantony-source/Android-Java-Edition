package dev.verdant.core.install

import dev.verdant.core.paths.LauncherPaths
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

/** Libraries whose JSON gives no SHA-1 are checked against the repository's `.sha1` file. */
class SidecarVerificationTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val body = "fake library".toByteArray()
    private val sha1 = MessageDigest.getInstance("SHA-1").digest(body).joinToString("") { "%02x".format(it) }

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.close() }

    private fun ok(bytes: ByteArray) = MockResponse.Builder().code(200).body(Buffer().write(bytes)).build()

    private fun task(paths: LauncherPaths): VanillaInstaller.FileTask {
        val lib = VersionJson.Library(name = "net.fabricmc:fake:1.0", url = server.url("/maven/").toString())
        val version = VersionJson(id = "x", libraries = listOf(lib))
        return VanillaInstaller(paths).libraryTasks(version).single()
    }

    @Test fun downloadsAndCachesThePublishedHash() = runTest {
        val paths = LauncherPaths(tmp.root).also { it.ensure() }
        server.enqueue(ok("$sha1  fake-1.0.jar\n".toByteArray()))
        server.enqueue(ok(body))
        val t = task(paths)
        VanillaInstaller(paths).runTasks(listOf(t), { })
        assertTrue(t.target.isFile)
        assertEquals(sha1, File(t.target.path + ".sha1").readText())
        assertEquals("/maven/net/fabricmc/fake/1.0/fake-1.0.jar.sha1", server.takeRequest().target)

        // Offline re-check: the cached hash is enough, no request is made.
        server.close()
        VanillaInstaller(paths).runTasks(listOf(t), { })
    }

    @Test fun rejectsAFileThatDoesNotMatch() = runTest {
        val paths = LauncherPaths(tmp.root).also { it.ensure() }
        server.enqueue(ok("0000000000000000000000000000000000000000".toByteArray()))
        repeat(8) { server.enqueue(ok(body)) }
        val t = task(paths)
        try {
            VanillaInstaller(paths).runTasks(listOf(t), { })
            fail("a mismatching download must not be accepted")
        } catch (_: Exception) {
        }
        assertTrue(!t.target.isFile)
    }
}
