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
import javax.inject.Inject
import javax.inject.Singleton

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
) {
    private val _changes = MutableStateFlow(0)
    /** Bumped whenever an install finishes, so pages refresh their "Installed" marks. */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    /** Project ids being installed right now. */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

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
                installer.install(plan) { done, total, name -> h.update(name, if (total > 0) done.toFloat() / total else null) }
                if (plan.items.size == 1) "Installed" else "Installed with ${plan.items.size - 1} dependencies"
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
                val url = file.url ?: throw ContentException(
                    "The author of ${project.title} doesn't allow downloads from other apps.",
                    "Download the pack from CurseForge in a browser, then use Import in the Library.",
                )
                val sha1 = file.sha1 ?: throw ContentException("${project.title} has no published SHA-1, so it can't be verified.")
                val tmp = File(paths.root, "cache/modpacks/${InstanceFiles.safeName(file.fileName)}")
                h.update("Downloading ${file.fileName}")
                Http.download(Mirrors.urlsFor(url), tmp, sha1, file.size)
                val format = if (project.platform == Platform.MODRINTH) PackFormat.MRPACK else PackFormat.CURSEFORGE
                val result = try {
                    modpacks.install(tmp, name ?: project.title, PackSource(format, project.title, v.versionNumber, project.platform, project.id, v.id), project.iconUrl) { s, p -> h.update(s, p) }
                } finally {
                    tmp.delete()
                }
                onCreated(result.instance.id)
                if (result.manual.isEmpty()) "Created ${result.instance.name}"
                else "Created ${result.instance.name}; ${result.manual.size} files must be downloaded by hand (see the instance)"
            } finally {
                _busy.update { it - project.id }
                _changes.update { it + 1 }
            }
        }
    }

    /** Imports a modpack or exported instance file the user picked. The file is deleted afterwards. */
    fun importPack(file: File, onCreated: (String) -> Unit = {}) {
        tasks.run("Importing ${file.name}") { h ->
            try {
                val r = modpacks.install(file) { s, p -> h.update(s, p) }
                onCreated(r.instance.id)
                if (r.manual.isEmpty()) "Created ${r.instance.name}" else "Created ${r.instance.name}; ${r.manual.size} files must be downloaded by hand (see the instance)"
            } finally {
                file.delete()
                _changes.update { it + 1 }
            }
        }
    }

    fun importTemp(name: String): File = File(paths.root, "cache/import/${InstanceFiles.safeName(name)}").also { it.parentFile?.mkdirs() }
}
