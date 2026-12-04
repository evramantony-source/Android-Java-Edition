package dev.verdant.feature.instances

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
    val releases: List<String> = emptyList(),
    val loaderVersions: List<dev.verdant.core.install.loader.LoaderVersion> = emptyList(),
    val message: String? = null,
    val deleted: Boolean = false,
)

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
) : ViewModel() {
    val id: String = checkNotNull(savedState["id"])
    val instance: StateFlow<Instance?> = repo.instances.map { l -> l.firstOrNull { it.id == id } ?: repo.get(id) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, repo.get(id))
    val global: StateFlow<GlobalGameSettings> = settings.settings.map { it.game }.stateIn(viewModelScope, SharingStarted.Eagerly, GlobalGameSettings())
    private val _ui = MutableStateFlow(InstanceUi())
    val ui: StateFlow<InstanceUi> = _ui.asStateFlow()
    private var logJob: Job? = null

    init {
        refreshAll()
        viewModelScope.launch {
            val mc = instance.value?.mcVersion ?: return@launch
            val (all, rec) = withContext(Dispatchers.IO) { rendererCatalog.renderers() to rendererCatalog.recommendedRenderers(mc) }
            val runtimes = withContext(Dispatchers.IO) { runCatching { runtimeManager.runtimes() }.getOrDefault(emptyList()) }
            _ui.update { it.copy(renderers = rec + all.filter { r -> rec.none { x -> x.id == r.id } }, recommended = rec.map { r -> r.id }.toSet(), runtimes = runtimes) }
        }
    }

    private suspend fun gameDir(): File? {
        val inst = instance.value ?: return null
        return repo.gameDirFor(inst, settings.current().game)
    }

    fun refreshAll() = viewModelScope.launch { refreshContentNow(); refreshWorldsNow(); refreshLogsNow() }

    fun setKind(k: ContentKind) { _ui.update { it.copy(kind = k) }; viewModelScope.launch { refreshContentNow() } }

    private suspend fun refreshContentNow() {
        val dir = gameDir() ?: return
        val kind = _ui.value.kind
        _ui.update { it.copy(content = withContext(Dispatchers.IO) { InstanceFiles.content(dir, kind) }) }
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

    fun deleteContent(item: ContentFile) = io { withContext(Dispatchers.IO) { InstanceFiles.delete(item) }; refreshContentNow() }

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
     * the current one is kept when it supports it (Fabric-like loaders), else the recommended one.
     * The loader is installed again on the next Play.
     */
    fun changeVersion(mc: String) = io {
        val inst = instance.value ?: return@io
        if (inst.loader == LoaderType.VANILLA) { repo.update(id) { it.copy(mcVersion = mc, versionId = mc) }; return@io }
        val list = gameInstaller.loaderVersions(inst.loader, mc)
        val keep = list.firstOrNull { it.version == inst.loaderVersion } ?: list.firstOrNull { it.recommended } ?: list.firstOrNull()
            ?: error("${inst.loader.display} isn't available for Minecraft $mc.")
        repo.update(id) { it.copy(mcVersion = mc, versionId = mc, loaderVersion = keep.version) }
        _ui.update { it.copy(loaderVersions = list) }
    }

    fun loadLoaderVersions() = io {
        val inst = instance.value ?: return@io
        if (inst.loader == LoaderType.VANILLA || _ui.value.loaderVersions.isNotEmpty()) return@io
        _ui.update { it.copy(loaderVersions = gameInstaller.loaderVersions(inst.loader, inst.mcVersion)) }
    }

    fun changeLoaderVersion(v: String) = io {
        if (instance.value?.loaderVersion == v) return@io
        repo.update(id) { it.copy(loaderVersion = v, versionId = it.mcVersion) }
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
}
