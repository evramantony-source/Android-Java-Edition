package dev.verdant.core.content

import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.isValid
import dev.verdant.core.repo.DISABLED
import dev.verdant.core.repo.InstanceFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Every platform the build can use. CurseForge is null without an API key. */
class ContentSources(val modrinth: ContentSource, val curseforge: ContentSource?) {
    val available: List<Platform> get() = listOfNotNull(Platform.MODRINTH, curseforge?.let { Platform.CURSEFORGE })

    operator fun get(p: Platform): ContentSource = when (p) {
        Platform.MODRINTH -> modrinth
        Platform.CURSEFORGE -> curseforge ?: throw ContentException(
            "CurseForge isn't available in this build.",
            "Use Modrinth, or build the launcher with the CURSEFORGE_API_KEY secret (docs/BUILD.md).",
        )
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
)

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
)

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
                replaces = installed?.fileName?.takeIf { it != InstanceFiles.safeName(rootFile.fileName) })
        )
        val missing = mutableListOf<String>()
        val optional = mutableListOf<String>()
        val conflicts = mutableListOf<String>()
        val seen = mutableSetOf(project.id)
        val depFolder = if (target.type == ProjectType.MOD) "mods" else folder
        fun isInstalled(pid: String) = index.any { it.platform == project.platform && it.projectId == pid && it.folder == depFolder }

        val queue = ArrayDeque(listOf(root to 0))
        while (queue.isNotEmpty()) {
            val (v, depth) = queue.removeFirst()
            for (d in v.dependencies) {
                when (d.type) {
                    DependencyType.REQUIRED -> {
                        val dv: ProjectVersion? = runCatching {
                            when {
                                d.versionId != null -> src.version(d.projectId.orEmpty(), d.versionId)
                                d.projectId != null -> src.versions(d.projectId, target.mcVersion, target.versionLoaders).best()
                                else -> null
                            }
                        }.getOrNull()
                        val pid = d.projectId ?: dv?.projectId ?: continue
                        if (!seen.add(pid) || isInstalled(pid)) continue
                        val file = dv?.primaryFile
                        if (dv == null || file == null) { missing += pid; continue }
                        if (File(target.gameDir, "$depFolder/${InstanceFiles.safeName(file.fileName)}").isFile) continue // added by hand earlier
                        items += PlanItem(project.platform, pid, pid, null, dv, file, depFolder, isDependency = true)
                        if (depth < 8) queue += dv to depth + 1
                    }
                    DependencyType.OPTIONAL -> d.projectId?.let { if (it !in seen && !isInstalled(it)) optional += it }
                    DependencyType.INCOMPATIBLE -> d.projectId?.let { if (isInstalled(it)) conflicts += it }
                    DependencyType.EMBEDDED -> Unit
                }
            }
        }

        // Names and icons for everything the user sees.
        val ids = (items.drop(1).map { it.projectId } + missing + optional + conflicts).distinct()
        val info = if (ids.isEmpty()) emptyMap() else runCatching { src.projects(ids).associateBy { it.id } }.getOrDefault(emptyMap())
        fun note(id: String) = PlanNote(id, info[id]?.title ?: id)
        InstallPlan(
            target = target,
            items = items.map { if (it.isDependency) it.copy(title = info[it.projectId]?.title ?: it.file.fileName, iconUrl = info[it.projectId]?.iconUrl) else it },
            missing = missing.distinct().map(::note),
            optional = optional.distinct().map(::note),
            conflicts = conflicts.distinct().map(::note),
            alreadyInstalled = installed?.versionId == root.id,
        )
    }

    /** Downloads every item of [plan]; [onProgress] gets (done, total, current title). */
    suspend fun install(plan: InstallPlan, onProgress: (Int, Int, String) -> Unit = { _, _, _ -> }) = withContext(Dispatchers.IO) {
        val gameDir = plan.target.gameDir
        plan.items.forEachIndexed { i, item ->
            onProgress(i, plan.items.size, item.title)
            val url = item.file.url ?: throw ContentException(
                "The author of ${item.title} doesn't allow downloads from other apps.",
                "Download ${item.file.fileName} from CurseForge in a browser, then add it with Add from file on the instance's Content tab.",
            )
            val sha1 = item.file.sha1 ?: throw ContentException(
                "${item.title} has no published SHA-1, so the download can't be verified.",
                "Download it from the project page yourself and add it with Add from file.",
            )
            val name = InstanceFiles.safeName(item.file.fileName)
            val target = File(gameDir, "${item.folder}/$name")
            if (!target.isValid(sha1, item.file.size)) {
                Http.download(Mirrors.urlsFor(url), target, sha1, item.file.size)
            }
            File(gameDir, "${item.folder}/$name$DISABLED").takeIf { it.isFile }?.delete()
            item.replaces?.takeIf { it != name }?.let { old ->
                File(gameDir, "${item.folder}/$old").delete()
                File(gameDir, "${item.folder}/$old$DISABLED").delete()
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
        onProgress(plan.items.size, plan.items.size, "")
    }
}
