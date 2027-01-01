package dev.verdant.feature.browse

import dev.verdant.core.content.ContentException
import dev.verdant.core.content.ContentIndex
import dev.verdant.core.content.ContentInstaller
import dev.verdant.core.content.ContentSources
import dev.verdant.core.content.CurseForgeSource
import dev.verdant.core.content.NotFoundException
import dev.verdant.core.content.ProjectRef
import dev.verdant.core.content.InstallPlan
import dev.verdant.core.content.InstallTarget
import dev.verdant.core.content.Platform
import dev.verdant.core.content.ProjectSummary
import dev.verdant.core.content.ProjectType
import dev.verdant.core.content.ProjectVersion
import dev.verdant.core.content.best
import dev.verdant.core.content.contentLoaders
import dev.verdant.core.content.modpack.ModpackInstaller
import dev.verdant.core.content.modpack.PackFormat
import dev.verdant.core.content.modpack.PackSource
import dev.verdant.core.model.Instance
import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.core.tasks.TaskQueue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.content.CurseForgeKeyStore
import dev.verdant.core.content.modpack.ManualDownloads
import dev.verdant.core.content.modpack.ManualFile
import dev.verdant.core.net.sha1
import javax.inject.Inject
import javax.inject.Singleton

/** A modpack to install once its file is there. */
data class PackRequest(val project: ProjectSummary, val version: ProjectVersion, val name: String?)

/**
 * Files the player must download on CurseForge's own page. They belong to the instance in
 * [gameDir], or are a modpack file ([pack]) that becomes a new instance. [message]: what was
 * wrong with the last import.
 */
data class BlockedDownload(val files: List<ManualFile>, val gameDir: File? = null, val pack: PackRequest? = null, val message: String? = null)

/** Installing content and modpacks, shared by the Browse and project pages. Work runs as tasks. */
@Singleton
class ContentActions @Inject constructor(
    private val installer: ContentInstaller,
    private val modpacks: ModpackInstaller,
    val sources: ContentSources,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
    private val tasks: TaskQueue,
    private val paths: LauncherPaths,
    private val compat: dev.verdant.core.compat.CompatStore,
    private val keys: CurseForgeKeyStore,
    @ApplicationContext private val context: Context,
) {
    private val _changes = MutableStateFlow(0)
    /** Bumped whenever an install finishes, so pages refresh their "Installed" marks. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    /** Project ids being installed right now. */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    /** Whether a CurseForge key is saved; Browse shows the setup guide without one. */
    val hasCurseForgeKey: StateFlow<Boolean> get() = keys.hasKey
    /** Changes whenever a key is saved, replaced or removed. */
    val curseForgeKeyChanges: StateFlow<Int> get() = keys.changes

    suspend fun lastPlatform(): Platform = Platform.entries.firstOrNull { it.name == settings.current().browsePlatform } ?: Platform.MODRINTH
    suspend fun rememberPlatform(p: Platform) = settings.update { it.copy(browsePlatform = p.name) }

    private val _blocked = MutableStateFlow<BlockedDownload?>(null)
    /** Files waiting for the player's own download, shown as a dialog on the Browse and project pages. */
    val blocked: StateFlow<BlockedDownload?> = _blocked.asStateFlow()
    fun dismissBlocked() { _blocked.value = null }

    val instanceList get() = instances.instances

    fun instance(id: String?): Instance? = id?.let { instances.get(it) }

    suspend fun gameDir(instance: Instance): File = instances.gameDirFor(instance, settings.current().game)

    suspend fun target(instance: Instance, type: ProjectType, world: String? = null) =
        InstallTarget(gameDir(instance), instance.mcVersion, instance.loader.contentLoaders(instance.mcVersion), type, world)

    /** Ids of projects from [platform] installed in [instance]. */
    suspend fun installedIds(instance: Instance?, platform: Platform): Set<String> = instance?.let {
        val dir = gameDir(it)
        withContext(Dispatchers.IO) { ContentIndex.read(dir).filter { e -> e.platform == platform }.map { e -> e.projectId }.toSet() }
    } ?: emptySet()

    /** The project [ref] names, or null when the platform has no such project. */
    suspend fun resolve(ref: ProjectRef): ProjectSummary? {
        val src = sources[ref.platform]
        return try {
            if (ref.platform == Platform.CURSEFORGE && !ref.key.all(Char::isDigit)) (src as CurseForgeSource).bySlug(ref.key, ref.type)
            else src.project(ref.key).summary
        } catch (e: NotFoundException) {
            null
        }
    }

    suspend fun worlds(instance: Instance): List<String> {
        val dir = gameDir(instance)
        return withContext(Dispatchers.IO) { InstanceFiles.worlds(dir).map { it.folder.name } }
    }

    suspend fun plan(instance: Instance, project: ProjectSummary, version: ProjectVersion? = null, world: String? = null): InstallPlan {
        val plan = installer.plan(target(instance, project.type, world), project, version)
        if (project.type != ProjectType.MOD || !dev.verdant.core.settings.Feature.enabled(settings.current(), dev.verdant.core.settings.Feature.MOD_ADVICE)) return plan
        // Never let the advice stop an install: a bad list or a parse error just means no warning.
        val advice = runCatching { dev.verdant.feature.modadvice.ModAdvisor.forProject(project.slug, instance.mcVersion, instance.loader, compat.current().androidMods) }.getOrDefault(emptyList())
        return plan.copy(advice = advice)
    }

    /** Installs the Android-friendly alternative the advice suggests (into the plan's instance), as a task. */
    fun installAlternative(plan: InstallPlan, slug: String, name: String) {
        tasks.run("Installing $name") { _ ->
            val project = resolve(ProjectRef(Platform.MODRINTH, slug, ProjectType.MOD))
                ?: throw ContentException("$name isn't on Modrinth any more.", "Search for $name in Browse.")
            val alt = installer.plan(plan.target.copy(type = ProjectType.MOD, world = null), project)
            installer.install(alt)
            _changes.update { it + 1 }
            if (alt.items.size == 1) "Installed" else "Installed with ${alt.items.size - 1} dependencies"
        }
    }

    fun install(plan: InstallPlan, title: String) {
        val root = plan.items.firstOrNull()?.projectId ?: return
        _busy.update { it + root }
        tasks.run("Installing $title") { h ->
            try {
                val r = installer.install(plan) { done, total, name -> h.update(name, if (total > 0) done.toFloat() / total else null) }
                if (r.blocked.isNotEmpty()) _blocked.value = BlockedDownload(r.blocked, plan.target.gameDir)
                val done = plan.items.size - r.blocked.size
                listOfNotNull(
                    when {
                        r.blocked.isNotEmpty() -> "${r.blocked.size} ${if (r.blocked.size == 1) "file" else "files"} to download on CurseForge" + if (done > 0) ", $done installed" else ""
                        done <= 1 -> "Installed"
                        else -> "Installed with ${done - 1} dependencies"
                    },
                    r.notes.joinToString("; ").ifBlank { null },
                ).joinToString("; ")
            } finally {
                _busy.update { it - root }
                _changes.update { it + 1 }
            }
        }
    }

    /** Downloads the pack file (SHA-1 checked) and creates a new instance from it. */
    fun installModpack(project: ProjectSummary, version: ProjectVersion?, name: String?, onCreated: (String) -> Unit = {}) {
        _busy.update { it + project.id }
        tasks.run("Installing ${project.title}") { h ->
            try {
                h.update("Finding the pack file")
                val src = sources[project.platform]
                val v = version ?: src.versions(project.id, null, emptyList()).best()
                    ?: throw ContentException("${project.title} has no version to install.")
                val file = v.files.firstOrNull { it.primary && (it.fileName.endsWith(".mrpack") || it.fileName.endsWith(".zip")) }
                    ?: v.files.firstOrNull { it.fileName.endsWith(".mrpack") || it.fileName.endsWith(".zip") }
                    ?: throw ContentException("${project.title} ${v.versionNumber} has no modpack file.")
                val url = file.url
                if (url == null) {
                    _blocked.value = BlockedDownload(
                        listOf(ManualFile(project.title, InstanceFiles.safeName(file.fileName), "", CurseForgeSource.filePage(ProjectType.MODPACK, project.slug, project.id, v.id), file.sha1, file.size)),
                        pack = PackRequest(project, v, name),
                    )
                    return@run "Download the pack on CurseForge, then import it"
                }
                val sha1 = file.sha1 ?: throw ContentException("${project.title} has no published SHA-1, so it can't be verified.")
                val tmp = File(paths.root, "cache/modpacks/${InstanceFiles.safeName(file.fileName)}")
                h.update("Downloading ${file.fileName}")
                Http.download(Mirrors.urlsFor(url), tmp, sha1, file.size)
                createFrom(tmp, PackRequest(project, v, name), h, onCreated)
            } finally {
                _busy.update { it - project.id }
                _changes.update { it + 1 }
            }
        }
    }

    private suspend fun createFrom(file: File, r: PackRequest, h: TaskQueue.Handle, onCreated: (String) -> Unit = {}): String {
        val p = r.project
        val format = if (p.platform == Platform.MODRINTH) PackFormat.MRPACK else PackFormat.CURSEFORGE
        val result = try {
            modpacks.install(file, r.name ?: p.title, PackSource(format, p.title, r.version.versionNumber, p.platform, p.id, r.version.id), p.iconUrl) { s, f -> h.update(s, f) }
        } finally {
            file.delete()
        }
        onCreated(result.instance.id)
        if (result.manual.isEmpty()) return "Created ${result.instance.name}"
        // Files the pack left out and CurseForge wasn't asked about (no key) have their own card and launch check.
        result.manual.filter { it.sha1 != null }.takeIf { it.isNotEmpty() }?.let { _blocked.value = BlockedDownload(it, gameDir(result.instance)) }
        return "Created ${result.instance.name}; ${result.manual.size} files are still missing (see the instance's Content tab)"
    }

    /** Takes the files the player downloaded themselves. Only the exact files CurseForge lists are accepted. */
    suspend fun importBlocked(uris: List<Uri>) {
        val state = _blocked.value ?: return
        val problems = mutableListOf<String>()
        for (uri in uris) {
            val (name, file) = copyPicked(uri) ?: run { problems += "Couldn't open that file."; null } ?: continue
            val pack = state.pack
            if (pack != null) {
                val want = state.files.single()
                if (want.sha1 != null && !withContext(Dispatchers.IO) { file.sha1() }.equals(want.sha1, ignoreCase = true)) {
                    file.delete(); problems += "$name isn't ${want.fileName} as CurseForge lists it. Download that exact file."; continue
                }
                _blocked.value = null
                tasks.run("Installing ${pack.project.title}") { h -> try { createFrom(file, pack, h) } finally { _changes.update { it + 1 } } }
                return
            }
            val dir = state.gameDir ?: return
            try {
                when (val r = withContext(Dispatchers.IO) { ManualDownloads.import(dir, file, name) }) {
                    is ManualDownloads.Result.Added -> Unit
                    is ManualDownloads.Result.Different -> problems += "$name isn't the version CurseForge lists for ${r.file.title}. Download that exact file."
                    ManualDownloads.Result.Unknown -> problems += "$name isn't one of these files."
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                problems += e.message ?: e.toString()
            } finally {
                file.delete()
            }
        }
        val waiting = state.gameDir?.let { dir -> withContext(Dispatchers.IO) { ManualDownloads.list(dir) } } ?: state.files
        val left = state.files.filter { f -> state.pack != null || waiting.any { it.fileName == f.fileName && it.folder == f.folder } }
        _blocked.value = if (left.isEmpty()) null else state.copy(files = left, message = problems.joinToString("\n").ifBlank { null })
        _changes.update { it + 1 }
    }

    private suspend fun copyPicked(uri: Uri): Pair<String, File>? = withContext(Dispatchers.IO) {
        runCatching {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } ?: "file"
            val file = importTemp(name)
            context.contentResolver.openInputStream(uri)!!.use { i -> file.outputStream().use { i.copyTo(it) } }
            name to file
        }.getOrNull()
    }

    /** Imports a modpack or exported instance file the user picked. The file is deleted afterwards. */
    fun importPack(file: File, onCreated: (String) -> Unit = {}) {
        tasks.run("Importing ${file.name}") { h ->
            try {
                val r = modpacks.install(file) { s, p -> h.update(s, p) }
                onCreated(r.instance.id)
                if (r.manual.isEmpty()) "Created ${r.instance.name}" else "Created ${r.instance.name}; ${r.manual.size} files are still missing (see the instance's Content tab)"
            } finally {
                file.delete()
                _changes.update { it + 1 }
            }
        }
    }

    fun importTemp(name: String): File = File(paths.root, "cache/import/${InstanceFiles.safeName(name)}").also { it.parentFile?.mkdirs() }
}
