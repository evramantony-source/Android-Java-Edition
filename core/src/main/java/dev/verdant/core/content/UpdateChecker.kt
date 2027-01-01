package dev.verdant.core.content

import dev.verdant.core.repo.ContentKind
import dev.verdant.core.net.sha1
import dev.verdant.core.repo.DISABLED
import dev.verdant.core.repo.InstanceFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.withContext
import java.io.File

/** A newer version of one installed file. */
data class ContentUpdate(
    val kind: ContentKind,
    /** The installed file as it is on disk (may end in .disabled). */
    val current: File,
    val enabled: Boolean,
    val platform: Platform,
    val projectId: String,
    val title: String,
    val iconUrl: String?,
    val currentVersion: String,
    val version: ProjectVersion,
    val file: VersionFile,
) {
    val currentName: String get() = current.name.removeSuffix(DISABLED)
}

/**
 * Finds newer versions of an instance's mods, resource packs and shader packs (enhancement 6).
 *
 * Every file is identified by its SHA-1 on Modrinth (`/version_files/update`), so mods added
 * by hand are found too. Files the launcher installed from CurseForge (recorded in the content
 * index) are checked against CurseForge's file list for the game version and loader. Updates
 * are downloaded like any install: from the platform's URL, checked against the published SHA-1.
 */
class UpdateChecker(private val sources: ContentSources) {

    /** Loaders Modrinth files each kind under. */
    private fun loadersFor(kind: ContentKind, modLoaders: List<String>): List<String> = when (kind) {
        ContentKind.MODS -> modLoaders
        ContentKind.RESOURCE_PACKS -> listOf("minecraft")
        ContentKind.SHADER_PACKS -> listOf("iris", "optifine", "canvas", "vanilla")
        ContentKind.DATAPACKS -> listOf("datapack")
    }

    suspend fun check(
        gameDir: File, mcVersion: String, modLoaders: List<String>,
        kinds: List<ContentKind> = listOf(ContentKind.MODS, ContentKind.RESOURCE_PACKS, ContentKind.SHADER_PACKS),
        onProgress: (String) -> Unit = {},
        /** Gets how many CurseForge files couldn't be checked there (no key, a refused key, or an error). */
        onUnchecked: (Int) -> Unit = {},
    ): List<ContentUpdate> = withContext(Dispatchers.IO) {
        val index = ContentIndex.read(gameDir)
        val updates = mutableListOf<ContentUpdate>()
        val needTitles = mutableListOf<Int>()
        var unchecked = 0
        val failed = AtomicInteger()
        for (kind in kinds) {
            val files = InstanceFiles.content(gameDir, kind).filter { it.file.isFile }
            if (files.isEmpty()) continue
            onProgress(kind.folder)
            val entries = files.associateWith { f -> index.firstOrNull { it.folder == kind.folder && it.fileName == f.displayName } }

            // CurseForge installs: newest file for this game version and loader.
            val fromCurse = entries.filterValues { it?.platform == Platform.CURSEFORGE }
            if (fromCurse.isNotEmpty() && Platform.CURSEFORGE !in sources.available) unchecked += fromCurse.size
            else if (fromCurse.isNotEmpty()) {
                val src = sources[Platform.CURSEFORGE]
                val gate = Semaphore(6)
                val newest = coroutineScope {
                    fromCurse.entries.map { (f, e) ->
                        async {
                            gate.withPermit {
                                val best = try {
                                    src.versions(e!!.projectId, mcVersion, loadersFor(kind, modLoaders).takeIf { kind == ContentKind.MODS }.orEmpty()).best()
                                } catch (_: CurseForgeKeyProblem) { failed.incrementAndGet(); null } catch (c: CancellationException) { throw c } catch (_: Exception) { failed.incrementAndGet(); null }
                                Triple(f, e, best)
                            }
                        }
                    }.awaitAll()
                }
                for ((f, e, best) in newest) {
                    e ?: continue
                    val file = best?.primaryFile ?: continue
                    if (best.id == e.versionId || (file.sha1 != null && file.sha1.equals(e.sha1, ignoreCase = true))) continue
                    updates += ContentUpdate(kind, f.file, f.enabled, Platform.CURSEFORGE, e.projectId, e.title.ifBlank { f.displayName }, e.iconUrl, e.versionNumber.ifBlank { f.displayName }, best, file)
                }
            }

            // Everything else: look the file up on Modrinth by hash.
            val rest = files.filter { entries[it]?.platform != Platform.CURSEFORGE }
            if (rest.isEmpty()) continue
            val hashes = rest.associateWith { runCatching { it.file.sha1() }.getOrNull() }
            val latest = sources.modrinth.latestByHash(hashes.values.filterNotNull(), loadersFor(kind, modLoaders), mcVersion)
            for (f in rest) {
                val hash = hashes[f] ?: continue
                val v = latest[hash] ?: continue
                val file = v.primaryFile ?: continue
                if (file.sha1.equals(hash, ignoreCase = true) || v.files.any { it.sha1.equals(hash, ignoreCase = true) }) continue
                val e = entries[f]
                if (e?.versionId == v.id) continue
                val meta = if (kind == ContentKind.MODS && e == null) runCatching { dev.verdant.core.repo.ModMetadata.read(f.file) }.getOrNull() else null
                if (e == null || e.title.isBlank()) needTitles += updates.size
                updates += ContentUpdate(
                    kind, f.file, f.enabled, Platform.MODRINTH, v.projectId,
                    e?.title?.takeIf { it.isNotBlank() } ?: meta?.name ?: f.displayName, e?.iconUrl,
                    e?.versionNumber?.takeIf { it.isNotBlank() } ?: meta?.version ?: f.displayName, v, file,
                )
            }
        }
        (unchecked + failed.get()).takeIf { it > 0 }?.let(onUnchecked)
        // Names and icons for files the launcher didn't install.
        if (needTitles.isNotEmpty()) runCatching {
            val info = sources.modrinth.projects(needTitles.map { updates[it].projectId }).associateBy { it.id }
            needTitles.forEach { i -> info[updates[i].projectId]?.let { p -> updates[i] = updates[i].copy(title = p.title, iconUrl = p.iconUrl) } }
        }
        updates.sortedBy { it.title.lowercase() }
    }

    /**
     * Downloads [updates], verifying each SHA-1, and replaces the old files. A disabled file
     * stays disabled. [onProgress] gets (done, total, title).
     */
    suspend fun apply(gameDir: File, updates: List<ContentUpdate>, onProgress: (Int, Int, String) -> Unit = { _, _, _ -> }): InstallResult = withContext(Dispatchers.IO) {
        if (updates.isEmpty()) return@withContext InstallResult()
        val items = updates.map { u ->
            PlanItem(u.platform, u.projectId, u.title, u.iconUrl, u.version, u.file, u.kind.folder, isDependency = false, replaces = u.currentName, type = when (u.kind) {
                ContentKind.RESOURCE_PACKS -> ProjectType.RESOURCE_PACK
                ContentKind.SHADER_PACKS -> ProjectType.SHADER
                ContentKind.DATAPACKS -> ProjectType.DATAPACK
                else -> ProjectType.MOD
            })
        }
        val plan = InstallPlan(InstallTarget(gameDir, "", emptyList(), ProjectType.MOD), items, emptyList(), emptyList(), emptyList(), false, checkCopies = false)
        val result = ContentInstaller(sources).install(plan, onProgress)
        // A blocked update leaves the old file in place until the player imports the new one.
        for (u in updates.filter { it.file.url != null }) {
            val name = InstanceFiles.safeName(u.file.fileName)
            if (name != u.currentName) ContentIndex.remove(gameDir, u.kind.folder, u.currentName)
            if (!u.enabled) File(gameDir, "${u.kind.folder}/$name").let { f -> f.renameTo(File(f.path + DISABLED)) }
        }
        result
    }
}
