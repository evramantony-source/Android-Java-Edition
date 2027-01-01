package dev.verdant.core.content

import dev.verdant.core.install.LenientJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/** A project the user marked with the heart; enough to list it without the network. */
@Serializable
data class Favorite(
    val platform: Platform,
    val id: String,
    val slug: String = "",
    val type: ProjectType,
    val title: String,
    val author: String = "",
    val description: String = "",
    val iconUrl: String? = null,
    val added: Long = 0,
) {
    fun toSummary() = ProjectSummary(platform, id, slug, type, title, description, author, iconUrl, 0, 0, emptyList(), 0)

    companion object {
        fun of(p: ProjectSummary, now: Long = System.currentTimeMillis()) =
            Favorite(p.platform, p.id, p.slug, p.type, p.title, p.author, p.description, p.iconUrl, now)
    }
}

/**
 * Favourite projects (Zalith's favourites), kept in one JSON file in the launcher folder so
 * they survive instance changes and go along with a launcher backup. Newest first.
 */
class FavoritesStore(private val file: File) {
    private val mutex = Mutex()
    private val _items = MutableStateFlow<List<Favorite>>(emptyList())
    val items: StateFlow<List<Favorite>> = _items.asStateFlow()
    @Volatile private var loaded = false

    suspend fun load(): List<Favorite> = mutex.withLock { loadLocked() }

    private suspend fun loadLocked(): List<Favorite> {
        if (!loaded) {
            _items.value = withContext(Dispatchers.IO) {
                runCatching { LenientJson.decodeFromString(SERIALIZER, file.readText()) }.getOrDefault(emptyList())
            }
            loaded = true
        }
        return _items.value
    }

    fun isFavorite(platform: Platform, id: String) = _items.value.any { it.platform == platform && it.id == id }

    /** Adds or removes [p]; returns true when it is now a favourite. */
    suspend fun toggle(p: ProjectSummary): Boolean = mutex.withLock {
        val list = loadLocked()
        val on = list.none { it.platform == p.platform && it.id == p.id }
        save(if (on) listOf(Favorite.of(p)) + list else list.filterNot { it.platform == p.platform && it.id == p.id })
        on
    }

    /** Updates names, icons and descriptions from fresh search data; keeps the order. */
    suspend fun refresh(fresh: List<ProjectSummary>) = mutex.withLock {
        val byKey = fresh.associateBy { it.platform to it.id }
        val list = loadLocked()
        val next = list.map { f -> byKey[f.platform to f.id]?.let { Favorite.of(it, f.added) } ?: f }
        if (next != list) save(next)
    }

    private suspend fun save(list: List<Favorite>) {
        _items.value = list
        withContext(Dispatchers.IO) {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(LenientJson.encodeToString(SERIALIZER, list))
            if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
        }
    }

    private companion object { val SERIALIZER = ListSerializer(Favorite.serializer()) }
}

/** A project named by ID, slug or page link. On CurseForge a non-numeric [key] is a slug. */
data class ProjectRef(val platform: Platform, val key: String, val type: ProjectType? = null)

/** Reads what the user typed in "Open by ID or link" (Zalith's search by ID). Pure. */
object ProjectRefs {
    private val MR_URL = Regex("^(?:https?://)?(?:www\\.)?modrinth\\.com/(mod|modpack|resourcepack|shader|datapack|plugin|project)/([^/?#\\s]+)", RegexOption.IGNORE_CASE)
    private val CF_ID_URL = Regex("^(?:https?://)?(?:www\\.)?curseforge\\.com/projects/(\\d+)", RegexOption.IGNORE_CASE)
    private val CF_URL = Regex("^(?:https?://)?(?:www\\.)?curseforge\\.com/minecraft/([a-z-]+)/([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE)
    private val KEY = Regex("^[A-Za-z0-9_.!-]{1,64}$")

    fun parse(text: String, platform: Platform): ProjectRef? {
        val t = text.trim().trimEnd('/')
        MR_URL.find(t)?.let { m ->
            val type = when (m.groupValues[1].lowercase()) {
                "modpack" -> ProjectType.MODPACK
                "resourcepack" -> ProjectType.RESOURCE_PACK
                "shader" -> ProjectType.SHADER
                "datapack" -> ProjectType.DATAPACK
                "mod" -> ProjectType.MOD
                else -> null
            }
            return ProjectRef(Platform.MODRINTH, m.groupValues[2], type)
        }
        CF_ID_URL.find(t)?.let { return ProjectRef(Platform.CURSEFORGE, it.groupValues[1]) }
        CF_URL.find(t)?.let { m ->
            val type = when (m.groupValues[1].lowercase()) {
                "mc-mods" -> ProjectType.MOD
                "modpacks" -> ProjectType.MODPACK
                "texture-packs" -> ProjectType.RESOURCE_PACK
                "shaders" -> ProjectType.SHADER
                "data-packs" -> ProjectType.DATAPACK
                "worlds" -> ProjectType.WORLD
                else -> return null
            }
            return ProjectRef(Platform.CURSEFORGE, m.groupValues[2], type)
        }
        if (t.contains("://") || !KEY.matches(t)) return null
        return ProjectRef(platform, t)
    }
}
