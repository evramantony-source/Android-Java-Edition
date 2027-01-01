package dev.verdant.core.content

import dev.verdant.core.content.modpack.ManualDownloads
import dev.verdant.core.log.LauncherLog
import dev.verdant.core.net.CurseForgeAuth
import dev.verdant.core.net.CurseForgeKeyException
import dev.verdant.core.net.Http
import dev.verdant.core.repo.ContentKind
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.security.SecretCipher
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Base64

/** CurseForge from key to installed file, against [FakeCurseForge]: no real key or network. */
class CurseForgeTest {
    @get:Rule val tmp = TemporaryFolder()
    private val cf = FakeCurseForge()
    private lateinit var keys: CurseForgeKeyStore
    private lateinit var sources: ContentSources
    private lateinit var source: CurseForgeSource
    private lateinit var keyFile: File

    private object TestCipher : SecretCipher {
        override fun encrypt(plain: String) = "v1:" + Base64.getEncoder().encodeToString(plain.reversed().toByteArray())
        override fun decrypt(encoded: String) = runCatching { String(Base64.getDecoder().decode(encoded.removePrefix("v1:"))).reversed() }.getOrNull()
    }

    /** Modrinth is never asked in these tests. */
    private object NoModrinth : ContentSource {
        override val platform = Platform.MODRINTH
        override suspend fun search(q: SearchQuery) = error("Modrinth was asked")
        override suspend fun project(id: String) = error("Modrinth was asked")
        override suspend fun versions(projectId: String, gameVersion: String?, loaders: List<String>) = error("Modrinth was asked")
        override suspend fun version(projectId: String, versionId: String) = error("Modrinth was asked")
        override suspend fun categories(type: ProjectType) = error("Modrinth was asked")
        override suspend fun projects(ids: List<String>) = error("Modrinth was asked")
    }

    @Before fun start() {
        cf.start()
        CurseForgeAuth.isHost = cf.isHost
        keyFile = File(tmp.root, "private/curseforge.key")
        keys = CurseForgeKeyStore(keyFile, TestCipher)
        source = CurseForgeSource(cf.base)
        sources = ContentSources(NoModrinth, source) { keys.hasKey.value }
    }

    @After fun stop() {
        cf.close()
        CurseForgeAuth.isHost = CurseForgeAuth.DEFAULT_HOSTS
        CurseForgeAuth.key = { null }
    }

    private fun run(block: suspend () -> Unit) = runBlocking { block() }
    private fun withKey(block: suspend () -> Unit) = run { keys.save(FakeCurseForge.KEY); block() }
    private suspend fun <T> failure(block: suspend () -> T): Throwable = try { block(); throw AssertionError("expected a failure") } catch (e: Exception) { e }
    private fun target(dir: File, type: ProjectType = ProjectType.MOD, world: String? = null) = InstallTarget(dir, "1.20.1", listOf("fabric"), type, world)
    private fun mods(dir: File) = File(dir, "mods").list().orEmpty().sorted()

    // The key ------------------------------------------------------------------------------------

    @Test fun withoutKeyCurseForgeSaysWhatIsMissing() = run {
        assertFalse(keys.hasKey.value)
        assertEquals(listOf(Platform.MODRINTH), sources.available)
        val e = failure { sources[Platform.CURSEFORGE] }
        assertTrue(e is CurseForgeKeyProblem)
        assertEquals("CurseForge key missing or invalid", e.message)
        assertTrue(cf.hits.isEmpty())
    }

    @Test fun invalidKeyIsReportedEverywhere() = run {
        keys.save("not-the-right-key")
        assertEquals("CurseForge key missing or invalid", failure { sources[Platform.CURSEFORGE].search(SearchQuery("jei")) }.message)
        assertTrue(failure { source.testKey("another-wrong-key") } is CurseForgeKeyProblem)
        val file = File(tmp.root, "jei.jar")
        val f = cf.file(9102)
        val e = failure { Http.download(listOf("http://127.0.0.1:${cf.base.toHttpUrl().port}/edge/9102/jei-2.jar"), file, FakeCurseForge.sha1(f.bytes), f.bytes.size.toLong()) }
        assertTrue(e is CurseForgeKeyException)
        assertTrue(e.message!!, e.message!!.startsWith("CurseForge key missing or invalid"))
        assertFalse(e.message!!.contains("Size mismatch"))
        assertFalse(file.exists())
        assertEquals("a refused key is not retried", 1, cf.hits.count { it.path.startsWith("/edge") })
    }

    @Test fun keyIsTestedBeforeSaving() = run {
        source.testKey("  ${FakeCurseForge.KEY}\n")
        assertFalse("testing doesn't save", keys.hasKey.value)
    }

    @Test fun replacingAKeyIsNoticed() = run {
        keys.save("the-wrong-key"); val before = keys.changes.value
        keys.save(FakeCurseForge.KEY)
        assertTrue("Browse reloads on this", keys.changes.value > before)
        assertEquals(1, sources[Platform.CURSEFORGE].search(SearchQuery("enough")).total)
    }

    @Test fun keyIsStoredEncryptedAndCanBeRemoved() = run {
        keys.save(" ${FakeCurseForge.KEY} ")
        assertTrue(keys.hasKey.value)
        assertFalse(keyFile.readText().contains(FakeCurseForge.KEY))
        assertEquals(FakeCurseForge.KEY, CurseForgeAuth.key())
        assertTrue("found again after a restart", CurseForgeKeyStore(keyFile, TestCipher).hasKey.value)
        keys = CurseForgeKeyStore(keyFile, TestCipher)
        keys.remove()
        assertFalse(keyFile.exists()); assertNull(CurseForgeAuth.key()); assertFalse(keys.hasKey.value)
        assertTrue(failure { keys.save("two words") } is ContentException)
        assertTrue(failure { keys.save("") } is ContentException)
    }

    @Test fun keyNeverReachesALog() = withKey {
        val log = LauncherLog(File(tmp.root, "logs"))
        assertTrue(log.open())
        log.write('E', "Test", "sent x-api-key: ${FakeCurseForge.KEY} to CurseForge", IllegalStateException("key=${FakeCurseForge.KEY}"))
        log.write('E', "Test", "header x-api-key: some-other-value, and \$2a\$10\$abcdefghijklmnopqrstuvwxyz")
        log.close()
        val text = log.files().single().readText()
        assertFalse(text, text.contains(FakeCurseForge.KEY)); assertFalse(text, text.contains("some-other-value")); assertFalse(text, text.contains("abcdefghijklmnop"))
        assertTrue(text.contains("[CurseForge key]"))
    }

    // Where the key goes -------------------------------------------------------------------------

    @Test fun onlyCurseForgeHostsOverHttpsGetTheKey() {
        val ok = CurseForgeAuth.DEFAULT_HOSTS
        listOf("https://api.curseforge.com/v1/games", "https://edge.forgecdn.net/files/1/2/a.jar", "https://mediafilez.forgecdn.net/files/1/2/a.jar").forEach { assertTrue(it, ok(it.toHttpUrl())) }
        listOf("http://api.curseforge.com/v1", "https://api.curseforge.com.example.com/", "https://evilforgecdn.net/", "https://cdn.modrinth.com/x", "https://www.curseforge.com/", "https://maven.minecraftforge.net/")
            .forEach { assertFalse(it, ok(it.toHttpUrl())) }
    }

    @Test fun keyIsDroppedWhenADownloadRedirectsToAnotherSite() = withKey {
        val dir = tmp.newFolder("far")
        val installer = ContentInstaller(sources)
        installer.install(installer.plan(target(dir), cf.summary(500002)))
        assertEquals(listOf("far-1.jar"), mods(dir))
        assertEquals(FakeCurseForge.KEY, cf.hits.single { it.path.startsWith("/edge") }.key)
        val last = cf.hits.single { it.path.startsWith("/cdn") }
        assertEquals("localhost", last.host); assertNull("the key reached another site", last.key)
    }

    @Test fun keyIsNotSentToOtherSites() = withKey {
        MockWebServer().use { other ->
            other.start()
            other.enqueue(MockResponse.Builder().body("hello").build())
            assertEquals("hello", Http.getString(other.url("/").toString()))
            assertNull(other.takeRequest().headers["x-api-key"])
        }
    }

    // Browsing -----------------------------------------------------------------------------------

    @Test fun searchPageTypesAndGallery() = withKey {
        val src = sources[Platform.CURSEFORGE]
        val hit = src.search(SearchQuery("enough", ProjectType.MOD, "1.20.1", listOf("fabric"), listOf("420"))).hits.single()
        assertEquals("238222", hit.id); assertEquals(Platform.CURSEFORGE, hit.platform); assertEquals(1_234_567L, hit.downloads); assertEquals("tester", hit.author)
        assertEquals(0, src.search(SearchQuery("no such thing")).total)
        assertEquals(ProjectType.entries.toSet(), src.types())
        for (t in ProjectType.entries) assertTrue("$t", src.search(SearchQuery(type = t)).hits.let { l -> l.isNotEmpty() && l.all { it.type == t } })
        val p = src.project("238222")
        assertEquals("https://www.curseforge.com/minecraft/mc-mods/jei", p.pageUrl)
        assertEquals("https://example.com/shot.png", p.gallery.single().url)
        assertTrue(p.body, p.body.contains("href=\"https://example.com/wiki\""))
        assertEquals(listOf("9102", "9101"), src.versions("238222", "1.20.1", listOf("fabric")).map { it.id })
        assertEquals("Quilt runs Fabric mods", listOf("9102", "9101"), src.versions("238222", "1.20.1", listOf("quilt", "fabric")).map { it.id })
        assertEquals("Storage", src.categories(ProjectType.MOD).single().name)
        assertEquals("238222", source.bySlug("jei", ProjectType.MOD)?.id)
    }

    // Installing ---------------------------------------------------------------------------------

    @Test fun installsAModWithItsRequiredDependency() = withKey {
        val dir = tmp.newFolder("game")
        val installer = ContentInstaller(sources)
        val plan = installer.plan(target(dir), cf.summary(238222))
        assertEquals(listOf("238222", "306612"), plan.items.map { it.projectId }); assertEquals("Fabric API", plan.items[1].title)
        val result = installer.install(plan)
        assertTrue(result.blocked.isEmpty())
        assertEquals(listOf("fabric-api-1.jar", "jei-2.jar"), mods(dir))
        assertTrue(ContentIndex.read(dir).all { it.platform == Platform.CURSEFORGE })
        assertTrue(installer.plan(target(dir), cf.summary(238222)).alreadyInstalled)
    }

    /** Puts a mod in the instance as if it came from Modrinth ([projectId] null: added by hand). */
    private fun present(dir: File, name: String, id: String, title: String, projectId: String?) {
        val bytes = FakeCurseForge.modJar(id, title, "0.9.0")
        File(dir, "mods").mkdirs(); File(dir, "mods/$name").writeBytes(bytes)
        if (projectId != null) ContentIndex.put(dir, IndexEntry(Platform.MODRINTH, projectId, "v", "0.9", "mods", name, FakeCurseForge.sha1(bytes), title))
    }

    @Test fun dependencyInstalledFromModrinthIsNotAddedAgain() = withKey {
        val dir = tmp.newFolder("dup1")
        present(dir, "fabric-api-mr.jar", "fabric-api", "Fabric API", "P7dR8mSH")
        val installer = ContentInstaller(sources)
        val plan = installer.plan(target(dir), cf.summary(238222))
        assertEquals(listOf("238222"), plan.items.map { it.projectId }); assertTrue(plan.missing.isEmpty())
        installer.install(plan)
        assertEquals(listOf("fabric-api-mr.jar", "jei-2.jar"), mods(dir))
    }

    @Test fun sameModFromModrinthIsReplacedNotDoubled() = withKey {
        val dir = tmp.newFolder("dup2")
        present(dir, "jei-modrinth.jar", "jei", "Just Enough Items", "u6dRKJwZ")
        val installer = ContentInstaller(sources)
        val plan = installer.plan(target(dir), cf.summary(238222))
        assertEquals(listOf("jei-modrinth.jar"), plan.duplicates.map { it.fileName }); assertEquals(Platform.MODRINTH, plan.duplicates.single().platform)
        assertFalse("the player is asked first", plan.simple)
        installer.install(plan)
        assertEquals(listOf("fabric-api-1.jar", "jei-2.jar"), mods(dir))
        assertEquals(setOf(Platform.CURSEFORGE), ContentIndex.read(dir).map { it.platform }.toSet())
    }

    @Test fun copyUnderAnotherNameIsTurnedOffByModId() = withKey {
        val dir = tmp.newFolder("dup3")
        present(dir, "renamed.jar", "jei", "Recipe Viewer", null)
        val installer = ContentInstaller(sources)
        val plan = installer.plan(target(dir), cf.summary(238222).copy(slug = "other"))
        assertTrue(plan.duplicates.isEmpty() || plan.duplicates.single().fileName == "renamed.jar")
        installer.install(plan.copy(duplicates = emptyList())).let { r -> assertTrue("${r.notes}", r.notes.any { "renamed.jar" in it }) }
        assertEquals(listOf("fabric-api-1.jar", "jei-2.jar", "renamed.jar.disabled"), mods(dir))
    }

    @Test fun blockedFileIsLeftToThePlayerAndImportedByHash() = withKey {
        val dir = tmp.newFolder("blocked")
        val installer = ContentInstaller(sources)
        val plan = installer.plan(target(dir), cf.summary(500001))
        assertTrue(plan.items.single().blocked)
        val waiting = installer.install(plan).blocked.single()
        assertEquals("https://www.curseforge.com/minecraft/mc-mods/closed-mod/files/9201", waiting.pageUrl)
        assertTrue("nothing was downloaded around the author's choice", cf.hits.none { it.path.startsWith("/edge") || it.path.startsWith("/cdn") })
        assertTrue(mods(dir).isEmpty()); assertEquals(listOf(waiting), ManualDownloads.list(dir))

        val wrong = tmp.newFile("closed-1.jar").apply { writeText("something else") }
        assertTrue(ManualDownloads.import(dir, wrong, "closed-1.jar") is ManualDownloads.Result.Different)
        assertEquals(ManualDownloads.Result.Unknown, ManualDownloads.import(dir, wrong, "holiday.jpg"))
        assertTrue(mods(dir).isEmpty())
        // Browsers rename a second download; the content decides.
        val right = tmp.newFile("closed-1 (1).jar").apply { writeBytes(cf.file(9201).bytes) }
        assertTrue(ManualDownloads.import(dir, right, "closed-1 (1).jar") is ManualDownloads.Result.Added)
        assertEquals(listOf("closed-1.jar"), mods(dir)); assertTrue(ManualDownloads.list(dir).isEmpty())
        assertEquals("500001", ContentIndex.read(dir).single().projectId)
    }

    @Test fun worldsAndPacksGoToTheirFolders() = withKey {
        val dir = tmp.newFolder("types")
        val installer = ContentInstaller(sources)
        for ((id, type, world) in listOf(Triple(700001L, ProjectType.WORLD, null), Triple(700002L, ProjectType.RESOURCE_PACK, null), Triple(700003L, ProjectType.SHADER, null), Triple(700004L, ProjectType.DATAPACK, "Mock World")))
            installer.install(installer.plan(target(dir, type, world), cf.summary(id)))
        assertEquals(listOf("Mock World"), InstanceFiles.worlds(dir).map { it.folder.name })
        assertTrue(File(dir, "resourcepacks/textures.zip").isFile); assertTrue(File(dir, "shaderpacks/shaders.zip").isFile)
        assertTrue(File(dir, "saves/Mock World/datapacks/data.zip").isFile)
        // A second install of a world never writes over the first.
        installer.install(installer.plan(target(dir, ProjectType.WORLD), cf.summary(700001)))
        assertEquals(setOf("Mock World", "Mock World (2)"), InstanceFiles.worlds(dir).map { it.folder.name }.toSet())
    }

    @Test fun updatesComeFromTheSourceOfEachMod() = withKey {
        val dir = tmp.newFolder("updates")
        val installer = ContentInstaller(sources)
        installer.install(installer.plan(target(dir), cf.summary(238222), source.version("238222", "9101")))
        val checker = UpdateChecker(sources) // asking Modrinth would fail the test
        var unchecked = 0
        val u = checker.check(dir, "1.20.1", listOf("fabric"), listOf(ContentKind.MODS), onUnchecked = { unchecked = it }).single()
        assertEquals("9102", u.version.id); assertEquals(Platform.CURSEFORGE, u.platform); assertEquals(0, unchecked)
        checker.apply(dir, listOf(u))
        assertEquals(listOf("fabric-api-1.jar", "jei-2.jar"), mods(dir))
        keys.remove()
        assertTrue(checker.check(dir, "1.20.1", listOf("fabric"), listOf(ContentKind.MODS), onUnchecked = { unchecked = it }).isEmpty())
        assertEquals("the player is told, instead of \"up to date\"", 2, unchecked)
    }

    // Downloads ----------------------------------------------------------------------------------

    /** Better MC lists sizes that are a few bytes off for files whose SHA-1 is right (D-123). */
    @Test fun rightFileWithAWrongListedSizeIsAccepted() = run {
        MockWebServer().use { s ->
            s.start()
            val body = "exactly the right file"
            s.enqueue(MockResponse.Builder().body(body).build())
            val out = File(tmp.root, "balm.jar")
            Http.download(listOf(s.url("/balm.jar").toString()), out, FakeCurseForge.sha1(body.toByteArray()), body.length - 1L)
            assertEquals(body, out.readText())
            s.enqueue(MockResponse.Builder().code(404).build())
        }
    }

    @Test fun wrongFileIsStillRefused() = run {
        MockWebServer().use { s ->
            s.start()
            repeat(3) { s.enqueue(MockResponse.Builder().body("another file").build()) }
            val out = File(tmp.root, "x.jar")
            assertTrue(failure { Http.download(listOf(s.url("/x.jar").toString()), out, FakeCurseForge.sha1("wanted".toByteArray()), 12) }.message!!.contains("SHA-1 mismatch"))
            assertFalse(out.exists())
        }
    }

    @Test fun emptyAnswerIsNotCalledASizeMismatch() = run {
        MockWebServer().use { s ->
            s.start()
            repeat(3) { s.enqueue(MockResponse.Builder().body("").build()) }
            val m = failure { Http.download(listOf(s.url("/x.jar").toString()), File(tmp.root, "y.jar"), null, 12) }.message!!
            assertTrue(m, m.contains("empty file")); assertFalse(m, m.contains("Size mismatch"))
        }
    }

    // ------------------------------------------------ files a pack couldn't include (Missing Mods Checker)

    private fun packList(dir: File) {
        File(dir, "config").mkdirs()
        File(dir, "mods").mkdirs()
        File(dir, "config/missing_mods_checker.json").writeText("""[
            {"displayName":"JEI","pattern":"jei-1.jar","url":"https://www.curseforge.com/minecraft/mc-mods/jei/download/9101","destination":"mods"},
            {"displayName":"Closed Mod","pattern":"closed-1.jar","url":"https://www.curseforge.com/minecraft/mc-mods/closed-mod/download/9201","destination":"mods"},
            {"displayName":"Mock Textures","pattern":"Textures [1.20.1].zip","url":"https://www.curseforge.com/minecraft/texture-packs/mock-textures/download/9601","destination":"resourcepacks"},
            {"displayName":"Here","pattern":"here-.*\\.jar","url":"https://www.curseforge.com/minecraft/mc-mods/here/download/1","destination":"mods"},
            {"displayName":"Outside","pattern":"evil.jar","url":"https://www.curseforge.com/minecraft/mc-mods/evil/download/2","destination":"../../evil"}
        ]""")
        File(dir, "mods/here-2.jar").writeText("x")
    }

    @Test fun packFilesWithoutAKeyWaitForThePlayer() = run {
        val dir = tmp.newFolder(); packList(dir)
        val files = dev.verdant.core.content.modpack.PackFiles(sources)
        val waiting = files.note(dir)
        assertEquals(listOf("JEI", "Closed Mod", "Mock Textures"), waiting.map { it.title })
        assertEquals("https://www.curseforge.com/minecraft/mc-mods/jei/files/9101", waiting.first().pageUrl)
        assertFalse(files.canFetch(waiting))
        assertEquals(CurseForgeAuth.KEY_PROBLEM, failure { files.fetch(dir) }.message)
        assertEquals("asking twice lists each file once", 3, files.note(dir).size)
    }

    @Test fun packFilesComeWithTheKeyExceptBlockedOnes() = withKey {
        val dir = tmp.newFolder(); packList(dir)
        val files = dev.verdant.core.content.modpack.PackFiles(sources)
        assertTrue(files.canFetch(files.note(dir)))
        assertEquals(2, files.fetch(dir))
        assertEquals(listOf("here-2.jar", "jei-1.jar"), mods(dir))
        assertTrue("saved under the name the pack looks for", File(dir, "resourcepacks/Textures [1.20.1].zip").isFile)
        val left = files.note(dir)
        assertEquals(listOf("closed-1.jar"), left.map { it.fileName })
        assertFalse("nothing more to ask CurseForge for", files.canFetch(left))
        assertTrue("the blocked file was not requested", cf.hits.none { "9201/" in it.path && !it.path.startsWith("/v1") })
        assertEquals("238222", ContentIndex.find(dir, "mods", "jei-1.jar")?.projectId)
        val picked = File(tmp.root, "closed-1 (1).jar").apply { writeBytes(cf.file(9201).bytes) }
        assertTrue(ManualDownloads.import(dir, picked, picked.name) is ManualDownloads.Result.Added)
        assertTrue(dev.verdant.core.content.modpack.PackFiles.missing(dir).isEmpty())
    }
}
