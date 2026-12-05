package dev.verdant.core.content

import dev.verdant.core.repo.ContentKind
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class UpdateCheckerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer().also { it.start() }
    private val bodies = mutableListOf<String>()

    @After fun stop() = server.close()

    private fun sha1(s: String) = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    private fun version(id: String, pid: String, file: String, content: String) = """
        {"id":"$id","project_id":"$pid","name":"$id","version_number":"$id","game_versions":["1.20.1"],"loaders":["fabric"],
         "version_type":"release","date_published":"2026-01-01T00:00:00Z","downloads":1,
         "files":[{"url":"${server.url("/dl/$file")}","filename":"$file","hashes":{"sha1":"${sha1(content)}"},"size":${content.length},"primary":true}],
         "dependencies":[]}
    """.trimIndent()

    @Test fun findsAndAppliesUpdates() = runTest {
        val game = tmp.newFolder("game")
        File(game, "mods").mkdirs(); File(game, "resourcepacks").mkdirs()
        File(game, "mods/sodium-old.jar").writeText("sodium 1")
        File(game, "mods/lithium.jar").writeText("lithium current")
        File(game, "resourcepacks/faithful-old.zip.disabled").writeText("faithful 1")
        File(game, "mods/unknown.jar").writeText("not on modrinth")

        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.url.encodedPath
                val body = request.body?.utf8().orEmpty()
                synchronized(bodies) { bodies += body }
                return when {
                    path == "/v2/version_files/update" && "\"fabric\"" in body -> MockResponse.Builder().body("""{
                        "${sha1("sodium 1")}": ${version("s2", "AANobbMI", "sodium-2.jar", "sodium 2")},
                        "${sha1("lithium current")}": ${version("l1", "gvQqBUqZ", "lithium.jar", "lithium current")}
                    }""").build()
                    path == "/v2/version_files/update" && "\"minecraft\"" in body ->
                        MockResponse.Builder().body("""{"${sha1("faithful 1")}": ${version("f2", "faith", "faithful-2.zip", "faithful 2")}}""").build()
                    path == "/v2/projects" -> MockResponse.Builder().body("""[
                        {"id":"AANobbMI","slug":"sodium","project_type":"mod","title":"Sodium","icon_url":"https://cdn/s.png"},
                        {"id":"faith","slug":"faithful","project_type":"resourcepack","title":"Faithful"}]""").build()
                    path == "/dl/sodium-2.jar" -> MockResponse.Builder().body("sodium 2").build()
                    path == "/dl/faithful-2.zip" -> MockResponse.Builder().body("faithful 2").build()
                    else -> MockResponse.Builder().code(404).build()
                }
            }
        }
        val checker = UpdateChecker(ContentSources(ModrinthSource(server.url("/v2").toString().trimEnd('/')), null))
        val updates = checker.check(game, "1.20.1", listOf("fabric"))

        assertEquals(listOf("Faithful", "Sodium"), updates.map { it.title })
        assertTrue(bodies.any { "\"game_versions\":[\"1.20.1\"]" in it && "\"algorithm\":\"sha1\"" in it })
        val sodium = updates.first { it.title == "Sodium" }
        assertEquals("s2", sodium.version.id)
        assertEquals("https://cdn/s.png", sodium.iconUrl)
        assertFalse(updates.first { it.title == "Faithful" }.enabled)

        checker.apply(game, updates)
        assertEquals("sodium 2", File(game, "mods/sodium-2.jar").readText())
        assertFalse(File(game, "mods/sodium-old.jar").exists())
        assertTrue("a disabled pack stays disabled", File(game, "resourcepacks/faithful-2.zip.disabled").isFile)
        assertFalse(File(game, "resourcepacks/faithful-old.zip.disabled").exists())
        assertTrue(File(game, "mods/lithium.jar").isFile)
        assertTrue(File(game, "mods/unknown.jar").isFile)
        assertEquals(setOf("sodium-2.jar", "faithful-2.zip"), ContentIndex.read(game).map { it.fileName }.toSet())

        // Nothing left to update.
        assertTrue(checker.check(game, "1.20.1", listOf("fabric"), listOf(ContentKind.MODS)).none { it.title == "Sodium" })
    }

    @Test fun badDownloadKeepsTheOldFile() = runTest {
        val game = tmp.newFolder("game2")
        File(game, "mods").mkdirs()
        File(game, "mods/a.jar").writeText("a 1")
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.url.encodedPath) {
                "/v2/version_files/update" -> MockResponse.Builder().body("""{"${sha1("a 1")}": ${version("a2", "A", "a-2.jar", "a 2")}}""").build()
                "/v2/projects" -> MockResponse.Builder().body("[]").build()
                // Wrong content: the SHA-1 check must reject it.
                "/dl/a-2.jar" -> MockResponse.Builder().body("tampered").build()
                else -> MockResponse.Builder().code(404).build()
            }
        }
        val checker = UpdateChecker(ContentSources(ModrinthSource(server.url("/v2").toString().trimEnd('/')), null))
        val updates = checker.check(game, "1.20.1", listOf("fabric"))
        assertEquals(1, updates.size)
        assertTrue(runCatching { checker.apply(game, updates) }.isFailure)
        assertEquals("a 1", File(game, "mods/a.jar").readText())
        assertFalse(File(game, "mods/a-2.jar").exists())
    }
}
