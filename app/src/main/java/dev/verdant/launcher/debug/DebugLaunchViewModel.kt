package dev.verdant.launcher.debug

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.auth.LoginException
import dev.verdant.core.auth.MicrosoftAuth
import dev.verdant.core.install.VersionCatalog
import dev.verdant.core.model.Account
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.AccountRepository
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.engine.ZalithEngine
import dev.verdant.engine.api.RendererInfo
import dev.verdant.launcher.launch.LaunchCoordinator
import dev.verdant.core.launch.LaunchState
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.InputStream
import javax.inject.Inject

data class DebugState(
    val username: String = "",
    val accounts: List<Account> = emptyList(),
    val accountId: String? = null,
    val msAvailable: Boolean = false,
    val msCode: MicrosoftAuth.DeviceCode? = null,
    val versions: List<VersionCatalog.GameVersion> = emptyList(),
    val showAllVersions: Boolean = false,
    val version: String = "",
    val renderers: List<RendererInfo> = emptyList(),
    val renderer: String? = null,
    val ramMb: Int = 2048,
    val maxRamMb: Int = 4096,
    val busy: Boolean = false,
    val status: String = "",
    val progress: Float? = null,
    val error: String? = null,
)

/** Phase 1–2 test harness: accounts, version, renderer, memory, launch. Replaced by the full UI in Phase 3. */
@HiltViewModel
class DebugLaunchViewModel @Inject constructor(
    app: Application,
    private val paths: LauncherPaths,
    private val engine: ZalithEngine,
    private val accounts: AccountRepository,
    private val instances: InstanceRepository,
    private val catalog: VersionCatalog,
    private val launcher: LaunchCoordinator,
) : AndroidViewModel(app) {
    private val _state = MutableStateFlow(DebugState(msAvailable = accounts.microsoftAvailable))
    val state = _state.asStateFlow()
    private var job: Job? = null
    private var all: VersionCatalog.Catalog? = null

    init {
        val totalMb = (ActivityManager.MemoryInfo().also {
            (app.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
        }.totalMem / (1024 * 1024)).toInt()
        _state.update { it.copy(maxRamMb = (totalMb * 0.75).toInt().coerceAtLeast(1024), ramMb = (totalMb / 3).coerceIn(1024, 4096), renderers = engine.renderers()) }
        viewModelScope.launch { instances.reload() }
        viewModelScope.launch {
            accounts.accounts.collect { list -> _state.update { s -> s.copy(accounts = list, accountId = s.accountId?.takeIf { id -> list.any { it.id == id } }) } }
        }
        viewModelScope.launch {
            accounts.defaultAccount.collect { d -> _state.update { s -> if (s.accountId == null) s.copy(accountId = d?.id) else s } }
        }
        viewModelScope.launch {
            launcher.state.collect { st ->
                _state.update {
                    when (st) {
                        LaunchState.Idle -> it.copy(busy = false)
                        is LaunchState.Working -> it.copy(busy = true, status = st.step, progress = st.progress, error = null)
                        is LaunchState.Failed -> it.copy(busy = false, error = st.reason + (st.fix?.let { f -> "\n$f" } ?: ""))
                        is LaunchState.Started -> it.copy(busy = false, status = "Game started. " + st.notes.joinToString(" "), progress = null)
                        is LaunchState.NeedsAttention -> it.copy(busy = false, error = st.issues.joinToString("\n") { i -> "${i.title}: ${i.detail}" })
                    }
                }
            }
        }
        viewModelScope.launch {
            runCatching { catalog.load() }.onSuccess { c ->
                all = c
                val default = c.of(VersionCatalog.Kind.RELEASE).firstOrNull { it.id.startsWith("1.21") }?.id ?: c.latestRelease
                _state.update { s -> s.copy(version = default) }
                applyVersionFilter()
                setVersion(default)
            }.onFailure { e -> _state.update { it.copy(error = "Couldn't load the version list: ${e.message}") } }
        }
    }

    private fun applyVersionFilter() {
        val c = all ?: return
        val list = if (_state.value.showAllVersions) c.versions else c.of(VersionCatalog.Kind.RELEASE)
        _state.update { it.copy(versions = list) }
    }

    fun setShowAll(v: Boolean) { _state.update { it.copy(showAllVersions = v) }; applyVersionFilter() }
    fun setUsername(v: String) = _state.update { it.copy(username = v) }
    fun selectAccount(id: String) { _state.update { it.copy(accountId = id) }; viewModelScope.launch { accounts.setDefault(id) } }

    fun setVersion(v: String) = _state.update {
        val rec = engine.recommendedRenderers(v)
        it.copy(version = v, renderers = rec + engine.renderers().filter { r -> rec.none { x -> x.id == r.id } })
    }
    fun setRenderer(v: String?) = _state.update { it.copy(renderer = v) }
    fun setRam(v: Int) = _state.update { it.copy(ramMb = v) }

    /** Game directory of the debug instance for the selected version (holds logs/). */
    fun instanceDir(): File = paths.instanceDir(debugId(_state.value.version))

    fun addOffline() = guarded { accounts.addOffline(_state.value.username.trim()).also { selectAccount(it.id); _state.update { s -> s.copy(username = "") } } }

    fun signInMicrosoft() = guarded {
        val acc = accounts.addMicrosoft { code -> _state.update { it.copy(msCode = code) } }
        _state.update { it.copy(msCode = null) }
        selectAccount(acc.id)
    }

    fun cancelMicrosoft() { job?.cancel(); _state.update { it.copy(msCode = null, busy = false) } }

    fun removeAccount(id: String) = guarded { accounts.remove(id) }

    fun setSkin(id: String, png: InputStream, slim: Boolean) = guarded { accounts.setSkin(id, png, slim) }

    fun launch() {
        val s = _state.value
        if (s.version.isBlank() || job?.isActive == true) return
        job = viewModelScope.launch {
            _state.update { it.copy(busy = true, error = null, status = "Preparing ${s.version}…") }
            val inst = instances.create(name = "Debug ${s.version}", mcVersion = s.version, id = debugId(s.version))
            instances.update(inst.id) { it.copy(settings = it.settings.copy(ramMb = s.ramMb, renderer = s.renderer)) }
            launcher.launchAndWait(inst.id, s.accountId)
        }
    }

    private fun debugId(version: String) = InstanceRepository.slug("debug-$version")

    private fun guarded(block: suspend () -> Unit) {
        job = viewModelScope.launch {
            _state.update { it.copy(error = null, busy = true) }
            try { block() } catch (e: LoginException) {
                _state.update { it.copy(error = e.message + (e.fix?.let { f -> "\n$f" } ?: ""), msCode = null) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                _state.update { it.copy(error = e.message ?: e.toString(), msCode = null) }
            } finally { _state.update { it.copy(busy = false) } }
        }
    }
}
