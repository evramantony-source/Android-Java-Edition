package dev.verdant.core.content

import dev.verdant.core.install.LenientJson
import dev.verdant.core.net.Mirrors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** Modrinth API v2 (https://docs.modrinth.com/api). No key needed. */
class ModrinthSource(private val base: String = API) : ContentSource {
    override val platform = Platform.MODRINTH

    private suspend fun get(path: String): String = apiCall(Mirrors.urlsFor(base + path), "Modrinth")
    private fun jsonList(values: List<String>) = enc(buildJsonArray { values.forEach { add(JsonPrimitive(it)) } }.toString())

    override suspend fun search(q: SearchQuery): SearchPage = withContext(Dispatchers.IO) {
        val body = get("/search?" + searchParams(q))
        parseSearch(body, q.offset)
    }

    override suspend fun project(id: String): Project = withContext(Dispatchers.IO) {
        val o = LenientJson.parseToJsonElement(get("/project/${enc(id)}")).jsonObject
        val author = runCatching {
            val members = LenientJson.parseToJsonElement(get("/project/${enc(id)}/members")).jsonArray.mapNotNull { it.o }
            (members.firstOrNull { it.str("role") == "Owner" } ?: members.firstOrNull())?.obj("user")?.str("username")
        }.getOrNull().orEmpty()
        parseProject(o, author)
    }

    override suspend fun versions(projectId: String, gameVersion: String?, loaders: List<String>): List<ProjectVersion> = withContext(Dispatchers.IO) {
        val params = buildList {
            if (loaders.isNotEmpty()) add("loaders=" + jsonList(loaders))
            if (gameVersion != null) add("game_versions=" + jsonList(listOf(gameVersion)))
        }.joinToString("&")
        LenientJson.parseToJsonElement(get("/project/${enc(projectId)}/version" + if (params.isEmpty()) "" else "?$params"))
            .jsonArray.mapNotNull { it.o?.let(::parseVersion) }
    }

    override suspend fun version(projectId: String, versionId: String): ProjectVersion = withContext(Dispatchers.IO) {
        parseVersion(LenientJson.parseToJsonElement(get("/version/${enc(versionId)}")).jsonObject)
    }

    override suspend fun categories(type: ProjectType): List<Category> = withContext(Dispatchers.IO) {
        val want = if (type == ProjectType.DATAPACK) "mod" else type.modrinth
        LenientJson.parseToJsonElement(get("/tag/category")).jsonArray.mapNotNull { it.o }
            .filter { it.str("project_type") == want }
            .map { Category(it.str("name").orEmpty(), it.str("name").orEmpty().replace('-', ' ').replaceFirstChar(Char::titlecase), it.str("header")) }
    }

    override suspend fun projects(ids: List<String>): List<ProjectSummary> = withContext(Dispatchers.IO) {
        if (ids.isEmpty()) return@withContext emptyList()
        LenientJson.parseToJsonElement(get("/projects?ids=" + jsonList(ids.distinct()))).jsonArray.mapNotNull { it.o?.let { o -> parseProject(o, "").summary } }
    }

    /** POST /version_files/update: the newest version for each file hash. */
    override suspend fun latestByHash(sha1s: List<String>, loaders: List<String>, gameVersion: String): Map<String, ProjectVersion> = withContext(Dispatchers.IO) {
        sha1s.distinct().chunked(500).flatMap { chunk ->
            val body = kotlinx.serialization.json.buildJsonObject {
                put("hashes", buildJsonArray { chunk.forEach { add(JsonPrimitive(it)) } })
                put("algorithm", JsonPrimitive("sha1"))
                if (loaders.isNotEmpty()) put("loaders", buildJsonArray { loaders.forEach { add(JsonPrimitive(it)) } })
                put("game_versions", buildJsonArray { add(JsonPrimitive(gameVersion)) })
            }.toString()
            LenientJson.parseToJsonElement(apiCall(Mirrors.urlsFor("$base/version_files/update"), "Modrinth", postJson = body)).jsonObject
                .mapNotNull { (hash, v) -> v.o?.let { hash.lowercase() to parseVersion(it) } }
        }.toMap()
    }

    companion object {
        const val API = "https://api.modrinth.com/v2"

        internal val ProjectType.modrinth get() = when (this) {
            ProjectType.MOD -> "mod"
            ProjectType.MODPACK -> "modpack"
            ProjectType.RESOURCE_PACK -> "resourcepack"
            ProjectType.SHADER -> "shader"
            ProjectType.DATAPACK -> "datapack"
            ProjectType.WORLD -> "world" // Modrinth has none; see types()
        }

        private fun typeOf(s: String?) = when (s) {
            "modpack" -> ProjectType.MODPACK
            "resourcepack" -> ProjectType.RESOURCE_PACK
            "shader" -> ProjectType.SHADER
            "datapack" -> ProjectType.DATAPACK
            else -> ProjectType.MOD
        }

        /** Query string for /search. Values inside one facet list are OR-ed, the lists are AND-ed. */
        fun searchParams(q: SearchQuery): String {
            val facets = buildJsonArray {
                add(buildJsonArray { add(JsonPrimitive("project_type:${q.type.modrinth}")) })
                q.gameVersion?.let { v -> add(buildJsonArray { add(JsonPrimitive("versions:$v")) }) }
                if (q.loaders.isNotEmpty()) add(buildJsonArray { q.loaders.forEach { add(JsonPrimitive("categories:$it")) } })
                q.categories.forEach { c -> add(buildJsonArray { add(JsonPrimitive("categories:$c")) }) }
            }
            val index = when (q.sort) {
                SortOrder.RELEVANCE -> "relevance"
                SortOrder.DOWNLOADS -> "downloads"
                SortOrder.FOLLOWS -> "follows"
                SortOrder.NEWEST -> "newest"
                SortOrder.UPDATED -> "updated"
            }
            return buildList {
                if (q.text.isNotBlank()) add("query=" + enc(q.text.trim()))
                add("facets=" + enc(facets.toString()))
                add("index=$index")
                add("offset=${q.offset.coerceAtLeast(0)}")
                add("limit=${q.limit.coerceIn(1, 100)}")
            }.joinToString("&")
        }

        fun parseSearch(body: String, offset: Int): SearchPage {
            val o = LenientJson.parseToJsonElement(body).jsonObject
            val hits = o.arr("hits").mapNotNull { it.o }.map { h ->
                ProjectSummary(
                    platform = Platform.MODRINTH,
                    id = h.str("project_id").orEmpty(),
                    slug = h.str("slug").orEmpty(),
                    type = typeOf(h.str("project_type")),
                    title = h.str("title").orEmpty(),
                    description = h.str("description").orEmpty(),
                    author = h.str("author").orEmpty(),
                    iconUrl = h.str("icon_url")?.takeIf { it.isNotBlank() },
                    downloads = h.long("downloads"),
                    follows = h.long("follows"),
                    categories = h.strings("display_categories").ifEmpty { h.strings("categories") },
                    updated = parseTime(h.str("date_modified")),
                )
            }
            return SearchPage(hits, o.long("offset").toInt().takeIf { it > 0 } ?: offset, o.long("total_hits").toInt())
        }

        fun parseProject(o: JsonObject, author: String): Project {
            val type = typeOf(o.str("project_type"))
            val summary = ProjectSummary(
                platform = Platform.MODRINTH,
                id = o.str("id").orEmpty(),
                slug = o.str("slug").orEmpty(),
                type = type,
                title = o.str("title").orEmpty(),
                description = o.str("description").orEmpty(),
                author = author,
                iconUrl = o.str("icon_url")?.takeIf { it.isNotBlank() },
                downloads = o.long("downloads"),
                follows = o.long("followers"),
                categories = o.strings("categories"),
                updated = parseTime(o.str("updated")),
            )
            val links = buildList {
                o.str("source_url")?.let { add(ProjectLink("Source", it)) }
                o.str("issues_url")?.let { add(ProjectLink("Issues", it)) }
                o.str("wiki_url")?.let { add(ProjectLink("Wiki", it)) }
                o.str("discord_url")?.let { add(ProjectLink("Discord", it)) }
                o.arr("donation_urls").mapNotNull { it.o }.forEach { d -> d.str("url")?.let { add(ProjectLink(d.str("platform") ?: "Donate", it)) } }
            }.filter { it.url.startsWith("https://") || it.url.startsWith("http://") }
            val gallery = o.arr("gallery").mapNotNull { it.o }
                .sortedWith(compareByDescending<JsonObject> { it.bool("featured") == true }.thenBy { it.long("ordering") })
                .mapNotNull { g -> g.str("url")?.let { GalleryImage(it, g.str("title")) } }
            return Project(
                summary = summary,
                body = o.str("body").orEmpty(),
                bodyIsHtml = false,
                gallery = gallery,
                links = links,
                license = o.obj("license")?.let { it.str("name")?.takeIf { n -> n.isNotBlank() } ?: it.str("id") },
                gameVersions = o.strings("game_versions"),
                loaders = o.strings("loaders"),
                pageUrl = "https://modrinth.com/${type.modrinth}/${summary.slug.ifEmpty { summary.id }}",
            )
        }

        fun parseVersion(o: JsonObject): ProjectVersion = ProjectVersion(
            platform = Platform.MODRINTH,
            id = o.str("id").orEmpty(),
            projectId = o.str("project_id").orEmpty(),
            name = o.str("name").orEmpty(),
            versionNumber = o.str("version_number").orEmpty(),
            gameVersions = o.strings("game_versions"),
            loaders = o.strings("loaders"),
            releaseType = when (o.str("version_type")) { "beta" -> ReleaseType.BETA; "alpha" -> ReleaseType.ALPHA; else -> ReleaseType.RELEASE },
            published = parseTime(o.str("date_published")),
            downloads = o.long("downloads"),
            files = o.arr("files").mapNotNull { it.o }.map { f ->
                VersionFile(
                    url = f.str("url"),
                    fileName = f.str("filename").orEmpty(),
                    sha1 = f.obj("hashes")?.str("sha1"),
                    size = f.long("size"),
                    primary = f.bool("primary") == true,
                )
            },
            dependencies = o.arr("dependencies").mapNotNull { it.o }.map { d ->
                Dependency(
                    projectId = d.str("project_id"),
                    versionId = d.str("version_id"),
                    type = when (d.str("dependency_type")) {
                        "required" -> DependencyType.REQUIRED
                        "incompatible" -> DependencyType.INCOMPATIBLE
                        "embedded" -> DependencyType.EMBEDDED
                        else -> DependencyType.OPTIONAL
                    },
                    fileName = d.str("file_name"),
                )
            },
            changelog = o.str("changelog"),
        )

    }
}
