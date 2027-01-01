package dev.verdant.core.content.modpack

import dev.verdant.core.content.ContentIndex
import dev.verdant.core.content.IndexEntry
import dev.verdant.core.content.Platform
import dev.verdant.core.content.SameMod
import dev.verdant.core.install.LenientJson
import dev.verdant.core.net.sha1
import dev.verdant.core.repo.DISABLED
import dev.verdant.core.repo.InstanceFiles
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File

/**
 * A file the player has to download in a browser, because its author doesn't allow other apps to;
 * [folder] is where it belongs. With a [sha1], only exactly that file is accepted.
 */
@Serializable
data class ManualFile(
    val title: String, val fileName: String, val folder: String, val pageUrl: String,
    val sha1: String? = null, val size: Long = -1,
    val platform: Platform? = null, val projectId: String = "", val versionId: String = "", val versionNumber: String = "",
    val iconUrl: String? = null,
    /** File of an older version, removed once this one is in place. */
    val replaces: String? = null,
    /** CurseForge was asked about this file and it can't be downloaded for the player. */
    val lookedUp: Boolean = false,
)

/** The files an instance still waits for, kept in `.verdant/manual.json` until they are imported or dismissed. */
object ManualDownloads {
    sealed interface Result {
        data class Added(val file: ManualFile) : Result
        /** The right name, but not the file the platform lists (another version, or a broken download). */
        data class Different(val file: ManualFile) : Result
        data object Unknown : Result
    }

    private val lock = Any()
    private val LIST = ListSerializer(ManualFile.serializer())
    private fun store(gameDir: File) = File(gameDir, ".verdant/manual.json")

    private fun write(gameDir: File, list: List<ManualFile>) {
        val f = store(gameDir)
        if (list.isEmpty()) { f.delete(); return }
        f.parentFile?.mkdirs()
        f.writeText(LenientJson.encodeToString(LIST, list))
    }

    /** Files still to be downloaded; ones now present in the instance are dropped. */
    fun list(gameDir: File): List<ManualFile> = synchronized(lock) {
        val f = store(gameDir)
        if (!f.isFile) return emptyList()
        val all = runCatching { LenientJson.decodeFromString(LIST, f.readText()) }.getOrDefault(emptyList())
        val left = all.filterNot { m -> File(gameDir, "${m.folder}/${m.fileName}").isFile || File(gameDir, "${m.folder}/${m.fileName}$DISABLED").isFile }
        if (left.size != all.size) runCatching { write(gameDir, left) }
        left
    }

    fun add(gameDir: File, files: List<ManualFile>) = synchronized(lock) {
        if (files.isEmpty()) return@synchronized
        val new = files.map { it.folder to it.fileName }.toSet()
        write(gameDir, list(gameDir).filterNot { (it.folder to it.fileName) in new } + files)
    }

    /** Swaps one waiting entry for another; it is dropped if its file is there now. */
    fun replace(gameDir: File, old: ManualFile, new: ManualFile) = synchronized(lock) {
        write(gameDir, list(gameDir).map { if (it == old) new else it })
        list(gameDir)
    }

    fun dismiss(gameDir: File) = synchronized(lock) { store(gameDir).delete() }

    /**
     * Puts [file] (picked by the player, called [name]) where the waiting entry it belongs to
     * wants it. Browsers rename downloads ("mod (1).jar"), so the SHA-1 decides, not the name.
     */
    fun import(gameDir: File, file: File, name: String): Result = synchronized(lock) {
        val waiting = list(gameDir)
        val sha = file.sha1()
        val m = waiting.firstOrNull { it.sha1 != null && it.sha1.equals(sha, ignoreCase = true) }
            ?: waiting.firstOrNull { it.sha1 == null && it.fileName.equals(name, ignoreCase = true) }
            ?: return waiting.firstOrNull { it.fileName.equals(name, ignoreCase = true) }?.let { Result.Different(it) } ?: Result.Unknown
        if (m.folder == "saves") InstanceFiles.importWorld(gameDir, file, m.fileName)
        else {
            val clean = InstanceFiles.safeName(m.fileName)
            val target = Packs.safeChild(gameDir, "${m.folder}/$clean") ?: return Result.Unknown
            target.parentFile?.mkdirs()
            file.copyTo(target, overwrite = true)
            m.replaces?.takeIf { it != clean }?.let { old ->
                File(gameDir, "${m.folder}/$old").delete()
                File(gameDir, "${m.folder}/$old$DISABLED").delete()
            }
            if (m.folder == "mods") SameMod.copiesOf(gameDir, clean).forEach { SameMod.turnOff(it) }
            if (m.platform != null && m.projectId.isNotEmpty()) ContentIndex.put(gameDir, IndexEntry(m.platform, m.projectId, m.versionId, m.versionNumber, m.folder, clean, sha, m.title, m.iconUrl, null, file.length()))
        }
        write(gameDir, waiting - m)
        Result.Added(m)
    }
}
