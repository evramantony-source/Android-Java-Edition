package dev.verdant.launcher.debug

import android.app.Application
import android.content.Intent
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.install.VanillaInstaller
import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.Instance
import dev.verdant.core.model.InstanceSettings
import dev.verdant.core.model.OfflineAccounts
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.engine.ZalithEngine
import dev.verdant.engine.api.LaunchRequest
import dev.verdant.engine.api.PrepareResult
import dev.verdant.engine.api.RendererInfo
import dev.verdant.launcher.game.GameActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import javax.inject.Inject

data class DebugState(
    val username: String = "Player",
    val versions: List<String> = emptyList(),
    val version: String = "",
    val renderers: List<RendererInfo> = emptyList(),
    val renderer: String? = null,
    val ramMb: Int = 2048,
    val maxRamMb: Int = 4096,
    val busy: Boolean = false,
    val status: String = "",
    val progress: Float = 0f,
    val error: String? = null,
)

@HiltViewModel
class DebugLaunchViewModel @Inject constructor(
    private val app: Application,
    private val paths: LauncherPaths,
    private val engine: ZalithEngine,
) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(DebugState())
    val state = _state.asStateFlow()
    private var job: Job? = null
    private val installer = VanillaInstaller(paths)

    init {
        val totalMb = (android.app.ActivityManager.MemoryInfo().also {
            (app.getSystemService(android.content.Context.ACTIVITY_SERVICE) as android.app.ActivityManager).getMemoryInfo(it)
        }.totalMem / (1024 * 1024)).toInt()
        _state.update { it.copy(maxRamMb = (totalMb * 0.75).toInt().coerceAtLeast(1024), ramMb = (totalMb / 3).coerceIn(1024, 4096), renderers = engine.renderers()) }
        viewModelScope.launch {
            runCatching { installer.fetchManifest() }.onSuccess { m ->
                val releases = m.versions.filter { it.isRelease }.map { it.id }
                val default = releases.firstOrNull { it.startsWith("1.21") } ?: m.latest.release
                _state.update { s -> s.copy(versions = releases, version = default, renderers = engine.recommendedRenderers(default) + engine.renderers().filter { r -> engine.recommendedRenderers(default).none { it.id == r.id } }) }
            }.onFailure { e -> _state.update { it.copy(error = "Could not load the version list: ${e.message}") } }
        }
    }

    fun setUsername(v: String) = _state.update { it.copy(username = v) }
    /** Game directory of the debug instance for the selected version (holds logs/). */
    fun instanceDir(): java.io.File = paths.instanceDir("debug-${_state.value.version}")

    fun setVersion(v: String) = _state.update { it.copy(version = v) }
    fun setRenderer(v: String?) = _state.update { it.copy(renderer = v) }
    fun setRam(v: Int) = _state.update { it.copy(ramMb = v) }

    fun launch() {
        val s = _state.value
        if (!OfflineAccounts.isValidName(s.username) || s.version.isBlank() || job?.isActive == true) return
        job = viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, status = "Installing ${s.version}…", progress = 0f) }
            try {
                installer.install(s.version) { p ->
                    _state.update { it.copy(status = "${p.stage} ${if (p.total > 0) "${p.done}/${p.total}" else ""}", progress = p.fraction) }
                }
                val instance = Instance(
                    id = "debug-${s.version}", name = "Debug ${s.version}", mcVersion = s.version, versionId = s.version,
                    settings = InstanceSettings(ramMb = s.ramMb, renderer = s.renderer)
                )
                val request = LaunchRequest(
                    instance = instance,
                    account = OfflineAccounts.create(s.username),
                    global = GlobalGameSettings(),
                    gameHome = paths.gameHome.absolutePath,
                    gameDir = paths.instanceDir(instance.id).absolutePath,
                )
                when (val r = engine.prepare(request) { msg -> _state.update { it.copy(status = msg) } }) {
                    is PrepareResult.Failed -> _state.update { it.copy(error = r.reason + (r.fix?.let { f -> "\n$f" } ?: "")) }
                    is PrepareResult.Ready -> {
                        _state.update { it.copy(status = "Starting game… " + r.notes.joinToString(" ")) }
                        app.startActivity(
                            Intent(app, GameActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                .putExtra(GameActivity.EXTRA_REQUEST, Json.encodeToString(LaunchRequest.serializer(), r.request))
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: e.toString()) }
            } finally {
                _state.update { it.copy(busy = false) }
            }
        }
    }
}
