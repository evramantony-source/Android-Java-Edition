package dev.verdant.core.content.modpack

import dev.verdant.core.content.ContentIndex
import dev.verdant.core.content.ContentSources
import dev.verdant.core.content.CurseForgeSource
import dev.verdant.core.content.IndexEntry
import dev.verdant.core.content.Platform
import dev.verdant.core.content.SameMod
import dev.verdant.core.install.LenientJson
import dev.verdant.core.net.Http
import dev.verdant.core.repo.InstanceFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

/**
 * Files a pack needs but can't ship, because they are only on CurseForge (D-125). Packs on Modrinth
 * such as Better MC list them for a mod called Missing Mods Checker, which opens a desktop window
 * before the game starts and waits there until every file is present. Android never shows that
 * window, so the launcher reads the same list: it gets the files with the player's CurseForge key,
 * and leaves those whose authors block other apps to the player.
 */
class PackFiles(private val sources: ContentSources) {
    /** Adds the pack's missing files to the instance's waiting list; the files it still waits for. */
    fun note(gameDir: File): List<ManualFile> {
        val waiting = ManualDownloads.list(gameDir)
        val known = waiting.map { it.folder to it.fileName }.toSet() + waiting.map { it.folder to it.versionId }
        ManualDownloads.add(gameDir, missing(gameDir).filter { (it.folder to it.fileName) !in known && (it.folder to it.versionId) !in known })
        return ManualDownloads.list(gameDir)
    }

    /** Whether [fetch] could still get any of [waiting] with the key that is saved now. */
    fun canFetch(waiting: List<ManualFile>): Boolean = sources.curseforge is CurseForgeSource && waiting.any { it.notLookedUp }

    /**
     * Downloads every waiting file CurseForge lets other apps have, checked by SHA-1. The rest stay
     * on the list, now with the SHA-1 an import is checked against. A failed download doesn't undo
     * the others; the first failure is thrown at the end. Returns how many files were added.
     */
    suspend fun fetch(gameDir: File, onProgress: (String, Float?) -> Unit = { _, _ -> }): Int = withContext(Dispatchers.IO) {
        val cf = sources[Platform.CURSEFORGE] as CurseForgeSource // says what to do when there is no key
        val wanted = ManualDownloads.list(gameDir).filter { it.notLookedUp }
        if (wanted.isEmpty()) return@withContext 0
        onProgress("Looking up ${wanted.size} files on CurseForge", null)
        val infos = cf.files(wanted.map { it.versionId.toLong() }).associateBy { it.id }
        val done = AtomicInteger()
        val gate = Semaphore(6)
        val failures = coroutineScope {
            wanted.map { m ->
                async {
                    gate.withPermit {
                        try {
                            val v = infos[m.versionId]
                            val f = v?.primaryFile
                            val sha1 = f?.sha1
                            // The pack looks for the name it lists, so that name is kept unless it was a pattern.
                            val name = InstanceFiles.safeName(if (f != null && matches(m.fileName, f.fileName)) f.fileName else m.fileName)
                            val target = Packs.safeChild(gameDir, "${m.folder}/$name")
                            val seen = m.copy(fileName = name, lookedUp = true, sha1 = sha1, size = f?.size ?: -1, projectId = v?.projectId.orEmpty(), versionNumber = v?.versionNumber.orEmpty())
                            if (v != null && f?.url != null && sha1 != null && target != null) {
                                Http.download(listOf(f.url), target, sha1, f.size)
                                if (m.folder == "mods") SameMod.copiesOf(gameDir, name).forEach { SameMod.turnOff(it) }
                                ContentIndex.put(gameDir, IndexEntry(Platform.CURSEFORGE, v.projectId, v.id, v.versionNumber, m.folder, name, sha1, m.title, null, f.url, f.size))
                            }
                            ManualDownloads.replace(gameDir, m, seen)
                            null
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            e
                        } finally {
                            done.incrementAndGet().let { onProgress("Downloading from CurseForge $it/${wanted.size}", it.toFloat() / wanted.size) }
                        }
                    }
                }
            }.awaitAll()
        }
        val left = ManualDownloads.list(gameDir).map { it.folder to it.versionId }.toSet()
        failures.firstOrNull { it != null }?.let { throw it }
        wanted.count { (it.folder to it.versionId) !in left }
    }

    @Serializable
    private data class Entry(val displayName: String? = null, val pattern: String? = null, val url: String? = null, val destination: String? = null)

    companion object {
        /** The mod that reads the list and stops the game while a file is missing. */
        const val CHECKER_ID = "missingmodschecker"
        private const val LIST_FILE = "config/missing_mods_checker.json"
        private val FOLDERS = setOf("mods", "resourcepacks", "shaderpacks", "datapacks")
        private val PAGE = Regex("^https://(?:www\\.)?curseforge\\.com/minecraft/([a-z-]+)/([^/?#]+)/(?:download|files)/(\\d+)/?$")

        private val ManualFile.notLookedUp get() = platform == Platform.CURSEFORGE && sha1 == null && !lookedUp && versionId.toLongOrNull() != null

        /** How the checker compares: the same name, or a regular expression for the whole name. */
        internal fun matches(pattern: String, name: String): Boolean =
            pattern.equals(name, ignoreCase = true) || runCatching { Regex(pattern, RegexOption.IGNORE_CASE).matches(name) }.getOrDefault(false)

        /** The listed files that aren't there, as the checker sees it (a file that is turned off is missing too). */
        fun missing(gameDir: File): List<ManualFile> {
            val f = File(gameDir, LIST_FILE).takeIf { it.isFile } ?: return emptyList()
            val entries = runCatching { LenientJson.decodeFromString(ListSerializer(Entry.serializer()), f.readText()) }.getOrDefault(emptyList())
            return entries.mapNotNull { e ->
                val pattern = e.pattern?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val folder = e.destination?.trim('/', ' ')?.ifEmpty { null }?.lowercase() ?: "mods"
                if (folder !in FOLDERS) return@mapNotNull null
                if (File(gameDir, folder).list().orEmpty().any { matches(pattern, it) }) return@mapNotNull null
                val title = e.displayName?.ifBlank { null } ?: pattern
                val page = PAGE.matchEntire(e.url.orEmpty())
                if (page != null) {
                    val (section, slug, file) = page.destructured
                    ManualFile(title, pattern, folder, "https://www.curseforge.com/minecraft/$section/$slug/files/$file", platform = Platform.CURSEFORGE, versionId = file)
                } else ManualFile(title, pattern, folder, e.url.orEmpty().takeIf { it.startsWith("https://") }.orEmpty())
            }
        }
    }
}
