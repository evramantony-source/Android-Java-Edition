package dev.verdant.core.content.modpack

import dev.verdant.core.content.ContentException
import dev.verdant.core.content.ContentIndex
import dev.verdant.core.content.ContentSources
import dev.verdant.core.content.CurseForgeSource
import dev.verdant.core.content.IndexEntry
import dev.verdant.core.content.Platform
import dev.verdant.core.content.modpack.Packs.text
import dev.verdant.core.install.GameInstaller
import dev.verdant.core.install.LenientJson
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.net.Http
import dev.verdant.core.net.Mirrors
import dev.verdant.core.net.isValid
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository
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
import java.util.zip.ZipFile

/** Result of a modpack install. [manual] lists files the user must download themselves. */
data class PackResult(val instance: Instance, val manual: List<ManualFile>)

/** A CurseForge file whose author blocks third-party downloads; [folder] is where it belongs. */
@Serializable
data class ManualFile(val title: String, val fileName: String, val folder: String, val pageUrl: String)

/** Where an instance came from, kept in `.verdant/pack.json` for updates and re-export. */
@Serializable
data class PackSource(val format: PackFormat, val name: String, val version: String? = null, val platform: Platform? = null, val projectId: String? = null, val versionId: String? = null)

/**
 * Creates an instance from a modpack file: Modrinth .mrpack, CurseForge zip, MultiMC/Prism
 * zip or a launcher export. Every downloaded file is checked against its SHA-1; paths that
 * would leave the instance folder are refused.
 */
class ModpackInstaller(
    private val paths: LauncherPaths,
    private val instances: InstanceRepository,
    private val sources: ContentSources,
    private val games: GameInstaller,
) {
    /** Reads [file] without changing anything. */
    suspend fun inspect(file: File): PackInfo = withContext(Dispatchers.IO) {
        ZipFile(file).use { zip ->
            when (Packs.detect(zip)) {
                PackFormat.MRPACK -> Packs.mrpackInfo(zip.text(Packs.MR_INDEX)).first
                PackFormat.CURSEFORGE -> Packs.curseForgeInfo(zip.text(Packs.CF_MANIFEST)).first
                PackFormat.MCBBS -> Packs.mcbbsInfo(mcbbsMeta(zip)).first
                PackFormat.MULTIMC -> {
                    val root = Packs.multiMcRoot(zip.entries().asSequence().map { it.name }.toList()).orEmpty()
                    Packs.multiMcInfo(zip.text("${root}mmc-pack.json"), zip.getEntry("${root}instance.cfg")?.let { zip.text(it.name) })
                }
                PackFormat.VERDANT -> {
                    val inst = LenientJson.decodeFromString(Instance.serializer(), zip.text(Packs.VERDANT_INSTANCE))
                    PackInfo(PackFormat.VERDANT, inst.name, null, null, inst.mcVersion, inst.loader, inst.loaderVersion, 0)
                }
            }
        }
    }

    /**
     * Installs [file] as a new instance named [name] (default: the pack's name). On failure the
     * half-made instance is removed. [onProgress] gets a stage text and a 0..1 fraction or null.
     */
    suspend fun install(
        file: File,
        name: String? = null,
        source: PackSource? = null,
        iconUrl: String? = null,
        onProgress: (String, Float?) -> Unit = { _, _ -> },
    ): PackResult = withContext(Dispatchers.IO) {
        val info = inspect(file)
        onProgress("Creating instance", null)
        val loaderVersion = resolveLoaderVersion(info.loader, info.mcVersion, info.loaderVersion)
        var inst = instances.create(name?.trim()?.ifEmpty { null } ?: info.name, info.mcVersion, info.mcVersion, info.loader, loaderVersion)
        inst = instances.update(inst.id) { it.copy(settings = it.settings.copy(versionIsolation = true)) } ?: inst
        val gameDir = paths.instanceDir(inst.id).also { it.mkdirs() }
        try {
            val manual = ZipFile(file).use { zip ->
                when (info.format) {
                    PackFormat.MRPACK -> { installMrpack(zip, gameDir, onProgress); emptyList() }
                    PackFormat.CURSEFORGE -> installCurseForge(zip, gameDir, onProgress)
                    PackFormat.MCBBS -> { val (i, m) = installMcbbs(zip, inst, gameDir, onProgress); inst = i; m }
                    PackFormat.MULTIMC -> { installMultiMc(zip, gameDir, onProgress); emptyList() }
                    PackFormat.VERDANT -> { inst = installVerdant(zip, inst, gameDir, onProgress); emptyList() }
                }
            }
            iconUrl?.let { url -> runCatching { Http.download(listOf(url), File(gameDir, "icon.png")); inst = instances.update(inst.id) { it.copy(iconPath = File(gameDir, "icon.png").absolutePath) } ?: inst } }
            File(gameDir, ".verdant").mkdirs()
            File(gameDir, ".verdant/pack.json").writeText(LenientJson.encodeToString(PackSource.serializer(), source ?: PackSource(info.format, info.name, info.version)))
            if (manual.isNotEmpty()) File(gameDir, MANUAL).writeText(LenientJson.encodeToString(ListSerializer(ManualFile.serializer()), manual))
            // Fetch the game and loader now so the first Play starts at once; Play repairs it if this fails.
            onProgress("Installing Minecraft ${info.mcVersion}", null)
            runCatching { inst = games.ensureInstalled(inst, false) { p -> onProgress(p.stage, if (p.total > 0) p.fraction else null) } }
            PackResult(inst, manual)
        } catch (e: Throwable) {
            runCatching { instances.delete(inst.id) }
            throw e
        }
    }

    companion object {
        private const val MANUAL = ".verdant/manual.json"

        /** Files still to be downloaded by hand; ones now present in the instance are dropped. */
        fun manualFiles(gameDir: File): List<ManualFile> {
            val f = File(gameDir, MANUAL)
            if (!f.isFile) return emptyList()
            val all = runCatching { LenientJson.decodeFromString(ListSerializer(ManualFile.serializer()), f.readText()) }.getOrDefault(emptyList())
            val left = all.filterNot { m -> File(gameDir, "${m.folder}/${m.fileName}").isFile || File(gameDir, "${m.folder}/${m.fileName}.disabled").isFile }
            if (left.size != all.size) runCatching { if (left.isEmpty()) f.delete() else f.writeText(LenientJson.encodeToString(ListSerializer(ManualFile.serializer()), left)) }
            return left
        }

        fun dismissManual(gameDir: File) = File(gameDir, MANUAL).delete()
    }

    private suspend fun resolveLoaderVersion(type: LoaderType, mc: String, v: String?): String? {
        if (type == LoaderType.VANILLA || v == null) return v
        val list = runCatching { games.loaderVersions(type, mc) }.getOrNull().orEmpty()
        return list.firstOrNull { it.version == v }?.version
            ?: list.firstOrNull { it.display == v || it.version.endsWith("-$v") || it.version.removeSuffix("-$mc").endsWith("-$v") }?.version
            ?: if (type == LoaderType.FORGE && !v.startsWith("$mc-")) "$mc-$v" else v
    }

    private suspend fun installMrpack(zip: ZipFile, gameDir: File, onProgress: (String, Float?) -> Unit) {
        val (_, files) = Packs.mrpackInfo(zip.text(Packs.MR_INDEX))
        val wanted = files.filterNot { it.clientUnsupported }
        val jobs = wanted.map { f ->
            val target = Packs.safeChild(gameDir, f.path) ?: throw ContentException("The pack wants to write outside its folder (${f.path}); it was not installed.")
            if (f.sha1.length != 40) throw ContentException("${f.path} has no SHA-1 in the pack, so it can't be verified.")
            val urls = f.urls.filter { u -> runCatching { java.net.URI(u) }.getOrNull()?.let { it.scheme == "https" && it.host in Packs.MRPACK_HOSTS } == true }
            if (urls.isEmpty()) throw ContentException("${f.path} comes from a site Modrinth packs may not use; it was not installed.")
            Triple(f, target, urls)
        }
        download(jobs.map { (f, target, urls) -> Dl(urls.flatMap { Mirrors.urlsFor(it) }.distinct(), target, f.sha1, f.size) }, onProgress)
        jobs.forEach { (f, target, urls) ->
            val ids = urls.firstNotNullOfOrNull(Packs::modrinthIds) ?: return@forEach
            val folder = target.parentFile!!.relativeTo(gameDir).invariantSeparatorsPath
            ContentIndex.put(gameDir, IndexEntry(Platform.MODRINTH, ids.first, ids.second, "", folder, target.name, f.sha1, target.nameWithoutExtension, null, urls.first(), f.size))
        }
        onProgress("Copying pack files", null)
        extract(zip, "overrides/", gameDir)
        extract(zip, "client-overrides/", gameDir)
    }

    private suspend fun installCurseForge(zip: ZipFile, gameDir: File, onProgress: (String, Float?) -> Unit): List<ManualFile> {
        val (_, files, overrides) = Packs.curseForgeInfo(zip.text(Packs.CF_MANIFEST))
        val cf = sources.curseforge as? CurseForgeSource ?: throw ContentException(
            "CurseForge modpacks need CurseForge access, which this build doesn't have.",
            "Use the Modrinth version of the pack, or build the launcher with the CURSEFORGE_API_KEY secret (docs/BUILD.md).",
        )
        val wanted = files.filter { it.required }
        onProgress("Reading the pack's file list", null)
        val infos = cf.files(wanted.map { it.fileId }).associateBy { it.id }
        val projects = cf.projects(wanted.map { it.projectId.toString() }).associateBy { it.id }
        val manual = mutableListOf<ManualFile>()
        val jobs = mutableListOf<Pair<Dl, IndexEntry>>()
        for (w in wanted) {
            val v = infos[w.fileId.toString()] ?: throw ContentException("CurseForge no longer has file ${w.fileId} of project ${w.projectId}.")
            val f = v.primaryFile ?: continue
            val project = projects[w.projectId.toString()]
            val folder = when (project?.type) {
                dev.verdant.core.content.ProjectType.RESOURCE_PACK -> "resourcepacks"
                dev.verdant.core.content.ProjectType.SHADER -> "shaderpacks"
                else -> "mods"
            }
            val name = dev.verdant.core.repo.InstanceFiles.safeName(f.fileName)
            val title = project?.title ?: name
            if (f.url == null) {
                manual += ManualFile(title, name, folder, "https://www.curseforge.com/minecraft/mc-mods/${project?.slug ?: w.projectId}/files/${w.fileId}")
                continue
            }
            val sha1 = f.sha1 ?: throw ContentException("$title has no SHA-1 on CurseForge, so it can't be verified.")
            jobs += Dl(listOf(f.url), File(gameDir, "$folder/$name"), sha1, f.size) to
                IndexEntry(Platform.CURSEFORGE, w.projectId.toString(), w.fileId.toString(), v.versionNumber, folder, name, sha1, title, project?.iconUrl, f.url, f.size)
        }
        download(jobs.map { it.first }, onProgress)
        jobs.forEach { ContentIndex.put(gameDir, it.second) }
        onProgress("Copying pack files", null)
        extract(zip, overrides.trimEnd('/') + "/", gameDir)
        return manual
    }

    /** MCBBS packs carry their files in overrides/; the launch settings go to the instance (Zalith's MCBBSPack). */
    private suspend fun installMcbbs(zip: ZipFile, inst: Instance, gameDir: File, onProgress: (String, Float?) -> Unit): Pair<Instance, List<ManualFile>> {
        val meta = mcbbsMeta(zip)
        val (info, launch) = Packs.mcbbsInfo(meta)
        onProgress("Copying pack files", null)
        extract(zip, "overrides/", gameDir)
        val updated = instances.update(inst.id) {
            it.copy(settings = it.settings.copy(
                jvmArgs = launch.jvmArgs ?: it.settings.jvmArgs,
                gameArgs = launch.gameArgs ?: it.settings.gameArgs,
                ramMb = launch.minMemoryMb?.coerceAtLeast(1024) ?: it.settings.ramMb,
            ))
        } ?: inst
        // OptiFine next to a mod loader runs as a mod; the instance page's "Add OptiFine" fetches it.
        val optiFine = Packs.mcbbsOptiFine(meta)?.takeIf { info.loader != LoaderType.OPTIFINE }
        val manual = listOfNotNull(optiFine?.let { ManualFile("OptiFine ${it.replace('_', ' ')}", "OptiFine_${info.mcVersion}_$it.jar", "mods", "https://optifine.net/downloads") })
        return updated to manual
    }

    private fun mcbbsMeta(zip: ZipFile): String = if (zip.getEntry(Packs.MCBBS_META) != null) zip.text(Packs.MCBBS_META) else zip.text(Packs.CF_MANIFEST)

    private fun installMultiMc(zip: ZipFile, gameDir: File, onProgress: (String, Float?) -> Unit) {
        val root = Packs.multiMcRoot(zip.entries().asSequence().map { it.name }.toList()).orEmpty()
        onProgress("Copying instance files", null)
        val prefix = listOf("$root.minecraft/", "${root}minecraft/").firstOrNull { p -> zip.entries().asSequence().any { it.name.startsWith(p) } }
        if (prefix != null) extract(zip, prefix, gameDir)
    }

    private suspend fun installVerdant(zip: ZipFile, inst: Instance, gameDir: File, onProgress: (String, Float?) -> Unit): Instance {
        onProgress("Copying instance files", null)
        val src = LenientJson.decodeFromString(Instance.serializer(), zip.text(Packs.VERDANT_INSTANCE))
        extract(zip, "game/", gameDir)
        return instances.update(inst.id) { it.copy(settings = src.settings.copy(versionIsolation = true), group = src.group) } ?: inst
    }

    private data class Dl(val urls: List<String>, val target: File, val sha1: String, val size: Long)

    private suspend fun download(jobs: List<Dl>, onProgress: (String, Float?) -> Unit) = coroutineScope {
        val done = AtomicInteger()
        val gate = Semaphore(8)
        onProgress("Downloading mods 0/${jobs.size}", 0f)
        jobs.map { j ->
            async {
                gate.withPermit {
                    if (!j.target.isValid(j.sha1, j.size)) Http.download(j.urls, j.target, j.sha1, j.size)
                    val d = done.incrementAndGet()
                    onProgress("Downloading mods $d/${jobs.size}", d.toFloat() / jobs.size.coerceAtLeast(1))
                }
            }
        }.awaitAll()
    }

    /** Copies every entry under [prefix] into [dest], refusing paths that leave it. */
    private fun extract(zip: ZipFile, prefix: String, dest: File) {
        zip.entries().asSequence().filter { it.name.startsWith(prefix) && it.name.length > prefix.length }.forEach { e ->
            val target = Packs.safeChild(dest, e.name.removePrefix(prefix)) ?: throw ContentException("The pack wants to write outside its folder (${e.name}); it was not installed.")
            if (e.isDirectory) target.mkdirs()
            else {
                target.parentFile?.mkdirs()
                zip.getInputStream(e).use { input -> target.outputStream().use { input.copyTo(it) } }
            }
        }
    }
}
