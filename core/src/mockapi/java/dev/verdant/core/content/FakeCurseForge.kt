package dev.verdant.core.content

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okhttp3.HttpUrl
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * A small CurseForge for tests (unit tests and the emulator check), so CI needs no key: the API
 * under /v1, downloads under /edge that redirect to /cdn like the real ones. Everything under
 * /v1 and /edge answers 403 with an empty body without [KEY], as api.curseforge.com does.
 *
 * "127.0.0.1" stands for CurseForge's hosts and "localhost" for any other site.
 */
class FakeCurseForge {
    data class Hit(val host: String, val path: String, val key: String?)
    class FakeFile(
        val id: Long, val name: String, val bytes: ByteArray, val versions: List<String>, val blocked: Boolean = false,
        val requires: List<Long> = emptyList(), val date: String = "2024-05-01T00:00:00Z", val display: String = name,
        /** The download redirects to another site instead of CurseForge's own. */
        val elsewhere: Boolean = false,
    )
    class FakeProject(val id: Long, val classId: Int, val slug: String, val name: String, val files: List<FakeFile>, val categories: List<Pair<Int, String>> = emptyList())

    val hits = CopyOnWriteArrayList<Hit>()
    private val server = MockWebServer()
    val projects = listOf(
        FakeProject(306612, 6, "fabric-api", "Fabric API", listOf(FakeFile(9001, "fabric-api-1.jar", modJar("fabric-api", "Fabric API", "1.0.0"), listOf("1.20.1", "Fabric")))),
        FakeProject(
            238222, 6, "jei", "Just Enough Items (JEI)",
            listOf(
                FakeFile(9102, "jei-2.jar", modJar("jei", "Just Enough Items", "2.0.0"), listOf("1.20.1", "Fabric"), requires = listOf(306612), date = "2024-06-01T00:00:00Z", display = "JEI 2.0"),
                FakeFile(9101, "jei-1.jar", modJar("jei", "Just Enough Items", "1.0.0"), listOf("1.20.1", "Fabric"), requires = listOf(306612), display = "JEI 1.0"),
                FakeFile(9103, "jei-forge.jar", modJar("jei", "Just Enough Items", "3.0.0"), listOf("1.20.1", "Forge"), date = "2024-07-01T00:00:00Z"),
            ),
            listOf(420 to "Storage"),
        ),
        FakeProject(500001, 6, "closed-mod", "Closed Mod", listOf(FakeFile(9201, "closed-1.jar", modJar("closed", "Closed Mod", "1.0.0"), listOf("1.20.1", "Fabric"), blocked = true))),
        FakeProject(500002, 6, "far-mod", "Far Mod", listOf(FakeFile(9301, "far-1.jar", modJar("farmod", "Far Mod", "1.0.0"), listOf("1.20.1", "Fabric"), elsewhere = true))),
        FakeProject(
            600001, 4471, "mock-pack", "Mock Pack",
            listOf(FakeFile(9401, "mock-pack-1.zip", pack(listOf(306612L to 9001L, 238222L to 9102L, 500001L to 9201L)), listOf("1.20.1", "Fabric"))),
        ),
        FakeProject(700001, 17, "mock-world", "Mock World", listOf(FakeFile(9501, "mock-world.zip", zip("maps/Mock World/level.dat" to byteArrayOf(1, 2, 3), "maps/Mock World/region/r.0.0.mca" to ByteArray(10)), listOf("1.20.1")))),
        FakeProject(700002, 12, "mock-textures", "Mock Textures", listOf(FakeFile(9601, "textures.zip", zip("pack.mcmeta" to "{}".toByteArray()), listOf("1.20.1")))),
        FakeProject(700003, 6552, "mock-shaders", "Mock Shaders", listOf(FakeFile(9701, "shaders.zip", zip("shaders/final.fsh" to ByteArray(4)), listOf("1.20.1")))),
        FakeProject(700004, 6945, "mock-data", "Mock Data", listOf(FakeFile(9801, "data.zip", zip("pack.mcmeta" to "{}".toByteArray()), listOf("1.20.1")))),
    )

    fun start(): FakeCurseForge {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = runCatching { answer(request) }.getOrElse { reply(500, it.toString().toByteArray()) }
        }
        server.start()
        return this
    }

    fun close() = server.close()

    private val port get() = server.port
    /** For CurseForgeSource.base. */
    val base: String get() = "http://$HOST:$port/v1"
    /** For CurseForgeAuth.isHost. */
    val isHost: (HttpUrl) -> Boolean = { it.host == HOST && it.port == port }

    fun file(id: Long): FakeFile = projects.flatMap { it.files }.first { it.id == id }
    fun summary(id: Long): ProjectSummary = CurseForgeSource.parseMod(mod(projects.first { it.id == id }))

    private fun answer(r: RecordedRequest): MockResponse {
        val path = r.url.encodedPath
        val key = r.headers["x-api-key"]
        val host = r.headers["Host"].orEmpty().substringBefore(':')
        hits += Hit(host, path, key)
        val part = path.trim('/').split('/')
        if (part[0] == "cdn") return reply(200, file(part[1].toLong()).bytes)
        if (key != KEY) return reply(403, ByteArray(0))
        if (part[0] == "edge") {
            val f = file(part[1].toLong())
            return MockResponse.Builder().code(302).addHeader("Location", "http://${if (f.elsewhere) "localhost" else HOST}:$port/cdn/${f.id}/${f.name}").build()
        }
        fun q(name: String) = r.url.queryParameter(name)
        val p = part.drop(1)
        fun ids(field: String) = Json.parseToJsonElement(r.body!!.utf8()).jsonObject.getValue(field).jsonArray.map { it.jsonPrimitive.long }
        return when {
            p == listOf("games", "432") -> data(buildJsonObject { put("id", 432); put("name", "Minecraft") })
            p == listOf("categories") && q("classesOnly") == "true" -> data(buildJsonArray { projects.map { it.classId }.distinct().forEach { c -> add(buildJsonObject { put("id", c); put("isClass", true) }) } })
            p == listOf("categories") -> data(buildJsonArray { add(buildJsonObject { put("id", 420); put("name", "Storage"); put("classId", 6); put("isClass", false) }) })
            p == listOf("mods", "search") -> {
                val found = projects.filter { m ->
                    (q("classId") == null || m.classId.toString() == q("classId")) &&
                        (q("searchFilter") == null || m.name.contains(q("searchFilter")!!, ignoreCase = true)) &&
                        (q("slug") == null || m.slug == q("slug")) &&
                        (q("categoryId") == null || m.categories.any { it.first.toString() == q("categoryId") }) &&
                        (q("gameVersion") == null || m.files.any { q("gameVersion")!! in it.versions })
                }
                json(buildJsonObject {
                    put("data", JsonArray(found.map(::mod)))
                    putJsonObject("pagination") { put("index", 0); put("pageSize", 20); put("resultCount", found.size); put("totalCount", found.size) }
                })
            }
            p == listOf("mods") -> ids("modIds").let { ids -> data(JsonArray(projects.filter { it.id in ids }.map(::mod))) }
            p == listOf("mods", "files") -> ids("fileIds").let { ids -> data(JsonArray(projects.flatMap { m -> m.files.filter { it.id in ids }.map { fileJson(m, it) } })) }
            p[0] == "mods" -> {
                val m = projects.firstOrNull { it.id.toString() == p[1] } ?: return reply(404, ByteArray(0))
                when {
                    p.size == 2 -> data(mod(m))
                    p[2] == "description" -> data(JsonPrimitive("""<h1>${m.name}</h1><p>About <a href="/linkout?remoteUrl=https%253a%252f%252fexample.com%252fwiki">the wiki</a>.</p>"""))
                    p.size == 3 -> json(buildJsonObject {
                        val files = m.files.filter { f -> (q("gameVersion") == null || q("gameVersion")!! in f.versions) && (q("modLoaderType") == null || LOADERS[q("modLoaderType")]!! in f.versions) }
                        put("data", JsonArray(files.map { fileJson(m, it) }))
                        putJsonObject("pagination") { put("totalCount", files.size) }
                    })
                    else -> m.files.firstOrNull { it.id.toString() == p[3] }?.let { data(fileJson(m, it)) } ?: reply(404, ByteArray(0))
                }
            }
            else -> reply(404, ByteArray(0))
        }
    }

    private fun mod(m: FakeProject): JsonObject = buildJsonObject {
        put("id", m.id); put("gameId", 432); put("classId", m.classId); put("slug", m.slug); put("name", m.name)
        put("summary", "${m.name}, from the test server"); put("downloadCount", 1_234_567); put("thumbsUpCount", 42)
        put("dateModified", "2024-06-01T00:00:00Z"); put("allowModDistribution", m.files.none { it.blocked })
        putJsonObject("links") { put("websiteUrl", CurseForgeSource.projectPage(CurseForgeSource.typeOf(m.classId), m.slug, m.id.toString())) }
        putJsonArray("authors") { add(buildJsonObject { put("name", "tester") }) }
        putJsonArray("screenshots") { add(buildJsonObject { put("url", "https://example.com/shot.png"); put("title", "Screenshot") }) }
        putJsonArray("categories") { m.categories.forEach { (id, n) -> add(buildJsonObject { put("id", id); put("name", n) }) } }
        putJsonArray("latestFilesIndexes") { m.files.forEach { f -> f.versions.filter { it[0].isDigit() }.forEach { v -> add(buildJsonObject { put("gameVersion", v); put("fileId", f.id) }) } } }
    }

    private fun fileJson(m: FakeProject, f: FakeFile): JsonObject = buildJsonObject {
        put("id", f.id); put("modId", m.id); put("isAvailable", true); put("displayName", f.display); put("fileName", f.name)
        put("releaseType", 1); put("fileDate", f.date); put("downloadCount", 10); put("fileLength", f.bytes.size)
        put("downloadUrl", if (f.blocked) null else "http://$HOST:$port/edge/${f.id}/${f.name}")
        putJsonArray("hashes") { add(hash(f)) }
        putJsonArray("gameVersions") { f.versions.forEach { add(it) } }
        putJsonArray("dependencies") { f.requires.forEach { d -> add(buildJsonObject { put("modId", d); put("relationType", 3) }) } }
    }

    private fun hash(f: FakeFile) = buildJsonObject { put("algo", 1); put("value", sha1(f.bytes)) }
    private fun data(e: kotlinx.serialization.json.JsonElement) = json(buildJsonObject { put("data", e) })
    private fun json(o: JsonObject) = MockResponse.Builder().addHeader("Content-Type", "application/json").body(o.toString()).build()
    private fun reply(code: Int, body: ByteArray) = MockResponse.Builder().code(code).body(Buffer().write(body)).build()

    companion object {
        const val HOST = "127.0.0.1"
        /** Shaped like a real key, and made up. */
        const val KEY = "\$2a\$10\$0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTU"
        private val LOADERS = mapOf("1" to "Forge", "4" to "Fabric", "5" to "Quilt", "6" to "NeoForge")

        fun sha1(b: ByteArray) = MessageDigest.getInstance("SHA-1").digest(b).joinToString("") { "%02x".format(it) }

        fun zip(vararg files: Pair<String, ByteArray>): ByteArray = ByteArrayOutputStream().also { out ->
            ZipOutputStream(out).use { z -> files.forEach { (n, b) -> z.putNextEntry(ZipEntry(n).apply { time = 0 }); z.write(b); z.closeEntry() } }
        }.toByteArray()

        fun modJar(id: String, name: String, version: String): ByteArray =
            zip("fabric.mod.json" to """{"schemaVersion":1,"id":"$id","version":"$version","name":"$name"}""".toByteArray())

        private fun pack(files: List<Pair<Long, Long>>): ByteArray = zip(
            "manifest.json" to buildJsonObject {
                putJsonObject("minecraft") { put("version", "1.20.1"); putJsonArray("modLoaders") { add(buildJsonObject { put("id", "fabric-0.16.0"); put("primary", true) }) } }
                put("manifestType", "minecraftModpack"); put("manifestVersion", 1); put("name", "Mock Pack"); put("version", "1"); put("overrides", "overrides")
                putJsonArray("files") { files.forEach { (p, f) -> add(buildJsonObject { put("projectID", p); put("fileID", f); put("required", true) }) } }
            }.toString().toByteArray(),
            "overrides/config/mock.txt" to "from the pack".toByteArray(),
        )
    }
}
