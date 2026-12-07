package dev.verdant.core.home

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** A small JSON list kept in one file, written through a temporary file. */
open class JsonList<T>(private val file: File, private val serializer: KSerializer<T>) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }
    @Synchronized fun all(): List<T> = runCatching { json.decodeFromString(ListSerializer(serializer), file.readText()) }.getOrDefault(emptyList())
    @Synchronized fun write(items: List<T>) {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(json.encodeToString(ListSerializer(serializer), items))
        if (!tmp.renameTo(file)) { tmp.copyTo(file, overwrite = true); tmp.delete() }
    }
    @Synchronized fun change(f: (List<T>) -> List<T>) = write(f(all()))
}

@Serializable
data class SavedServer(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val address: String,
    /** Instance quick-join starts; null = ask. */
    val instanceId: String? = null,
)

/** The launcher's own server list (`home/servers.json`). */
class ServerBook(home: File) : JsonList<SavedServer>(File(home, "servers.json"), SavedServer.serializer()) {
    fun save(s: SavedServer) = change { l -> l.filterNot { it.id == s.id } + s }
    fun delete(id: String) = change { l -> l.filterNot { it.id == id } }
}

@Serializable
data class SavedSeed(
    val id: String = UUID.randomUUID().toString(),
    /** As the player typed it (text seeds stay readable). */
    val text: String,
    val value: Long,
    val note: String = "",
    /** The version the seed was noted for (terrain differs between versions). */
    val version: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
)

/** Favourite seeds (`home/seeds.json`). */
class SeedBook(home: File) : JsonList<SavedSeed>(File(home, "seeds.json"), SavedSeed.serializer()) {
    fun save(s: SavedSeed) = change { l -> l.filterNot { it.id == s.id } + s }
    fun delete(id: String) = change { l -> l.filterNot { it.id == id } }
}

@Serializable
data class LaunchRecord(val at: Long, val instanceId: String, val instanceName: String, val mcVersion: String, val loader: String)

/** Every game start (`home/launches.json`), newest last, capped at [MAX]. */
class LaunchHistory(home: File) : JsonList<LaunchRecord>(File(home, "launches.json"), LaunchRecord.serializer()) {
    fun add(r: LaunchRecord) = change { (it + r).takeLast(MAX) }
    companion object { const val MAX = 2000 }
}
