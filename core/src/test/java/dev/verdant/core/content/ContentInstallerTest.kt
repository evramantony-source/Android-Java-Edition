package dev.verdant.core.content

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.security.MessageDigest

class ContentInstallerTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

    private class FakeSource(val versions: Map<String, List<ProjectVersion>>) : ContentSource {
        override val platform = Platform.MODRINTH
        override suspend fun search(q: SearchQuery) = SearchPage(emptyList(), 0, 0)
        override suspend fun project(id: String) = error("unused")
        override suspend fun versions(projectId: String, gameVersion: String?, loaders: List<String>) =
            versions[projectId].orEmpty().filter { v -> (gameVersion == null || gameVersion in v.gameVersions) && (loaders.isEmpty() || v.loaders.any { it in loaders }) }
        override suspend fun version(projectId: String, versionId: String) = versions.values.flatten().first { it.id == versionId }
        override suspend fun categories(type: ProjectType) = emptyList<Category>()
        override suspend fun projects(ids: List<String>) = ids.map { ProjectSummary(Platform.MODRINTH, it, it, ProjectType.MOD, "Title $it", "", "", null, 0, 0, emptyList(), 0) }
    }

    private fun version(pid: String, id: String, url: String, sha: String, deps: List<Dependency> = emptyList(), mc: String = "1.20.1") =
        ProjectVersion(Platform.MODRINTH, id, pid, id, id, listOf(mc), listOf("fabric"), ReleaseType.RELEASE, 1, 0, listOf(VersionFile(url, "$pid-$id.jar", sha, -1, true)), deps)

    @Test fun plansDependenciesAndInstalls() = runTest {
        val server = MockWebServer().also { it.start() }
        val bodyA = "mod a".toByteArray(); val bodyB = "mod b".toByteArray()
        server.enqueue(MockResponse.Builder().body(Buffer().write(bodyA)).build())
        server.enqueue(MockResponse.Builder().body(Buffer().write(bodyB)).build())
        val src = FakeSource(mapOf(
            "a" to listOf(version("a", "a1", server.url("/a").toString(), sha1(bodyA), listOf(
                Dependency("b", null, DependencyType.REQUIRED), Dependency("c", null, DependencyType.REQUIRED),
                Dependency("d", null, DependencyType.OPTIONAL)))),
            "b" to listOf(version("b", "b1", server.url("/b").toString(), sha1(bodyB), listOf(Dependency("a", null, DependencyType.REQUIRED)))),
            "c" to listOf(version("c", "c1", "https://x", "00", mc = "1.19.2")),
        ))
        val installer = ContentInstaller(ContentSources(src, null))
        val game = tmp.newFolder("game")
        val project = ProjectSummary(Platform.MODRINTH, "a", "a", ProjectType.MOD, "Mod A", "", "", null, 0, 0, emptyList(), 0)
        val target = InstallTarget(game, "1.20.1", listOf("fabric"), ProjectType.MOD)
        val plan = installer.plan(target, project)
        assertEquals(listOf("a", "b"), plan.items.map { it.projectId })
        assertEquals("Title b", plan.items[1].title)
        assertEquals(listOf("Title c"), plan.missing.map { it.title })
        assertEquals(listOf("d"), plan.optional.map { it.projectId })

        installer.install(plan)
        assertTrue(File(game, "mods/a-a1.jar").isFile)
        assertTrue(File(game, "mods/b-b1.jar").isFile)
        assertEquals(setOf("a", "b"), ContentIndex.read(game).map { it.projectId }.toSet())

        // Installing again: already there, and the dependency isn't planned twice.
        val again = installer.plan(target, project)
        assertTrue(again.alreadyInstalled)
        assertEquals(1, again.items.size)
        server.close()
    }

    @Test fun refusesFilesWithoutChecksum() = runTest {
        val src = FakeSource(mapOf("a" to listOf(version("a", "a1", "https://x/a.jar", "").let { it.copy(files = listOf(it.files[0].copy(sha1 = null))) })))
        val installer = ContentInstaller(ContentSources(src, null))
        val game = tmp.newFolder("g2")
        val plan = installer.plan(InstallTarget(game, "1.20.1", listOf("fabric"), ProjectType.MOD), ProjectSummary(Platform.MODRINTH, "a", "a", ProjectType.MOD, "A", "", "", null, 0, 0, emptyList(), 0))
        val err = runCatching { installer.install(plan) }.exceptionOrNull()
        assertTrue(err is ContentException)
        assertFalse(File(game, "mods/a-a1.jar").exists())
    }
}
