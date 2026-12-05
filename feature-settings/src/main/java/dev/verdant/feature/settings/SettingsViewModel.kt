package dev.verdant.feature.settings

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.log.LauncherLog
import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.settings.LauncherSettings
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.core.tasks.TaskQueue
import dev.verdant.engine.api.RendererCatalog
import dev.verdant.engine.api.RendererInfo
import dev.verdant.engine.api.RuntimeInfo
import dev.verdant.engine.api.RuntimeManager
import dev.verdant.ui.util.AppLocale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class SettingsUi(
    val runtimes: List<RuntimeInfo> = emptyList(),
    val renderers: List<RendererInfo> = emptyList(),
    val drivers: List<dev.verdant.engine.api.DriverChoice> = emptyList(),
    val plugins: List<dev.verdant.engine.api.InstalledPlugin> = emptyList(),
    val storage: List<LauncherPaths.StorageOption> = emptyList(),
    val currentRoot: String = "",
    val busy: String? = null,
    val message: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: SettingsRepository,
    private val runtimeManager: RuntimeManager,
    private val rendererCatalog: RendererCatalog,
    private val paths: LauncherPaths,
    private val tasks: TaskQueue,
    private val launcherLog: LauncherLog,
    private val launcher: dev.verdant.core.launch.LaunchController,
) : ViewModel() {
    val settings: StateFlow<LauncherSettings> = repo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, LauncherSettings())
    private val _ui = MutableStateFlow(SettingsUi(currentRoot = paths.root.absolutePath))
    val ui: StateFlow<SettingsUi> = _ui.asStateFlow()

    init { refresh() }

    fun refresh(rescanPlugins: Boolean = false) = viewModelScope.launch {
        val (rt, rd, st) = withContext(Dispatchers.IO) {
            rendererCatalog.plugins(rescan = rescanPlugins)
            Triple(runCatching { runtimeManager.runtimes() }.getOrDefault(emptyList()), rendererCatalog.renderers(), LauncherPaths.storageOptions(context))
        }
        val (drivers, plugins) = withContext(Dispatchers.IO) { rendererCatalog.drivers() to rendererCatalog.plugins() }
        _ui.update { it.copy(runtimes = rt.sortedBy { r -> r.name }, renderers = rd, drivers = drivers, plugins = plugins, storage = st) }
    }

    private val _graphics = MutableStateFlow<dev.verdant.engine.api.GraphicsReport?>(null)
    val graphics: StateFlow<dev.verdant.engine.api.GraphicsReport?> = _graphics.asStateFlow()

    fun checkGraphics() = viewModelScope.launch {
        _graphics.value = withContext(Dispatchers.IO) { runCatching { rendererCatalog.graphicsReport() }.getOrNull() }
    }

    fun closeGraphics() { _graphics.value = null }

    fun setNativePluginEnabled(packageName: String, enabled: Boolean) = game { g ->
        g.copy(disabledNativePlugins = if (enabled) g.disabledNativePlugins - packageName else (g.disabledNativePlugins + packageName).distinct())
    }

    fun update(f: (LauncherSettings) -> LauncherSettings) = viewModelScope.launch { repo.update(f) }
    fun game(f: (GlobalGameSettings) -> GlobalGameSettings) = update { it.copy(game = f(it.game)) }

    private val _tuning = MutableStateFlow<dev.verdant.core.device.Tuning?>(null)
    /** The device auto-tuner's suggestion, while its dialog is open. */
    val tuning: StateFlow<dev.verdant.core.device.Tuning?> = _tuning.asStateFlow()

    fun probeTuning() = viewModelScope.launch {
        _tuning.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            dev.verdant.core.device.DeviceTuning.recommend(dev.verdant.core.device.DeviceProbe.profile(context))
        }
    }

    fun applyTuning() { _tuning.value?.let { t -> game { t.applyTo(it) } }; _tuning.value = null }

    fun closeTuning() { _tuning.value = null }

    /** Zalith's game asset cleaner, as a task. Refused while a game runs or installs. */
    fun cleanAssets() {
        tasks.run("Cleaning up game files") { h ->
            if (launcher.running.value != null) error("Close the game before cleaning up its files.")
            if (tasks.tasks.value.count { it.active } > 1) error("Wait for downloads and installs to finish first.")
            h.update("Finding unused files")
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                dev.verdant.core.install.AssetCleaner.clean(paths) { done, total -> h.update("Deleting unused files", done.toFloat() / total.coerceAtLeast(1)) }
            }
            val size = android.text.format.Formatter.formatShortFileSize(context, r.bytes)
            if (r.failed > 0) "Removed ${r.files} files ($size); ${r.failed} couldn't be deleted" else "Removed ${r.files} files ($size)"
        }
    }

    fun setLanguage(tag: String) {
        AppLocale.set(context, tag)
        update { it.copy(language = tag) }
    }

    private fun busy(text: String?, block: suspend () -> Unit) = viewModelScope.launch {
        _ui.update { it.copy(busy = text, message = null) }
        try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _ui.update { it.copy(message = e.message ?: e.toString()) }
        } finally { _ui.update { it.copy(busy = null) }; refresh() }
    }

    fun importRuntime(uri: Uri, label: String) = busy(label) {
        val name = displayName(uri)?.substringBefore(".tar")?.substringBefore(".zip") ?: "Custom"
        withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { runtimeManager.importRuntime(name, it) } ?: error("Couldn't open that file.")
        }
    }

    fun deleteRuntime(name: String) = busy(null) { withContext(Dispatchers.IO) { runtimeManager.deleteRuntime(name) } }

    fun installBundled(major: Int, title: String) {
        tasks.run(title) { h ->
            runtimeManager.installBundled(major) { s -> h.update(s) } ?: error("This build has no bundled Java $major.")
        }.also { viewModelScope.launch { kotlinx.coroutines.delay(1500); refresh() } }
    }

    fun setStorage(path: String) = update { it.copy(storageRoot = path) }

    /** Copies the picked image into app storage, so it survives the picker's permission ending. */
    fun setBackground(uri: Uri) = busy(null) {
        val target = withContext(Dispatchers.IO) {
            val dir = java.io.File(context.filesDir, "appearance").also { it.mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val f = java.io.File(dir, "background-${System.currentTimeMillis()}")
            context.contentResolver.openInputStream(uri)?.use { input -> f.outputStream().use { input.copyTo(it) } } ?: error("Couldn't open that image.")
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.absolutePath, bounds)
            if (bounds.outWidth <= 0) { f.delete(); error("That file isn't an image Android can read.") }
            f.absolutePath
        }
        repo.update { it.copy(backgroundImage = target) }
    }

    fun clearBackground() = busy(null) {
        withContext(Dispatchers.IO) { java.io.File(context.filesDir, "appearance").listFiles()?.forEach { it.delete() } }
        repo.update { it.copy(backgroundImage = null) }
    }

    /** Launcher logs, newest first (the current run's file included). */
    fun launcherLogs(): List<java.io.File> = launcherLog.files()

    private fun displayName(uri: Uri): String? = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }

    fun clearMessage() = _ui.update { it.copy(message = null) }
}
