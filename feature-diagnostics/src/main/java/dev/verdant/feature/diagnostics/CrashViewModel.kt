package dev.verdant.feature.diagnostics

import android.app.ActivityManager
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.launch.CrashCause
import dev.verdant.core.launch.CrashContext
import dev.verdant.core.install.GameInstaller
import dev.verdant.core.install.loader.ForgeLikeProvider
import dev.verdant.core.launch.CrashEvidence
import dev.verdant.core.launch.CrashLogs
import dev.verdant.core.launch.CrashSignatures
import dev.verdant.core.launch.LogPart
import dev.verdant.core.launch.LaunchController
import dev.verdant.core.launch.LaunchFix
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.engine.api.RendererCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import javax.inject.Inject

/** [error] is the exception that ended the game; [logs] the ends of this launch's logs, the game's own output first. */
data class CrashUi(val error: List<String> = emptyList(), val logs: List<LogPart> = emptyList(), val causes: List<CrashCause>? = null)

/** Reads the crash's logs and runs the crash-signature mapper over them. */
@HiltViewModel
class CrashViewModel @Inject constructor(
    saved: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
    private val renderers: RendererCatalog,
    private val games: GameInstaller,
    val launcher: LaunchController,
) : ViewModel() {
    private val instanceId: String? = saved.get<String>("instanceId")
    private val gameDir: File? = saved.get<String>("gameDir")?.let(::File)
    private val exitCode: Int = saved.get<Int>("code") ?: 0
    private val signal: Boolean = saved.get<Boolean>("signal") ?: false
    private val _ui = MutableStateFlow(CrashUi())
    val ui: StateFlow<CrashUi> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            val ev = withContext(Dispatchers.IO) { gameDir?.let { d -> runCatching { CrashLogs.collect(d) { f, max -> InstanceFiles.readLog(f, max) } }.getOrNull() } }
                ?: CrashEvidence("", emptyList(), emptyList())
            _ui.value = CrashUi(ev.error, ev.parts) // the log at once; looking up a loader update can take a moment
            val causes = withContext(Dispatchers.Default) { runCatching { CrashSignatures.analyze(ev.text, crashContext(ev.text)) }.getOrDefault(emptyList()) }
            _ui.value = CrashUi(ev.error, ev.parts, causes)
        }
    }

    private suspend fun crashContext(log: String): CrashContext {
        val s = settings.current()
        val inst = instanceId?.let { instances.get(it) }
        val mi = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        val g = s.game
        val mc = inst?.mcVersion.orEmpty()
        val recommended = runCatching { renderers.recommendedRenderers(mc) }.getOrDefault(emptyList())
        val chosenId = (inst?.settings?.renderer ?: g.renderer).takeIf { it.isNotBlank() } ?: recommended.firstOrNull()?.id
        val chosen = runCatching { renderers.renderers() }.getOrDefault(emptyList()).firstOrNull { it.id == chosenId }
        val other = recommended.firstOrNull { it.id != chosenId }
        // Another loader build is only looked up when the log points at the loader; offline the button picks one when tapped.
        val newer = if (inst?.loaderVersion == null || !LOADER_TOO_OLD.containsMatchIn(log)) null else withTimeoutOrNull(8_000) {
            runCatching { games.loaderVersions(inst.loader, inst.mcVersion) }.getOrNull()?.firstOrNull { it.suggested }
        }?.takeIf { it.version != inst.loaderVersion }
        return CrashContext(
            loader = inst?.loader ?: dev.verdant.core.model.LoaderType.VANILLA,
            mcVersion = mc,
            exitCode = exitCode,
            signal = signal,
            allocatedRamMb = inst?.settings?.ramMb ?: g.ramMb,
            totalRamMb = (mi.totalMem / 1_048_576).toInt(),
            manualJava = !(inst?.settings?.javaRuntime ?: g.javaRuntime.takeIf { !g.autoPickJava }).isNullOrBlank(),
            renderer = chosen?.let { it.id to it.name },
            otherRenderer = other?.let { it.id to it.name },
            loaderVersion = inst?.loaderVersion?.let { ForgeLikeProvider.shortForge(it, mc) },
            loaderUpdate = newer?.let { it.version to it.display },
        )
    }

    /** Applies [fix] and starts the game again; false when there's no instance to fix. */
    fun apply(fix: LaunchFix): Boolean {
        val id = instanceId ?: return false
        launcher.applyFix(id, null, fix)
        return true
    }

    val instance: String? get() = instanceId

    private companion object {
        val LOADER_TOO_OLD = Regex("Unsupported class file major version|Requested target namespace intermediary not loaded")
    }
}
