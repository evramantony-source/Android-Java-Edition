package dev.verdant.core.content

import dev.verdant.core.model.LoaderType
import kotlinx.serialization.Serializable

/** Where content comes from. CurseForge needs the player's own API key (Settings > CurseForge). */
@Serializable
enum class Platform(val display: String) { MODRINTH("Modrinth"), CURSEFORGE("CurseForge") }

/** Kinds of project the Browse page lists. */
@Serializable
enum class ProjectType { MOD, MODPACK, RESOURCE_PACK, SHADER, DATAPACK, WORLD }

enum class SortOrder { RELEVANCE, DOWNLOADS, FOLLOWS, NEWEST, UPDATED }

enum class ReleaseType { RELEASE, BETA, ALPHA }

enum class DependencyType { REQUIRED, OPTIONAL, INCOMPATIBLE, EMBEDDED }

/**
 * A search. [loaders] use Modrinth's loader names ("fabric", "quilt", "forge", "neoforge",
 * "legacy-fabric", "iris", "optifine"…); each source translates them.
 */
data class SearchQuery(
    val text: String = "",
    val type: ProjectType = ProjectType.MOD,
    val gameVersion: String? = null,
    val loaders: List<String> = emptyList(),
    val categories: List<String> = emptyList(),
    val sort: SortOrder = SortOrder.RELEVANCE,
    val offset: Int = 0,
    val limit: Int = 20,
)

data class SearchPage(val hits: List<ProjectSummary>, val offset: Int, val total: Int)

data class ProjectSummary(
    val platform: Platform,
    val id: String,
    val slug: String,
    val type: ProjectType,
    val title: String,
    val description: String,
    val author: String,
    val iconUrl: String?,
    val downloads: Long,
    val follows: Long,
    val categories: List<String>,
    /** Epoch millis of the last update, 0 if unknown. */
    val updated: Long,
)

data class Project(
    val summary: ProjectSummary,
    /** Markdown (Modrinth) or HTML (CurseForge), see [bodyIsHtml]. */
    val body: String,
    val bodyIsHtml: Boolean,
    val gallery: List<GalleryImage>,
    val links: List<ProjectLink>,
    val license: String?,
    val gameVersions: List<String>,
    val loaders: List<String>,
    val pageUrl: String,
)

data class GalleryImage(val url: String, val title: String?)
data class ProjectLink(val label: String, val url: String)

data class ProjectVersion(
    val platform: Platform,
    val id: String,
    val projectId: String,
    val name: String,
    val versionNumber: String,
    val gameVersions: List<String>,
    val loaders: List<String>,
    val releaseType: ReleaseType,
    val published: Long,
    val downloads: Long,
    val files: List<VersionFile>,
    val dependencies: List<Dependency>,
    val changelog: String? = null,
) {
    val primaryFile: VersionFile? get() = files.firstOrNull { it.primary } ?: files.firstOrNull()
}

/** [url] is null when a CurseForge author doesn't allow downloads from other apps. */
data class VersionFile(val url: String?, val fileName: String, val sha1: String?, val size: Long, val primary: Boolean)

data class Dependency(val projectId: String?, val versionId: String?, val type: DependencyType, val fileName: String? = null)

data class Category(val id: String, val name: String, val header: String?)

/** A content error the UI shows as is, with an optional fix. */
open class ContentException(message: String, val fix: String? = null, cause: Throwable? = null) : Exception(message, cause)

/** No CurseForge key is saved, or CurseForge doesn't accept it; the UI offers the key settings. */
class CurseForgeKeyProblem : ContentException(dev.verdant.core.net.CurseForgeAuth.KEY_PROBLEM, dev.verdant.core.net.CurseForgeAuth.KEY_FIX)

/** The platform answered 404: the project, version or file doesn't exist (any more). */
class NotFoundException(message: String) : ContentException(message)

interface ContentSource {
    val platform: Platform
    suspend fun search(q: SearchQuery): SearchPage
    suspend fun project(id: String): Project
    /** Newest first. Empty [loaders] / null [gameVersion] mean "any". */
    suspend fun versions(projectId: String, gameVersion: String?, loaders: List<String>): List<ProjectVersion>
    suspend fun version(projectId: String, versionId: String): ProjectVersion
    suspend fun categories(type: ProjectType): List<Category>
    /** The kinds of project this platform offers. */
    suspend fun types(): Set<ProjectType> = ProjectType.entries.toSet() - ProjectType.WORLD
    /** Several projects at once, for dependency names. Unknown ids are left out. */
    suspend fun projects(ids: List<String>): List<ProjectSummary>

    /**
     * For each file SHA-1 the platform knows, the newest version of that project for [loaders]
     * (empty = any) and [gameVersion]. Sources without hash lookup return nothing.
     */
    suspend fun latestByHash(sha1s: List<String>, loaders: List<String>, gameVersion: String): Map<String, ProjectVersion> = emptyMap()
}

/** Loader names (Modrinth spelling) whose mods run on an instance with this loader. */
fun LoaderType.contentLoaders(mcVersion: String): List<String> = when (this) {
    LoaderType.FABRIC -> listOf("fabric")
    // Quilt runs Fabric mods.
    LoaderType.QUILT -> listOf("quilt", "fabric")
    LoaderType.FORGE -> listOf("forge")
    // NeoForge for 1.20.1 is a Forge fork and runs Forge mods.
    LoaderType.NEOFORGE -> if (mcVersion == "1.20.1") listOf("neoforge", "forge") else listOf("neoforge")
    LoaderType.LEGACY_FABRIC -> listOf("legacy-fabric")
    LoaderType.CLEANROOM -> listOf("forge")
    LoaderType.OPTIFINE, LoaderType.VANILLA -> emptyList()
}

/** Folder (relative to the game folder) a project type installs into; data packs go into a world. */
fun ProjectType.folder(world: String? = null): String = when (this) {
    ProjectType.MOD -> "mods"
    ProjectType.RESOURCE_PACK -> "resourcepacks"
    ProjectType.SHADER -> "shaderpacks"
    ProjectType.DATAPACK -> "saves/${requireNotNull(world) { "Data packs are installed into a world" }}/datapacks"
    ProjectType.WORLD -> "saves"
    ProjectType.MODPACK -> throw IllegalArgumentException("Modpacks are installed as a new instance")
}

/** Newest release first, then betas, then alphas. */
fun List<ProjectVersion>.best(): ProjectVersion? =
    sortedByDescending { it.published }.let { l -> l.firstOrNull { it.releaseType == ReleaseType.RELEASE } ?: l.firstOrNull { it.releaseType == ReleaseType.BETA } ?: l.firstOrNull() }
