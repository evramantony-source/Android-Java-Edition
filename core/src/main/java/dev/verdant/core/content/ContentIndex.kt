package dev.verdant.core.content

import dev.verdant.core.install.LenientJson
import dev.verdant.core.repo.DISABLED
import kotlinx.serialization.Serializable
import java.io.File

/** What the launcher installed from Modrinth/CurseForge into a game folder (for badges, updates and exports). */
@Serializable
data class IndexEntry(
    val platform: Platform,
    val projectId: String,
    val versionId: String,
    val versionNumber: String = "",
    /** Folder relative to the game folder, e.g. "mods". */
    val folder: String,
    val fileName: String,
    val sha1: String? = null,
    val title: String = "",
    val iconUrl: String? = null,
    val url: String? = null,
    val size: Long = -1,
) {
    fun file(gameDir: File) = File(gameDir, "$folder/$fileName")
    /** The file itself or its disabled copy. */
    fun exists(gameDir: File) = file(gameDir).isFile || File(gameDir, "$folder/$fileName$DISABLED").isFile
}

@Serializable
private data class IndexFile(val entries: List<IndexEntry> = emptyList())

/** Stored as `<game folder>/.verdant/content.json`; entries whose file is gone are dropped on read. */
object ContentIndex {
    private val lock = Any()
    private fun file(gameDir: File) = File(gameDir, ".verdant/content.json")

    fun read(gameDir: File): List<IndexEntry> = synchronized(lock) {
        val f = file(gameDir)
        if (!f.isFile) return emptyList()
        runCatching { LenientJson.decodeFromString(IndexFile.serializer(), f.readText()).entries }.getOrDefault(emptyList())
            .filter { it.exists(gameDir) }
    }

    private fun write(gameDir: File, entries: List<IndexEntry>) {
        val f = file(gameDir)
        f.parentFile?.mkdirs()
        val tmp = File(f.path + ".tmp")
        tmp.writeText(LenientJson.encodeToString(IndexFile.serializer(), IndexFile(entries)))
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    /** Adds [entry], replacing any entry for the same project in the same folder. */
    fun put(gameDir: File, entry: IndexEntry) = synchronized(lock) {
        write(gameDir, read(gameDir).filterNot { (it.platform == entry.platform && it.projectId == entry.projectId && it.folder == entry.folder) || (it.folder == entry.folder && it.fileName == entry.fileName) } + entry)
    }

    fun remove(gameDir: File, folder: String, fileName: String) = synchronized(lock) {
        val name = fileName.removeSuffix(DISABLED)
        write(gameDir, read(gameDir).filterNot { it.folder == folder && it.fileName == name })
    }

    fun find(gameDir: File, folder: String, fileName: String): IndexEntry? =
        read(gameDir).firstOrNull { it.folder == folder && it.fileName == fileName.removeSuffix(DISABLED) }
}
