package dev.verdant.studio

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Saved skins (PNG files with a name, model, tags and favourite flag) and the history of skins
 * applied to accounts. Stored as `index.json` plus one PNG per skin in [dir].
 */
class SkinLibrary(private val dir: File) {
    @Serializable
    data class Entry(
        val id: String,
        val name: String,
        val slim: Boolean = false,
        val tags: List<String> = emptyList(),
        val favorite: Boolean = false,
        val createdAt: Long = System.currentTimeMillis(),
        val updatedAt: Long = createdAt,
        val lastUsedAt: Long = 0,
    )

    @Serializable
    data class Use(val skinId: String?, val skinName: String, val account: String, val at: Long)

    @Serializable
    private data class Index(val skins: List<Entry> = emptyList(), val history: List<Use> = emptyList())

    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val indexFile get() = File(dir, "index.json")

    @Synchronized private fun read(): Index = runCatching { json.decodeFromString(Index.serializer(), indexFile.readText()) }.getOrDefault(Index())
    @Synchronized private fun write(i: Index) {
        dir.mkdirs()
        val tmp = File(dir, "index.json.tmp")
        tmp.writeText(json.encodeToString(Index.serializer(), i))
        if (!tmp.renameTo(indexFile)) { indexFile.delete(); tmp.renameTo(indexFile) }
    }

    /** Favourites first, then most recently changed. */
    fun all(): List<Entry> = read().skins.sortedWith(compareByDescending<Entry> { it.favorite }.thenByDescending { maxOf(it.updatedAt, it.lastUsedAt) })
    fun history(): List<Use> = read().history.sortedByDescending { it.at }
    fun file(id: String) = File(dir, "$id.png")
    fun png(id: String): ByteArray? = file(id).takeIf { it.isFile }?.readBytes()
    fun tags(): List<String> = all().flatMap { it.tags }.distinct().sorted()

    /** Saves a new skin, or replaces [id]'s image and model when given. Returns the entry. */
    fun save(png: ByteArray, name: String, slim: Boolean, id: String? = null): Entry {
        val i = read()
        val now = System.currentTimeMillis()
        val existing = id?.let { k -> i.skins.firstOrNull { it.id == k } }
        val e = existing?.copy(name = name.ifBlank { existing.name }, slim = slim, updatedAt = now) ?: Entry(UUID.randomUUID().toString(), name.ifBlank { "Skin" }, slim, createdAt = now)
        dir.mkdirs()
        file(e.id).writeBytes(png)
        write(i.copy(skins = i.skins.filter { it.id != e.id } + e))
        return e
    }

    fun update(id: String, change: (Entry) -> Entry) {
        val i = read()
        write(i.copy(skins = i.skins.map { if (it.id == id) change(it).let { n -> n.copy(tags = n.tags.map(String::trim).filter(String::isNotEmpty).distinct()) } else it }))
    }

    fun delete(id: String) {
        val i = read()
        file(id).delete()
        write(i.copy(skins = i.skins.filter { it.id != id }))
    }

    /** Records that a skin was applied to [account]; keeps the last 50 uses. */
    fun recordUse(skinId: String?, skinName: String, account: String) {
        val i = read()
        val now = System.currentTimeMillis()
        write(i.copy(
            skins = i.skins.map { if (it.id == skinId) it.copy(lastUsedAt = now) else it },
            history = (listOf(Use(skinId, skinName, account, now)) + i.history).take(50),
        ))
    }

    /** Skins whose name or tags contain [query], optionally only [tag] or favourites. */
    fun search(query: String, tag: String? = null, favoritesOnly: Boolean = false): List<Entry> = all().filter { e ->
        (query.isBlank() || e.name.contains(query, true) || e.tags.any { it.contains(query, true) }) &&
            (tag == null || tag in e.tags) && (!favoritesOnly || e.favorite)
    }
}
