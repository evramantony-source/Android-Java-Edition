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
 * CurseForge API v1 (https://docs.curseforge.com). Every call needs the player's own API key,
 * which the network layer adds (see [dev.verdant.core.net.CurseForgeAuth]); no mirror is used here,
 * because a mirror would have to be given the key. [base] is only changed by tests.
 */
class CurseForgeSource(@Volatile var base: String = API) : ContentSource {
    override val platform = Platform.CURSEFORGE

    private suspend fun get(path: String) = apiCall(listOf(base + path), "CurseForge")
    private suspend fun data(path: String) = LenientJson.parseToJsonElement(get(path)).jsonObject

    /** Asks CurseForge whether [key] works (null: the saved one), without saving it. Returns on success, throws [CurseForgeKeyProblem] if refused. */
    suspend fun testKey(key: String?) = withContext(Dispatchers.IO) {
        val clean = key?.let { dev.verdant.core.net.CurseForgeAuth.clean(it) ?: throw CurseForgeKeyProblem() }
        apiCall(listOf("$base/games/$GAME"), "CurseForge", clean?.let { mapOf(dev.verdant.core.net.CurseForgeAuth.HEADER to it) }.orEmpty())
        Unit
    }

    /** What CurseForge offers now, from its own list of sections; everything known if that list can't be read. */
    override suspend fun types(): Set<ProjectType> = withContext(Dispatchers.IO) {
        val ids = runCatching { data("/categories?gameId=$GAME&classesOnly=true").arr("data").mapNotNull { it.o?.long("id")?.toInt() }.toSet() }.getOrDefault(emptySet())
        ProjectType.entries.filter { it.classId in ids }.toSet().ifEmpty { ProjectType.entries.toSet() }
    }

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
            body = openLinks(body),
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
            pageUrl = links?.str("websiteUrl")?.takeIf { it.startsWith("https://") } ?: projectPage(summary.type, summary.slug, summary.id),
        )
    }

    override suspend fun versions(projectId: String, gameVersion: String?, loaders: List<String>): List<ProjectVersion> = withContext(Dispatchers.IO) {
        // The API takes one loader here; for several (Quilt also runs Fabric mods) the list is filtered below.
        val loaderParam = loaderIds(loaders).singleOrNull()
        val out = mutableListOf<ProjectVersion>()
        var index = 0
        while (index < 500) { // a few pages are plenty for picking a version
            val params = buildList {
                gameVersion?.let { add("gameVersion=" + enc(it)) }
                loaderParam?.let { add("modLoaderType=$it") }
                add("index=$index"); add("pageSize=50")
            }.joinToString("&")
            val o = data("/mods/${enc(projectId)}/files?$params")
            val page = o.arr("data").mapNotNull { it.o }
            out += page.filter { it.bool("isServerPack") != true && it.bool("isAvailable") != false }.map(::parseFile)
            val total = o.obj("pagination")?.long("totalCount") ?: 0
            index += 50
            if (page.isEmpty() || index >= total) break
        }
        // A file tagged for several loaders matches any of them. Untagged files (old ones) only count
        // when no tagged file fits.
        val wanted = if (loaderIds(loaders).isEmpty()) emptyList() else loaders
        val filtered = if (wanted.isEmpty()) out else out.filter { v -> v.loaders.any { it in wanted } }.ifEmpty { out.filter { it.loaders.isEmpty() } }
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
            LenientJson.parseToJsonElement(apiCall(listOf("$base/mods"), "CurseForge", postJson = body)).jsonObject
                .arr("data").mapNotNull { it.o?.let(::parseMod) }
        }
    }

    /** Files by id (modpack manifests list file ids), in batches. */
    suspend fun files(fileIds: List<Long>): List<ProjectVersion> = withContext(Dispatchers.IO) {
        fileIds.distinct().chunked(500).flatMap { chunk ->
            val body = buildJsonObject { put("fileIds", buildJsonArray { chunk.forEach { add(JsonPrimitive(it)) } }) }.toString()
            LenientJson.parseToJsonElement(apiCall(listOf("$base/mods/files"), "CurseForge", postJson = body)).jsonObject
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
            ProjectType.WORLD -> 17
        }

        fun typeOf(classId: Int) = when (classId) {
            4471 -> ProjectType.MODPACK
            12 -> ProjectType.RESOURCE_PACK
            6552 -> ProjectType.SHADER
            6945 -> ProjectType.DATAPACK
            17 -> ProjectType.WORLD
            else -> ProjectType.MOD
        }

        private val ProjectType.section get() = when (this) {
            ProjectType.MOD -> "mc-mods"
            ProjectType.MODPACK -> "modpacks"
            ProjectType.RESOURCE_PACK -> "texture-packs"
            ProjectType.SHADER -> "shaders"
            ProjectType.DATAPACK -> "data-packs"
            ProjectType.WORLD -> "worlds"
        }

        fun projectPage(type: ProjectType, slug: String, id: String): String =
            if (slug.isNotBlank()) "https://www.curseforge.com/minecraft/${type.section}/$slug" else "https://www.curseforge.com/projects/$id"

        /** The page of one file, where the player downloads it when its author blocks other apps. */
        fun filePage(type: ProjectType, slug: String, id: String, fileId: String): String =
            projectPage(type, slug, id) + if (slug.isNotBlank()) "/files/$fileId" else ""

        /** CurseForge ModLoaderType ids. Quilt also runs Fabric mods, and few mods there are tagged Quilt. */
        fun loaderIds(loaders: List<String>): List<Int> = loaders.flatMap {
            when (it) {
                "forge" -> listOf(1)
                "fabric" -> listOf(4)
                "quilt" -> listOf(5, 4)
                "neoforge" -> listOf(6)
                else -> emptyList()
            }
        }.distinct()

        private val LINKOUT = Regex("(href\\s*=\\s*[\"'])(?:https?://(?:www\\.)?curseforge\\.com)?/linkout\\?remoteUrl=([^\"'&]+)[^\"']*")

        /** CurseForge wraps links in descriptions as /linkout?remoteUrl=…, encoded twice; this puts the real address back. */
        fun openLinks(html: String): String = LINKOUT.replace(html) { m ->
            val url = runCatching { java.net.URLDecoder.decode(java.net.URLDecoder.decode(m.groupValues[2], "UTF-8"), "UTF-8") }.getOrNull()
            m.groupValues[1] + (url?.takeIf { it.startsWith("https://") || it.startsWith("http://") }?.replace("\"", "%22")?.replace("'", "%27") ?: "")
        }

        private fun loaderName(id: Int): String? = when (id) { 1 -> "forge"; 4 -> "fabric"; 5 -> "quilt"; 6 -> "neoforge"; else -> null }

        private fun loaderTag(id: Int): String? = when (id) { 1 -> "Forge"; 4 -> "Fabric"; 5 -> "Quilt"; 6 -> "NeoForge"; else -> null }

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
                // The list form works without a game version; the single modLoaderType doesn't.
                loaderIds(q.loaders).mapNotNull(::loaderTag).takeIf { it.isNotEmpty() }?.let { l -> add("modLoaderTypes=" + enc(l.joinToString(",", "[", "]") { "\"$it\"" })) }
                q.categories.take(10).let { c -> if (c.size == 1) add("categoryId=" + enc(c[0])) else if (c.size > 1) add("categoryIds=" + enc(c.joinToString(",", "[", "]"))) }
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
