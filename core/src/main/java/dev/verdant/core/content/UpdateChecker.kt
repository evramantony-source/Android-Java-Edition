package dev.verdant.core.content

import dev.verdant.core.repo.ContentKind
import dev.verdant.core.net.sha1
import dev.verdant.core.repo.DISABLED
import dev.verdant.core.repo.InstanceFiles
import kotlinx.coroutines.Dispatchers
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
    ): List<ContentUpdate> = withContext(Dispatchers.IO) {
        val index = ContentIndex.read(gameDir)
        val updates = mutableListOf<ContentUpdate>()
        val needTitles = mutableListOf<Int>()
        for (kind in kinds) {
            val files = InstanceFiles.content(gameDir, kind).filter { it.file.isFile }
            if (files.isEmpty()) continue
            onProgress(kind.folder)
            val entries = files.associateWith { f -> index.firstOrNull { it.folder == kind.folder && it.fileName == f.displayName } }

            // CurseForge installs: newest file for this game version and loader.
            val fromCurse = entries.filterValues { it?.platform == Platform.CURSEFORGE }
            if (fromCurse.isNotEmpty() && Platform.CURSEFORGE in sources.available) {
                val src = sources[Platform.CURSEFORGE]
                for ((f, e) in fromCurse) {
                    e ?: continue
                    val best = runCatching { src.versions(e.projectId, mcVersion, loadersFor(kind, modLoaders).takeIf { kind == ContentKind.MODS }.orEmpty()).best() }.getOrNull() ?: continue
                    val file = best.primaryFile ?: continue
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
    suspend fun apply(gameDir: File, updates: List<ContentUpdate>, onProgress: (Int, Int, String) -> Unit = { _, _, _ -> }) = withContext(Dispatchers.IO) {
        if (updates.isEmpty()) return@withContext
        val items = updates.map { u ->
            PlanItem(u.platform, u.projectId, u.title, u.iconUrl, u.version, u.file, u.kind.folder, isDependency = false, replaces = u.currentName)
        }
        val plan = InstallPlan(InstallTarget(gameDir, "", emptyList(), ProjectType.MOD), items, emptyList(), emptyList(), emptyList(), false)
        ContentInstaller(sources).install(plan, onProgress)
        for (u in updates) {
            val name = InstanceFiles.safeName(u.file.fileName)
            if (name != u.currentName) ContentIndex.remove(gameDir, u.kind.folder, u.currentName)
            if (!u.enabled) File(gameDir, "${u.kind.folder}/$name").let { f -> f.renameTo(File(f.path + DISABLED)) }
        }
    }
}
