package dev.verdant.core.content

import dev.verdant.core.content.modpack.ManualDownloads
import dev.verdant.core.content.modpack.ManualFile
import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.isValid
import dev.verdant.core.repo.DISABLED
import dev.verdant.core.repo.InstanceFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The platforms content comes from. CurseForge needs the player's API key: [hasKey] is asked
 * every time, so adding or removing the key in Settings works without a restart.
 */
class ContentSources(val modrinth: ContentSource, private val curseforgeSource: ContentSource?, private val hasKey: () -> Boolean = { true }) {
    /** CurseForge, or null while there is no key. */
    val curseforge: ContentSource? get() = curseforgeSource?.takeIf { hasKey() }

    /** The platforms that can be used right now. */
    val available: List<Platform> get() = listOfNotNull(Platform.MODRINTH, curseforge?.let { Platform.CURSEFORGE })

    operator fun get(p: Platform): ContentSource = when (p) {
        Platform.MODRINTH -> modrinth
        Platform.CURSEFORGE -> curseforge ?: throw CurseForgeKeyProblem()
    }
}

/** Where content goes: an instance's game folder, its game version and loaders. */
data class InstallTarget(
    val gameDir: File,
    val mcVersion: String,
    /** Loader names the instance runs (see contentLoaders). */
    val loaders: List<String>,
    val type: ProjectType,
    /** World folder name, for data packs. */
    val world: String? = null,
) {
    val folder: String get() = type.folder(world)

    /** Loader filter used when looking up versions of this type. */
    val versionLoaders: List<String> get() = when (type) {
        ProjectType.MOD -> loaders
        ProjectType.DATAPACK -> listOf("datapack")
        else -> emptyList()
    }
}

data class PlanItem(
    val platform: Platform,
    val projectId: String,
    val title: String,
    val iconUrl: String?,
    val version: ProjectVersion,
    val file: VersionFile,
    val folder: String,
    val isDependency: Boolean,
    /** File of an older version of the same project, removed after the new one is in place. */
    val replaces: String? = null,
    val type: ProjectType = ProjectType.MOD,
    val slug: String = "",
) {
    /** The author doesn't allow downloads from other apps: the player downloads it on CurseForge's page. */
    val blocked: Boolean get() = file.url == null
}

/** The same mod, already in the instance from somewhere else ([platform] null: added by hand). */
data class PlanDuplicate(val title: String, val fileName: String, val platform: Platform?)

/** What an install left for the player: [blocked] files to download by hand, [notes] about copies turned off. */
data class InstallResult(val blocked: List<dev.verdant.core.content.modpack.ManualFile> = emptyList(), val notes: List<String> = emptyList())

/** A named project the plan mentions but won't install. */
data class PlanNote(val projectId: String, val title: String)

data class InstallPlan(
    val target: InstallTarget,
    val items: List<PlanItem>,
    /** Required dependencies with no version for this game version/loader. */
    val missing: List<PlanNote>,
    /** Optional dependencies, not installed automatically. */
    val optional: List<PlanNote>,
    /** Installed projects this one declares incompatible. */
    val conflicts: List<PlanNote>,
    /** This exact version is already installed. */
    val alreadyInstalled: Boolean,
    /** Warnings from the mod advice (mods known to fail on Android), filled in by the caller. */
    val advice: List<PlanAdvice> = emptyList(),
    /** Files of the same mod from another source, which this install replaces. */
    val duplicates: List<PlanDuplicate> = emptyList(),
    /** Turn off other copies of each installed mod (not for updates, which only touch their own files). */
    val checkCopies: Boolean = true,
) {
    /** Nothing to ask about: one file, no warnings. */
    val simple: Boolean get() = items.size == 1 && missing.isEmpty() && conflicts.isEmpty() && advice.isEmpty() && duplicates.isEmpty() && !alreadyInstalled
}

/** A warning about installing this project, with an optional Modrinth project to install instead. */
data class PlanAdvice(val title: String, val text: String, val alternativeSlug: String? = null, val alternativeName: String? = null)

/**
 * Turns "install project X" into a list of files (X plus its required dependencies, for the
 * instance's game version and loader) and downloads them, each checked against the SHA-1 the
 * platform publishes.
 */
class ContentInstaller(private val sources: ContentSources) {

    suspend fun plan(target: InstallTarget, project: ProjectSummary, chosen: ProjectVersion? = null): InstallPlan = withContext(Dispatchers.IO) {
        val src = sources[project.platform]
        val index = ContentIndex.read(target.gameDir)
        val root = chosen ?: src.versions(project.id, target.mcVersion, target.versionLoaders).best()
            ?: throw ContentException(
                "${project.title} has no version for Minecraft ${target.mcVersion}${target.versionLoaders.firstOrNull()?.let { " ($it)" } ?: ""}.",
                "Open the project's Versions tab to see what it supports, or pick another instance.",
            )
        val rootFile = root.primaryFile ?: throw ContentException("${project.title} ${root.versionNumber} has no file to download.")
        val folder = target.folder
        val installed = index.firstOrNull { it.platform == project.platform && it.projectId == project.id && it.folder == folder }
        val items = mutableListOf(
            PlanItem(project.platform, project.id, project.title, project.iconUrl, root, rootFile, folder, isDependency = false,
                replaces = installed?.fileName?.takeIf { it != InstanceFiles.safeName(rootFile.fileName) }, type = target.type, slug = project.slug)
        )
        val missing = mutableListOf<String>()
        val optional = mutableListOf<String>()
        val conflicts = mutableListOf<String>()
        val seen = mutableSetOf(project.id)
        val depFolder = if (target.type == ProjectType.MOD) "mods" else folder
        val present = if (target.type == ProjectType.MOD) SameMod.present(target.gameDir, index) else emptyList()
        // The same mod from the other platform or added by hand.
        val duplicates = present.filter { m -> !(m.entry?.platform == project.platform && m.entry.projectId == project.id) && SameMod.matches(m, project.title, project.slug) }
            .map { PlanDuplicate(it.entry?.title?.takeIf(String::isNotBlank) ?: project.title, it.fileName, it.entry?.platform) }
        val info = HashMap<String, ProjectSummary>()
        fun isInstalled(pid: String) = index.any { it.platform == project.platform && it.projectId == pid && it.folder == depFolder }

        // One level of dependencies at a time, so each level's names are fetched in one request.
        var level = listOf(root)
        var depth = 0
        while (level.isNotEmpty() && depth <= 8) {
            val required = LinkedHashMap<String, Dependency>()
            for (d in level.flatMap { it.dependencies }) when (d.type) {
                DependencyType.REQUIRED -> {
                    val pid = d.projectId ?: d.versionId?.let { v -> runCatching { src.version("", v).projectId }.getOrNull() } ?: continue
                    if (seen.add(pid) && !isInstalled(pid)) required[pid] = d
                }
                DependencyType.OPTIONAL -> d.projectId?.let { if (it !in seen && !isInstalled(it)) optional += it }
                DependencyType.INCOMPATIBLE -> d.projectId?.let { if (isInstalled(it)) conflicts += it }
                DependencyType.EMBEDDED -> Unit
            }
            if (required.isNotEmpty()) runCatching { src.projects(required.keys.toList()) }.getOrNull()?.forEach { info[it.id] = it }
            val next = mutableListOf<ProjectVersion>()
            for ((pid, d) in required) {
                // Already there from the other platform or by hand: a second copy would stop the game.
                if (info[pid]?.let { p -> present.any { SameMod.matches(it, p.title, p.slug) } } == true) continue
                val dv: ProjectVersion? = try {
                    if (d.versionId != null) src.version(pid, d.versionId) else src.versions(pid, target.mcVersion, target.versionLoaders).best()
                } catch (e: CurseForgeKeyProblem) { throw e } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                val file = dv?.primaryFile
                if (dv == null || file == null) { missing += pid; continue }
                if (File(target.gameDir, "$depFolder/${InstanceFiles.safeName(file.fileName)}").isFile) continue // added by hand earlier
                items += PlanItem(project.platform, pid, pid, null, dv, file, depFolder, isDependency = true, type = target.type, slug = info[pid]?.slug.orEmpty())
                next += dv
            }
            level = next
            depth++
        }

        // Names and icons for everything the user sees.
        val ids = (items.drop(1).map { it.projectId } + missing + optional + conflicts).distinct() - info.keys
        if (ids.isNotEmpty()) runCatching { src.projects(ids) }.getOrNull()?.forEach { info[it.id] = it }
        fun note(id: String) = PlanNote(id, info[id]?.title ?: id)
        InstallPlan(
            target = target,
            items = items.map { if (it.isDependency) it.copy(title = info[it.projectId]?.title ?: it.file.fileName, iconUrl = info[it.projectId]?.iconUrl) else it },
            missing = missing.distinct().map(::note),
            optional = optional.distinct().map(::note),
            conflicts = conflicts.distinct().map(::note),
            alreadyInstalled = installed?.versionId == root.id,
            duplicates = duplicates,
        )
    }

    /**
     * Downloads every item of [plan]; [onProgress] gets (done, total, current title). Files whose
     * author blocks other apps are not downloaded: they are listed in the result and wait in the
     * instance ([ManualDownloads]) until the player imports them.
     */
    suspend fun install(plan: InstallPlan, onProgress: (Int, Int, String) -> Unit = { _, _, _ -> }): InstallResult = withContext(Dispatchers.IO) {
        val gameDir = plan.target.gameDir
        val blocked = mutableListOf<ManualFile>()
        val notes = mutableListOf<String>()
        plan.items.forEachIndexed { i, item ->
            onProgress(i, plan.items.size, item.title)
            val url = item.file.url
            if (url == null) {
                blocked += ManualFile(
                    item.title, InstanceFiles.safeName(item.file.fileName), item.folder,
                    if (item.platform == Platform.CURSEFORGE) CurseForgeSource.filePage(item.type, item.slug, item.projectId, item.version.id) else "https://modrinth.com/project/${item.projectId}",
                    item.file.sha1, item.file.size, item.platform, item.projectId, item.version.id, item.version.versionNumber, item.iconUrl,
                    item.replaces ?: plan.duplicates.firstOrNull()?.fileName.takeIf { !item.isDependency },
                )
                return@forEachIndexed
            }
            val sha1 = item.file.sha1 ?: throw ContentException(
                "${item.title} has no published SHA-1, so the download can't be verified.",
                "Download it from the project page yourself and add it with Add from file.",
            )
            val name = InstanceFiles.safeName(item.file.fileName)
            if (plan.target.type == ProjectType.WORLD && !item.isDependency) {
                // A world zip becomes a new folder in saves/; an existing world is never written over.
                val zip = File(gameDir, ".verdant/tmp/$name")
                try {
                    Http.download(Mirrors.urlsFor(url), zip, sha1, item.file.size)
                    InstanceFiles.importWorld(gameDir, zip, name)
                } finally {
                    zip.delete()
                }
                return@forEachIndexed
            }
            val target = File(gameDir, "${item.folder}/$name")
            val fresh = !target.isValid(sha1)
            if (fresh) Http.download(Mirrors.urlsFor(url), target, sha1, item.file.size)
            File(gameDir, "${item.folder}/$name$DISABLED").takeIf { it.isFile }?.delete()
            item.replaces?.takeIf { it != name }?.let { old ->
                File(gameDir, "${item.folder}/$old").delete()
                File(gameDir, "${item.folder}/$old$DISABLED").delete()
            }
            if (!item.isDependency) plan.duplicates.filter { it.fileName != name }.forEach { d ->
                File(gameDir, "${item.folder}/${d.fileName}").delete()
                ContentIndex.remove(gameDir, item.folder, d.fileName)
            }
            if (plan.checkCopies && item.folder == "mods") {
                // Names can differ between platforms; the mod id inside the jar doesn't.
                val copies = SameMod.copiesOf(gameDir, name)
                if (copies.isNotEmpty() && item.isDependency && fresh) {
                    target.delete()
                    notes += "${item.title} was already there (${copies.first().name})"
                    return@forEachIndexed
                }
                copies.filter { SameMod.turnOff(it) }.forEach { notes += "turned off ${it.name}, another copy of ${item.title}" }
            }
            ContentIndex.put(
                gameDir,
                IndexEntry(
                    platform = item.platform, projectId = item.projectId, versionId = item.version.id,
                    versionNumber = item.version.versionNumber, folder = item.folder, fileName = name, sha1 = sha1,
                    title = item.title, iconUrl = item.iconUrl, url = url, size = item.file.size,
                ),
            )
        }
        ManualDownloads.add(gameDir, blocked)
        onProgress(plan.items.size, plan.items.size, "")
        InstallResult(blocked, notes)
    }
}
