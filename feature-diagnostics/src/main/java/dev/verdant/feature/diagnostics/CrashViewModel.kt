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
import dev.verdant.core.launch.CrashSignatures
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
import java.io.File
import javax.inject.Inject

data class CrashUi(val tail: List<String> = emptyList(), val causes: List<CrashCause>? = null)

/** Reads the crash's logs and runs the crash-signature mapper over them. */
@HiltViewModel
class CrashViewModel @Inject constructor(
    saved: SavedStateHandle,
    @ApplicationContext private val context: Context,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
    private val renderers: RendererCatalog,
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
            val (log, tail) = withContext(Dispatchers.IO) { readLogs() }
            _ui.value = CrashUi(tail, withContext(Dispatchers.Default) { runCatching { CrashSignatures.analyze(log, crashContext()) }.getOrDefault(emptyList()) })
        }
    }

    /** The newest crash report (if recent) and the end of the game log; the last 120 lines for display. */
    private fun readLogs(): Pair<String, List<String>> {
        val dir = gameDir ?: return "" to emptyList()
        val recentCrash = File(dir, "crash-reports").listFiles()?.maxByOrNull { it.lastModified() }
            ?.takeIf { it.lastModified() > System.currentTimeMillis() - 10 * 60_000 }
        val sources = listOfNotNull(recentCrash, File(dir, "logs/latest.log"), File(dir, "logs/launcher_latest.log")).filter { it.isFile && it.length() > 0 }
        val texts = sources.map { runCatching { InstanceFiles.readLog(it, 256 * 1024) }.getOrDefault("") }
        val tail = texts.firstOrNull()?.lines()?.takeLast(120).orEmpty()
        return texts.joinToString("\n") to tail
    }

    private suspend fun crashContext(): CrashContext {
        val s = settings.current()
        val inst = instanceId?.let { instances.get(it) }
        val mi = ActivityManager.MemoryInfo().also { (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it) }
        val g = s.game
        val mc = inst?.mcVersion.orEmpty()
        val recommended = runCatching { renderers.recommendedRenderers(mc) }.getOrDefault(emptyList())
        val chosenId = (inst?.settings?.renderer ?: g.renderer).takeIf { it.isNotBlank() } ?: recommended.firstOrNull()?.id
        val chosen = runCatching { renderers.renderers() }.getOrDefault(emptyList()).firstOrNull { it.id == chosenId }
        val other = recommended.firstOrNull { it.id != chosenId }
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
        )
    }

    /** Applies [fix] and starts the game again; false when there's no instance to fix. */
    fun apply(fix: LaunchFix): Boolean {
        val id = instanceId ?: return false
        launcher.applyFix(id, null, fix)
        return true
    }

    val instance: String? get() = instanceId
}
