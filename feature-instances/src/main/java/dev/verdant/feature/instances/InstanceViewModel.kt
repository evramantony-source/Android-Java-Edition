package dev.verdant.feature.instances

import dev.verdant.core.content.modpack.ModpackExporter
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.install.VersionCatalog
import dev.verdant.core.launch.LaunchController
import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.Instance
import dev.verdant.core.model.InstanceSettings
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.ContentFile
import dev.verdant.core.repo.ContentKind
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.repo.LogFile
import dev.verdant.core.repo.ServerEntry
import dev.verdant.core.repo.WorldInfo
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.core.tasks.TaskQueue
import dev.verdant.engine.api.RendererCatalog
import dev.verdant.engine.api.RendererInfo
import dev.verdant.engine.api.RuntimeInfo
import dev.verdant.engine.api.RuntimeManager
import dev.verdant.core.content.contentLoaders
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class InstanceUi(
    val kind: ContentKind = ContentKind.MODS,
    val content: List<ContentFile> = emptyList(),
    val worlds: List<WorldInfo> = emptyList(),
    val servers: List<ServerEntry> = emptyList(),
    val logs: List<LogFile> = emptyList(),
    val openLog: LogFile? = null,
    val logText: String = "",
    val runtimes: List<RuntimeInfo> = emptyList(),
    val renderers: List<RendererInfo> = emptyList(),
    val recommended: Set<String> = emptySet(),
    /** A newer loader build than the instance's, when there is one. */
    val loaderOffer: LoaderOffer? = null,
    val drivers: List<dev.verdant.engine.api.DriverChoice> = emptyList(),
    val releases: List<String> = emptyList(),
    val loaderVersions: List<dev.verdant.core.install.loader.LoaderVersion> = emptyList(),
    val message: String? = null,
    val deleted: Boolean = false,
    /** Display names, versions and icons for content files, by path. */
    val meta: Map<String, ItemMeta> = emptyMap(),
    /** Modpack files the user still has to download by hand. */
    val manual: List<dev.verdant.core.content.modpack.ManualFile> = emptyList(),
    val canFetchPackFiles: Boolean = false,
    val screenshots: List<File> = emptyList(),
    /** World whose data packs are open, and its packs. */
    val datapackWorld: WorldInfo? = null,
    val datapacks: List<ContentFile> = emptyList(),
    /** OptiFine builds offered as a Forge mod; null while the picker is closed. */
    val optiFineBuilds: List<dev.verdant.core.install.loader.OptiFineBuild>? = null,
    val optiFineLoading: Boolean = false,
)

/** What the Content tab shows for a file: from the platform it came from, else from the jar. */
data class UpdatesUi(
    val checking: Boolean = false,
    val list: List<dev.verdant.core.content.ContentUpdate> = emptyList(),
    val error: String? = null,
    /** CurseForge files that couldn't be checked (no key, or CurseForge didn't answer). */
    val unchecked: Int = 0,
)

data class ItemMeta(val title: String, val version: String?, val icon: ByteArray?, val iconUrl: String?, val description: String?) {
    override fun equals(other: Any?) = other is ItemMeta && other.title == title && other.version == version && other.iconUrl == iconUrl && (other.icon?.size == icon?.size)
    override fun hashCode() = title.hashCode() * 31 + (version?.hashCode() ?: 0)
}

/** "Update loader": the build to change to, and what's known against the current one. */
data class LoaderOffer(val version: String, val display: String, val problem: dev.verdant.core.install.loader.LoaderProblem?)

@HiltViewModel
class InstanceViewModel @Inject constructor(
    savedState: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val repo: InstanceRepository,
    private val settings: SettingsRepository,
    val launcher: LaunchController,
    private val runtimeManager: RuntimeManager,
    private val rendererCatalog: RendererCatalog,
    private val installer: VanillaInstaller,
    private val catalog: VersionCatalog,
    private val tasks: TaskQueue,
    private val gameInstaller: dev.verdant.core.install.GameInstaller,
    private val optiFine: dev.verdant.core.install.loader.OptiFineProvider,
    private val layoutStore: dev.verdant.controls.LayoutStore,
    private val backupStore: dev.verdant.core.backup.BackupStore,
    private val updateChecker: dev.verdant.core.content.UpdateChecker,
    private val paths: dev.verdant.core.paths.LauncherPaths,
    private val compat: dev.verdant.core.compat.CompatStore,
    val modFixer: dev.verdant.feature.modadvice.ModFixer,
    private val packFiles: dev.verdant.core.content.modpack.PackFiles,
) : ViewModel() {
    /** Local server (Settings → Features) is on. */
    val serverOn: StateFlow<Boolean> = settings.settings
        .map { dev.verdant.core.settings.Feature.enabled(it, dev.verdant.core.settings.Feature.LOCAL_SERVER) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Smart mod advice (Settings → Features) is on. */
    val modAdviceOn: StateFlow<Boolean> = settings.settings
        .map { dev.verdant.core.settings.Feature.enabled(it, dev.verdant.core.settings.Feature.MOD_ADVICE) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** The Android list from compat/overrides.json (downloaded copy, else the built-in one). */
    fun androidMods(): List<dev.verdant.core.compat.AndroidMod> = runCatching { compat.current().androidMods }.getOrDefault(emptyList())

    /** Applies a renderer fix from the mod check to this instance. */
    fun useRenderer(id: String) = viewModelScope.launch { repo.update(this@InstanceViewModel.id) { it.copy(settings = it.settings.copy(renderer = id)) } }

    /** Mod profiles (Settings → Features) are on. */
    val modProfilesOn: StateFlow<Boolean> = settings.settings
        .map { dev.verdant.core.settings.Feature.enabled(it, dev.verdant.core.settings.Feature.MOD_PROFILES) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Controller profiles for the per-instance choice (controller presets feature), null when it is off. */
    val padProfiles: StateFlow<List<dev.verdant.feature.gamepad.PadProfile>?> = settings.settings
        .map { s -> if (dev.verdant.core.settings.Feature.enabled(s, dev.verdant.core.settings.Feature.CONTROLLER_PRESETS))
            withContext(Dispatchers.IO) { dev.verdant.feature.gamepad.PadProfileStore.inControls(paths.controls).load().all } else null }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Control layouts for the per-instance layout choice. */
    private val _layouts = kotlinx.coroutines.flow.MutableStateFlow<List<dev.verdant.controls.LayoutEntry>>(emptyList())
    val layouts: StateFlow<List<dev.verdant.controls.LayoutEntry>> = _layouts

    fun refreshLayouts() {
        viewModelScope.launch { _layouts.value = withContext(Dispatchers.IO) { runCatching { layoutStore.list() }.getOrDefault(emptyList()) } }
    }

    val id: String = checkNotNull(savedState["id"])
    val instance: StateFlow<Instance?> = repo.instances.map { l -> l.firstOrNull { it.id == id } ?: repo.get(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repo.get(id))
    val global: StateFlow<GlobalGameSettings> = settings.settings.map { it.game }.stateIn(viewModelScope, SharingStarted.Eagerly, GlobalGameSettings())
    private val _ui = MutableStateFlow(InstanceUi())
    val ui: StateFlow<InstanceUi> = _ui.asStateFlow()
    private var logJob: Job? = null

    init {
        refreshAll()
        refreshLayouts()
        // A build that doesn't work (or was picked by mistake) shows on the instance page straight away.
        viewModelScope.launch {
            val inst = instance.value ?: return@launch
            val v = inst.loaderVersion ?: return@launch
            if (withContext(Dispatchers.IO) { runCatching { gameInstaller.loaderProblem(inst.loader, inst.mcVersion, v) }.getOrNull() } == null) return@launch
            // Offline there is nothing to offer here; the check before launch still stops a build that can't work.
            val list = try { gameInstaller.loaderVersions(inst.loader, inst.mcVersion) } catch (e: CancellationException) { throw e } catch (_: Exception) { return@launch }
            _ui.update { it.copy(loaderVersions = list) }
            refreshLoaderOffer()
        }
        viewModelScope.launch {
            val mc = instance.value?.mcVersion ?: return@launch
            val (all, rec) = withContext(Dispatchers.IO) { rendererCatalog.renderers() to rendererCatalog.recommendedRenderers(mc) }
            val runtimes = withContext(Dispatchers.IO) { runCatching { runtimeManager.runtimes() }.getOrDefault(emptyList()) }
            val drivers = withContext(Dispatchers.IO) { rendererCatalog.drivers() }
            _ui.update { it.copy(renderers = rec + all.filter { r -> rec.none { x -> x.id == r.id } }, recommended = rec.map { r -> r.id }.toSet(), runtimes = runtimes, drivers = drivers) }
        }
    }

    private suspend fun gameDir(): File? {
        val inst = instance.value ?: return null
        return repo.gameDirFor(inst, settings.current().game)
    }

    fun refreshAll() = viewModelScope.launch { refreshContentNow(); refreshWorldsNow(); refreshLogsNow(); refreshScreenshotsNow() }

    fun setKind(k: ContentKind) { _ui.update { it.copy(kind = k) }; viewModelScope.launch { refreshContentNow() } }

    private suspend fun refreshContentNow() {
        val dir = gameDir() ?: return
        val kind = _ui.value.kind
        val (content, meta, manual) = withContext(Dispatchers.IO) {
            val files = InstanceFiles.content(dir, kind)
            val index = dev.verdant.core.content.ContentIndex.read(dir).filter { it.folder == kind.folder }.associateBy { it.fileName }
            val meta = files.associate { f ->
                val e = index[f.displayName]
                val jar = if (kind == ContentKind.MODS && f.file.isFile) dev.verdant.core.repo.ModMetadata.read(f.file) else null
                f.file.path to ItemMeta(
                    title = e?.title?.takeIf { it.isNotBlank() } ?: jar?.name ?: f.displayName,
                    version = e?.versionNumber?.takeIf { it.isNotBlank() } ?: jar?.version,
                    icon = jar?.icon, iconUrl = e?.iconUrl, description = jar?.description,
                )
            }
            Triple(files, meta, dev.verdant.core.content.modpack.ModpackInstaller.manualFiles(dir))
        }
        _ui.update { it.copy(content = content, meta = meta, manual = manual, canFetchPackFiles = packFiles.canFetch(manual)) }
    }

    /** Opens the "Add OptiFine" picker (Forge instances use OptiFine as a mod). */
    fun openOptiFine() = io {
        val mc = instance.value?.mcVersion ?: return@io
        _ui.update { it.copy(optiFineBuilds = emptyList(), optiFineLoading = true) }
        try {
            val list = optiFine.buildsFor(mc)
            _ui.update { it.copy(optiFineBuilds = list, optiFineLoading = false) }
        } catch (e: Exception) {
            _ui.update { it.copy(optiFineBuilds = null, optiFineLoading = false) }
            throw e
        }
    }

    fun closeOptiFine() = _ui.update { it.copy(optiFineBuilds = null) }

    fun addOptiFineMod(build: dev.verdant.core.install.loader.OptiFineBuild) {
        val inst = instance.value ?: return
        closeOptiFine()
        tasks.run("Adding OptiFine ${build.display} to ${inst.name}") { h ->
            val dir = repo.gameDirFor(inst, settings.current().game)
            val cached = File(context.cacheDir, "optifine/${build.fileName}")
            optiFine.download(build, cached) { p -> h.update(p.stage) }
            withContext(Dispatchers.IO) {
                File(dir, "mods").mkdirs()
                cached.copyTo(File(dir, "mods/OptiFine_${build.mc}_${build.edition}.jar"), overwrite = true)
            }
            refreshContentNow()
            "Added to mods"
        }
    }

    /** Gets the files a pack couldn't include from CurseForge, with the saved key. */
    fun fetchPackFiles() {
        val inst = instance.value ?: return
        tasks.run("Getting ${inst.name}'s files from CurseForge") { h ->
            val dir = repo.gameDirFor(inst, settings.current().game)
            val added = try { packFiles.fetch(dir) { text, p -> h.update(text, p) } } finally { refreshContentNow() }
            val left = _ui.value.manual.size
            if (left == 0) "Added $added files" else "Added $added files; $left must be downloaded by hand"
        }
    }

    /** Takes files the player downloaded themselves; only the exact files the pack or mod needs are accepted. */
    fun importManual(uris: List<Uri>) = io {
        val dir = gameDir() ?: return@io
        val problems = mutableListOf<String>()
        for (uri in uris) {
            val name = displayName(uri) ?: "file"
            val tmp = copyToTemp(uri, name)
            try {
                when (val r = withContext(Dispatchers.IO) { dev.verdant.core.content.modpack.ManualDownloads.import(dir, tmp, name) }) {
                    is dev.verdant.core.content.modpack.ManualDownloads.Result.Added -> Unit
                    is dev.verdant.core.content.modpack.ManualDownloads.Result.Different -> problems += "$name isn't the version listed for ${r.file.title}. Download that exact file."
                    dev.verdant.core.content.modpack.ManualDownloads.Result.Unknown -> problems += "$name isn't one of the files listed here."
                }
            } finally {
                tmp.delete()
            }
        }
        refreshContentNow()
        if (problems.isNotEmpty()) _ui.update { it.copy(message = problems.joinToString("\n")) }
    }

    fun dismissManual() = io { gameDir()?.let { withContext(Dispatchers.IO) { dev.verdant.core.content.modpack.ModpackInstaller.dismissManual(it) } }; refreshContentNow() }

    private suspend fun refreshScreenshotsNow() {
        val dir = gameDir() ?: return
        _ui.update { it.copy(screenshots = withContext(Dispatchers.IO) { InstanceFiles.screenshots(dir) }) }
    }

    fun refreshScreenshots() = io { refreshScreenshotsNow() }

    fun deleteScreenshot(f: File) = io { withContext(Dispatchers.IO) { f.delete() }; refreshScreenshotsNow() }

    /** Copies a picked document into the launcher's cache so zip code can read it. */
    private suspend fun copyToTemp(uri: Uri, fallback: String): File = withContext(Dispatchers.IO) {
        val name = InstanceFiles.safeName(displayName(uri) ?: fallback)
        val f = File(context.cacheDir, "import/$name").apply { parentFile?.mkdirs() }
        (context.contentResolver.openInputStream(uri) ?: error("Couldn't open the file.")).use { i -> f.outputStream().use { i.copyTo(it) } }
        f
    }

    fun importWorld(uri: Uri) = io {
        val dir = gameDir() ?: return@io
        val tmp = copyToTemp(uri, "world.zip")
        try { withContext(Dispatchers.IO) { InstanceFiles.importWorld(dir, tmp, tmp.name) } } finally { tmp.delete() }
        refreshWorldsNow()
    }

    fun openDatapacks(w: WorldInfo?) = io {
        _ui.update { it.copy(datapackWorld = w, datapacks = emptyList()) }
        if (w != null) refreshDatapacksNow()
    }

    private suspend fun refreshDatapacksNow() {
        val w = _ui.value.datapackWorld ?: return
        _ui.update { it.copy(datapacks = withContext(Dispatchers.IO) { InstanceFiles.content(w.folder, ContentKind.DATAPACKS) }) }
    }

    fun addDatapacks(uris: List<Uri>) = io {
        val w = _ui.value.datapackWorld ?: return@io
        withContext(Dispatchers.IO) {
            uris.forEach { uri -> context.contentResolver.openInputStream(uri)?.let { InstanceFiles.import(w.folder, ContentKind.DATAPACKS, displayName(uri) ?: "datapack.zip", it) } }
        }
        refreshDatapacksNow()
    }

    fun toggleDatapack(item: ContentFile) = io { withContext(Dispatchers.IO) { InstanceFiles.setEnabled(item, !item.enabled) }; refreshDatapacksNow() }

    fun deleteDatapack(item: ContentFile) = io { withContext(Dispatchers.IO) { InstanceFiles.delete(item) }; refreshDatapacksNow() }

    /** Writes the instance to [uri] in [format]. Runs as a task. */
    fun export(uri: Uri, format: ExportFormat, version: String, includeWorlds: Boolean) {
        val inst = instance.value ?: return
        tasks.run("Exporting ${inst.name}") { h ->
            val dir = repo.gameDirFor(inst, settings.current().game)
            h.update("Packing files")
            val opt = ModpackExporter.Options(includeWorlds = includeWorlds)
            val v = version.ifBlank { "1.0.0" }
            withContext(Dispatchers.IO) {
                (context.contentResolver.openOutputStream(uri) ?: error("Couldn't write the file.")).use { out ->
                    when (format) {
                        ExportFormat.MRPACK -> ModpackExporter.exportMrpack(inst, dir, out, v, null, opt)
                        ExportFormat.CURSEFORGE -> ModpackExporter.exportCurseForge(inst, dir, out, v, "", opt)
                        ExportFormat.MULTIMC -> ModpackExporter.exportMultiMc(inst, dir, out, opt)
                        ExportFormat.ZIP -> ModpackExporter.exportZip(inst, dir, out, opt)
                    }
                }
            }
            "Exported"
        }
    }

    private suspend fun refreshWorldsNow() {
        val dir = gameDir() ?: return
        val (w, s) = withContext(Dispatchers.IO) { InstanceFiles.worlds(dir) to InstanceFiles.servers(dir) }
        _ui.update { it.copy(worlds = w, servers = s) }
    }

    private suspend fun refreshLogsNow() {
        val dir = gameDir() ?: return
        _ui.update { it.copy(logs = withContext(Dispatchers.IO) { InstanceFiles.logs(dir) }) }
    }

    private fun io(block: suspend () -> Unit) = viewModelScope.launch {
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { _ui.update { it.copy(message = e.message ?: e.toString()) } }
    }

    fun toggle(item: ContentFile) = io { withContext(Dispatchers.IO) { InstanceFiles.setEnabled(item, !item.enabled) }; refreshContentNow() }

    fun deleteContent(item: ContentFile) = io {
        val dir = gameDir()
        withContext(Dispatchers.IO) {
            InstanceFiles.delete(item)
            dir?.let { dev.verdant.core.content.ContentIndex.remove(it, item.kind.folder, item.file.name) }
        }
        refreshContentNow()
    }

    fun importContent(uris: List<Uri>) = io {
        val dir = gameDir() ?: return@io
        val kind = _ui.value.kind
        withContext(Dispatchers.IO) {
            uris.forEach { uri ->
                val name = displayName(uri) ?: "file.${kind.extensions.first()}"
                context.contentResolver.openInputStream(uri)?.let { InstanceFiles.import(dir, kind, name, it) }
            }
        }
        refreshContentNow()
    }

    private fun displayName(uri: Uri): String? = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }

    fun deleteWorld(w: WorldInfo) = io { withContext(Dispatchers.IO) { w.folder.deleteRecursively() }; refreshWorldsNow() }

    fun refreshLogs() = io { refreshLogsNow() }

    /** Opens a log; the game's latest logs keep updating while this instance is running. */
    fun openLog(log: LogFile?) {
        logJob?.cancel()
        _ui.update { it.copy(openLog = log, logText = "") }
        if (log == null) return
        logJob = viewModelScope.launch {
            while (isActive) {
                val text = withContext(Dispatchers.IO) { runCatching { InstanceFiles.readLog(log.file) }.getOrElse { e -> e.message ?: "" } }
                _ui.update { it.copy(logText = text) }
                val live = !log.crash && log.file.name.endsWith("latest.log") && launcher.running.value == id
                if (!live) break
                delay(1500)
            }
        }
    }

    fun update(transform: (InstanceSettings) -> InstanceSettings) = io { repo.update(id) { it.copy(settings = transform(it.settings)) } }

    fun rename(name: String) = io { repo.rename(id, name) }

    fun setGroup(group: String) = io { repo.update(id) { it.copy(group = group.trim().ifEmpty { null }) } }

    fun setIcon(uri: Uri?) = io {
        if (uri == null) { repo.update(id) { it.copy(iconPath = null) }; return@io }
        val dir = repo.folder(id).takeIf { it.isDirectory } ?: return@io
        val target = File(dir, "icon.png")
        withContext(Dispatchers.IO) {
            val bmp = context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) } ?: error("That file isn't an image.")
            val scaled = android.graphics.Bitmap.createScaledBitmap(bmp, 128, 128 * bmp.height / bmp.width.coerceAtLeast(1), true)
            target.outputStream().use { scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
        }
        repo.update(id) { it.copy(iconPath = target.absolutePath) }
    }

    fun loadReleases() = io {
        if (_ui.value.releases.isNotEmpty()) return@io
        val c = catalog.load()
        _ui.update { it.copy(releases = c.versions.filter { v -> v.kind == VersionCatalog.Kind.RELEASE }.map { v -> v.id }) }
    }

    /** Vanilla only: points the instance at another Minecraft version (files download on next Play). */
    /**
     * Changes the game version. A modded instance also needs a loader build for the new version:
     * the current one is kept when it supports it (Fabric-like loaders), else the launcher's pick.
     * The loader is installed again on the next Play.
     */
    fun changeVersion(mc: String) = io {
        val inst = instance.value ?: return@io
        if (inst.loader == LoaderType.VANILLA) { repo.update(id) { it.copy(mcVersion = mc, versionId = mc) }; return@io }
        val list = gameInstaller.loaderVersions(inst.loader, mc)
        val keep = list.firstOrNull { it.version == inst.loaderVersion && it.problem == null } ?: list.firstOrNull { it.suggested }
            ?: error("${inst.loader.display} isn't available for Minecraft $mc yet.")
        repo.update(id) { it.copy(mcVersion = mc, versionId = mc, loaderVersion = keep.version) }
        _ui.update { it.copy(loaderVersions = list) }
        refreshLoaderOffer()
    }

    fun loadLoaderVersions() = io {
        val inst = instance.value ?: return@io
        if (inst.loader == LoaderType.VANILLA) return@io
        if (_ui.value.loaderVersions.isEmpty()) {
            val list = gameInstaller.loaderVersions(inst.loader, inst.mcVersion)
            _ui.update { it.copy(loaderVersions = list) }
        }
        refreshLoaderOffer()
    }

    /** Offers the launcher's pick when it is newer than the instance's build, or when that build doesn't work. */
    private fun refreshLoaderOffer(current: String? = instance.value?.loaderVersion) {
        val inst = instance.value ?: return
        val list = _ui.value.loaderVersions // newest first
        val pick = list.firstOrNull { it.suggested }
        val at = list.indexOfFirst { it.version == current }
        val problem = current?.let { gameInstaller.loaderProblem(inst.loader, inst.mcVersion, it) }
        val offer = pick?.takeIf { current != null && it.version != current && (problem != null || at > list.indexOf(it)) }
        _ui.update { it.copy(loaderOffer = offer?.let { o -> LoaderOffer(o.version, o.display, problem) }) }
    }

    fun changeLoaderVersion(v: String) = io {
        if (instance.value?.loaderVersion == v) return@io
        repo.update(id) { it.copy(loaderVersion = v, versionId = it.mcVersion) }
        refreshLoaderOffer(v)
    }

    /** Re-checks every game file against Mojang's SHA-1 and downloads what's missing or damaged. */
    fun repair(title: String, doneText: String) {
        val inst = instance.value ?: return
        tasks.run(title) { task ->
            gameInstaller.ensureInstalled(inst, skipIntegrity = false) { p -> task.update(p.stage + if (p.total > 0) " ${p.done}/${p.total}" else "", if (p.total > 0) p.fraction else null) }
            doneText
        }
    }

    fun delete() = io { repo.delete(id); _ui.update { it.copy(deleted = true) } }

    fun duplicate(name: String) = io { repo.duplicate(id, name) }

    fun folderPath(): String = repo.folder(id).absolutePath

    /** Where this instance's game files live (its own folder when isolated, else the shared .minecraft). */
    fun gameFolder(): File = instance.value?.let { repo.gameDirFor(it, global.value) } ?: repo.folder(id)

    fun clearMessage() = _ui.update { it.copy(message = null) }

    // Content updates (enhancement 6) ----------------------------------------------------

    /** null: the updates dialog is closed. */
    private val _updates = MutableStateFlow<UpdatesUi?>(null)
    val updates: StateFlow<UpdatesUi?> = _updates.asStateFlow()
    /** Files with a known update, by path, for the badges on the Content tab. */
    private val _updatable = MutableStateFlow<Map<String, dev.verdant.core.content.ContentUpdate>>(emptyMap())
    val updatable: StateFlow<Map<String, dev.verdant.core.content.ContentUpdate>> = _updatable.asStateFlow()

    fun checkUpdates(open: Boolean = true) {
        val inst = instance.value ?: return
        if (open) _updates.value = UpdatesUi(checking = true)
        viewModelScope.launch {
            try {
                val dir = repo.gameDirFor(inst, settings.current().game)
                var unchecked = 0
                val list = updateChecker.check(dir, inst.mcVersion, inst.loader.contentLoaders(inst.mcVersion), onUnchecked = { unchecked = it })
                _updatable.value = list.associateBy { it.current.path }
                if (_updates.value != null) _updates.value = UpdatesUi(list = list, unchecked = unchecked)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = (e as? dev.verdant.core.content.ContentException)?.let { listOfNotNull(it.message, it.fix).joinToString(" ") } ?: e.message ?: e.toString()
                if (_updates.value != null) _updates.value = UpdatesUi(error = msg)
            }
        }
    }

    fun closeUpdates() { _updates.value = null }

    /** Downloads [selected] updates as a task, after an optional backup of mods and configs. */
    fun applyUpdates(selected: List<dev.verdant.core.content.ContentUpdate>, backupFirst: Boolean) {
        val inst = instance.value ?: return
        if (selected.isEmpty()) return
        if (launcher.running.value == inst.id) { _ui.update { it.copy(message = "Close the game before updating its content.") }; return }
        _updates.value = null
        tasks.run("Updating ${inst.name}") { h ->
            val global = settings.current().game
            if (backupFirst) {
                h.update("Backing up", 0f)
                backupStore.create(inst, global, note = "Before updating ${selected.size} files", includeWorlds = false)
            }
            val dir = repo.gameDirFor(inst, global)
            val result = updateChecker.apply(dir, selected) { done, total, title -> h.update(title, done.toFloat() / total.coerceAtLeast(1)) }
            _updatable.update { m -> m - selected.map { it.current.path }.toSet() }
            refreshContentNow()
            if (result.blocked.isEmpty()) "Updated ${selected.size}"
            else "Updated ${selected.size - result.blocked.size}; ${result.blocked.size} must be downloaded by hand (see the Content tab)"
        }
    }

    // Backups (enhancement 4) -------------------------------------------------------------

    private val _backups = MutableStateFlow<List<dev.verdant.core.backup.Backup>?>(null)
    val backups: StateFlow<List<dev.verdant.core.backup.Backup>?> = _backups.asStateFlow()

    fun refreshBackups() = io { _backups.value = backupStore.list(id) }

    /** Backs the instance up as a task; [then] runs when the zip is saved. */
    fun createBackup(note: String, includeWorlds: Boolean, then: () -> Unit = {}) {
        val inst = instance.value ?: return
        tasks.run("Backing up ${inst.name}") { h ->
            h.update("Packing files", 0f)
            backupStore.create(inst, settings.current().game, note, includeWorlds) { done, total -> h.update("Packing files", done.toFloat() / total) }
            _backups.value = backupStore.list(id)
            then()
            "Backed up"
        }
    }

    /** Restores [backup] over this instance, or as a new instance named [newName]. */
    fun restoreBackup(backup: dev.verdant.core.backup.Backup, replace: Boolean, newName: String?) {
        val inst = instance.value ?: return
        if (replace && launcher.running.value == inst.id) { _ui.update { it.copy(message = "Close the game before restoring over it.") }; return }
        tasks.run("Restoring ${backup.info.name}") { h ->
            h.update("Unpacking files")
            val restored = backupStore.restore(backup, replace, newName, settings.current().game)
            if (replace) refreshAll()
            "Restored as ${restored.name}"
        }
    }

    fun deleteBackup(backup: dev.verdant.core.backup.Backup) = io { backupStore.delete(backup); _backups.value = backupStore.list(id) }

    /** Restores a backup file picked from storage (one shared from another device) as a new instance. */
    fun importBackup(uri: Uri) {
        tasks.run("Importing backup") { h ->
            h.update("Copying file")
            val tmp = copyToTemp(uri, "backup.zip")
            try {
                val b = backupStore.importFile(tmp) ?: error("This file isn't a launcher backup.")
                h.update("Unpacking files")
                val restored = backupStore.restore(b, replace = false, newName = null, global = settings.current().game)
                _backups.value = backupStore.list(id)
                "Restored as ${restored.name}"
            } finally {
                tmp.delete()
            }
        }
    }
}
