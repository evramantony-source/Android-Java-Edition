package dev.verdant.core.content

import dev.verdant.core.install.LenientJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * CurseForge API v1 (https://docs.curseforge.com). Needs the key from the CURSEFORGE_API_KEY
 * build secret. The key is only ever sent to api.curseforge.com, so no mirror is used here.
 */
class CurseForgeSource(private val apiKey: String, private val base: String = API) : ContentSource {
    override val platform = Platform.CURSEFORGE

    private val headers get() = mapOf("x-api-key" to apiKey)
    private suspend fun get(path: String) = apiCall(listOf(base + path), "CurseForge", headers)
    private suspend fun data(path: String) = LenientJson.parseToJsonElement(get(path)).jsonObject

    override suspend fun search(q: SearchQuery): SearchPage = withContext(Dispatchers.IO) {
        val o = data("/mods/search?" + searchParams(q))
        val hits = o.arr("data").mapNotNull { it.o?.let(::parseMod) }
        val p = o.obj("pagination")
        SearchPage(hits, p?.long("index")?.toInt() ?: q.offset, (p?.long("totalCount") ?: 0L).coerceAtMost(MAX_RESULTS.toLong()).toInt())
    }

    override suspend fun project(id: String): Project = withContext(Dispatchers.IO) {
        val mod = data("/mods/${enc(id)}").obj("data") ?: throw ContentException("CurseForge returned no project.")
        val body = runCatching { data("/mods/${enc(id)}/description").str("data") }.getOrNull().orEmpty()
        val summary = parseMod(mod)
        val links = mod.obj("links")
        Project(
            summary = summary,
            body = body,
            bodyIsHtml = true,
            gallery = mod.arr("screenshots").mapNotNull { it.o }.mapNotNull { s -> s.str("url")?.let { GalleryImage(it, s.str("title")) } },
            links = buildList {
                links?.str("sourceUrl")?.let { add(ProjectLink("Source", it)) }
                links?.str("issuesUrl")?.let { add(ProjectLink("Issues", it)) }
                links?.str("wikiUrl")?.let { add(ProjectLink("Wiki", it)) }
            }.filter { it.url.startsWith("https://") || it.url.startsWith("http://") },
            license = null,
            gameVersions = mod.arr("latestFilesIndexes").mapNotNull { it.o?.str("gameVersion") }.distinct(),
            loaders = mod.arr("latestFilesIndexes").mapNotNull { it.o?.long("modLoader")?.toInt()?.let(::loaderName) }.distinct(),
            pageUrl = links?.str("websiteUrl") ?: "https://www.curseforge.com/minecraft",
        )
    }

    override suspend fun versions(projectId: String, gameVersion: String?, loaders: List<String>): List<ProjectVersion> = withContext(Dispatchers.IO) {
        val loaderParam = loaders.firstNotNullOfOrNull(::loaderId)
        val out = mutableListOf<ProjectVersion>()
        var index = 0
        while (index < 500) { // a few pages are plenty for picking a version
            val params = buildList {
                gameVersion?.let { add("gameVersion=" + enc(it)) }
                loaderParam?.let { add("modLoaderType=$it") }
                add("index=$index"); add("pageSize=50")
            }.joinToString("&")
            val o = data("/mods/${enc(projectId)}/files?$params")
            val page = o.arr("data").mapNotNull { it.o?.let(::parseFile) }
            out += page
            val total = o.obj("pagination")?.long("totalCount") ?: 0
            index += 50
            if (page.isEmpty() || index >= total) break
        }
        // A file tagged for several loaders matches any of them; drop files for other loaders.
        val filtered = if (loaders.isEmpty()) out else out.filter { v -> v.loaders.isEmpty() || v.loaders.any { it in loaders } }
        filtered.sortedByDescending { it.published }
    }

    override suspend fun version(projectId: String, versionId: String): ProjectVersion = withContext(Dispatchers.IO) {
        data("/mods/${enc(projectId)}/files/${enc(versionId)}").obj("data")?.let(::parseFile) ?: throw ContentException("CurseForge returned no file.")
    }

    override suspend fun categories(type: ProjectType): List<Category> = withContext(Dispatchers.IO) {
        data("/categories?gameId=$GAME&classId=${type.classId}").arr("data").mapNotNull { it.o }
            .filter { it.bool("isClass") != true }
            .map { Category(it.long("id").toString(), it.str("name").orEmpty(), null) }
            .sortedBy { it.name }
    }

    override suspend fun projects(ids: List<String>): List<ProjectSummary> = withContext(Dispatchers.IO) {
        val numbers = ids.mapNotNull { it.toLongOrNull() }.distinct()
        if (numbers.isEmpty()) return@withContext emptyList()
        numbers.chunked(500).flatMap { chunk ->
            val body = buildJsonObject { put("modIds", buildJsonArray { chunk.forEach { add(JsonPrimitive(it)) } }) }.toString()
            LenientJson.parseToJsonElement(apiCall(listOf("$base/mods"), "CurseForge", headers, body)).jsonObject
                .arr("data").mapNotNull { it.o?.let(::parseMod) }
        }
    }

    /** Files by id (modpack manifests list file ids), in batches. */
    suspend fun files(fileIds: List<Long>): List<ProjectVersion> = withContext(Dispatchers.IO) {
        fileIds.distinct().chunked(500).flatMap { chunk ->
            val body = buildJsonObject { put("fileIds", buildJsonArray { chunk.forEach { add(JsonPrimitive(it)) } }) }.toString()
            LenientJson.parseToJsonElement(apiCall(listOf("$base/mods/files"), "CurseForge", headers, body)).jsonObject
                .arr("data").mapNotNull { it.o?.let(::parseFile) }
        }
    }

    /** Finds a project by its page slug, the last part of its curseforge.com link. */
    suspend fun bySlug(slug: String, type: ProjectType?): ProjectSummary? = withContext(Dispatchers.IO) {
        val q = "gameId=$GAME&slug=${enc(slug)}" + (type?.let { "&classId=${it.classId}" } ?: "")
        val hits = data("/mods/search?$q").arr("data").mapNotNull { it.o?.let(::parseMod) }.filter { it.slug.equals(slug, ignoreCase = true) }
        hits.firstOrNull { it.type == (type ?: ProjectType.MOD) } ?: hits.firstOrNull()
    }

    companion object {
        const val API = "https://api.curseforge.com/v1"
        const val GAME = 432
        /** CurseForge refuses index + pageSize above 10 000. */
        const val MAX_RESULTS = 10_000

        val ProjectType.classId get() = when (this) {
            ProjectType.MOD -> 6
            ProjectType.MODPACK -> 4471
            ProjectType.RESOURCE_PACK -> 12
            ProjectType.SHADER -> 6552
            ProjectType.DATAPACK -> 6945
        }

        private fun typeOf(classId: Int) = when (classId) {
            4471 -> ProjectType.MODPACK
            12 -> ProjectType.RESOURCE_PACK
            6552 -> ProjectType.SHADER
            6945 -> ProjectType.DATAPACK
            else -> ProjectType.MOD
        }

        /** CurseForge ModLoaderType ids. Quilt maps to Fabric: nearly all Quilt-ready mods there are tagged Fabric. */
        fun loaderId(name: String): Int? = when (name) {
            "forge" -> 1
            "fabric", "quilt" -> 4
            "neoforge" -> 6
            else -> null
        }

        private fun loaderName(id: Int): String? = when (id) { 1 -> "forge"; 4 -> "fabric"; 5 -> "quilt"; 6 -> "neoforge"; else -> null }

        private val LOADER_TAGS = mapOf("forge" to "forge", "fabric" to "fabric", "quilt" to "quilt", "neoforge" to "neoforge")

        fun searchParams(q: SearchQuery): String {
            val size = q.limit.coerceIn(1, 50)
            val index = q.offset.coerceIn(0, MAX_RESULTS - size)
            val sort = when (q.sort) {
                SortOrder.RELEVANCE -> if (q.text.isBlank()) 2 else null // popularity when browsing; CurseForge's own ranking when searching
                SortOrder.DOWNLOADS -> 6
                SortOrder.FOLLOWS -> 12
                SortOrder.NEWEST -> 11
                SortOrder.UPDATED -> 3
            }
            return buildList {
                add("gameId=$GAME"); add("classId=${q.type.classId}")
                if (q.text.isNotBlank()) add("searchFilter=" + enc(q.text.trim()))
                q.gameVersion?.let { add("gameVersion=" + enc(it)) }
                q.loaders.firstNotNullOfOrNull(::loaderId)?.let { add("modLoaderType=$it") }
                q.categories.firstOrNull()?.let { add("categoryId=" + enc(it)) }
                sort?.let { add("sortField=$it"); add("sortOrder=desc") }
                add("index=$index"); add("pageSize=$size")
            }.joinToString("&")
        }

        fun parseMod(m: JsonObject) = ProjectSummary(
            platform = Platform.CURSEFORGE,
            id = m.long("id").toString(),
            slug = m.str("slug").orEmpty(),
            type = typeOf(m.long("classId").toInt()),
            title = m.str("name").orEmpty(),
            description = m.str("summary").orEmpty(),
            author = m.arr("authors").firstOrNull()?.o?.str("name").orEmpty(),
            iconUrl = m.obj("logo")?.let { it.str("thumbnailUrl") ?: it.str("url") }?.takeIf { it.isNotBlank() },
            downloads = m.long("downloadCount"),
            follows = m.long("thumbsUpCount"),
            categories = m.arr("categories").mapNotNull { it.o?.str("name") },
            updated = parseTime(m.str("dateModified")),
        )

        fun parseFile(f: JsonObject): ProjectVersion {
            val tags = f.strings("gameVersions")
            return ProjectVersion(
                platform = Platform.CURSEFORGE,
                id = f.long("id").toString(),
                projectId = f.long("modId").toString(),
                name = f.str("displayName").orEmpty(),
                versionNumber = f.str("displayName").orEmpty(),
                gameVersions = tags.filter { it.firstOrNull()?.isDigit() == true },
                loaders = tags.mapNotNull { LOADER_TAGS[it.lowercase()] },
                releaseType = when (f.long("releaseType").toInt()) { 2 -> ReleaseType.BETA; 3 -> ReleaseType.ALPHA; else -> ReleaseType.RELEASE },
                published = parseTime(f.str("fileDate")),
                downloads = f.long("downloadCount"),
                files = listOf(
                    VersionFile(
                        url = f.str("downloadUrl")?.takeIf { it.isNotBlank() },
                        fileName = f.str("fileName").orEmpty(),
                        sha1 = f.arr("hashes").mapNotNull { it.o }.firstOrNull { it.long("algo") == 1L }?.str("value"),
                        size = f.long("fileLength"),
                        primary = true,
                    )
                ),
                dependencies = f.arr("dependencies").mapNotNull { it.o }.map { d ->
                    Dependency(
                        projectId = d.long("modId").toString(),
                        versionId = null,
                        type = when (d.long("relationType").toInt()) {
                            3 -> DependencyType.REQUIRED
                            5 -> DependencyType.INCOMPATIBLE
                            1, 6 -> DependencyType.EMBEDDED
                            else -> DependencyType.OPTIONAL
                        },
                    )
                },
            )
        }
    }
}
