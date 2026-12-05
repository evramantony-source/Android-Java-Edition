package dev.verdant.launcher.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.launch.LaunchController
import dev.verdant.core.model.Account
import dev.verdant.core.model.Instance
import dev.verdant.core.repo.AccountRepository
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.LauncherSettings
import dev.verdant.core.settings.SettingsRepository
import dev.verdant.core.tasks.TaskQueue
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** State shared by the app shell: theme, accounts for the switcher, tasks, running game. */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val settingsRepo: SettingsRepository,
    private val accountsRepo: AccountRepository,
    private val instancesRepo: InstanceRepository,
    val launcher: LaunchController,
    val tasks: TaskQueue,
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
) : ViewModel() {
    val settings: StateFlow<LauncherSettings?> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val accounts: StateFlow<List<Account>> = accountsRepo.accounts.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val defaultAccount: StateFlow<Account?> = accountsRepo.defaultAccount.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val runningInstance: StateFlow<Instance?> = combine(launcher.running, instancesRepo.instances) { id, list -> id?.let { i -> list.firstOrNull { it.id == i } } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun instanceExists(id: String) = instancesRepo.get(id) != null

    init {
        // Home-screen shortcuts follow the instance list (names, icons, recent, deleted).
        viewModelScope.launch {
            val gone = context.getString(dev.verdant.launcher.R.string.shortcut_missing)
            // Load first: the list starts empty, which would read as "every instance deleted".
            runCatching { instancesRepo.reload() }.onFailure { return@launch }
            instancesRepo.instances
                .map { l -> l.map { listOf(it.id, it.name, it.iconPath, it.lastPlayed, it.pinned, it.mcVersion, it.loader) } to l }
                .distinctUntilChangedBy { it.first }
                .collect { (_, list) -> kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { dev.verdant.ui.util.InstanceShortcuts.sync(context, list, gone) } }
        }
        // First-run device auto-tuning: memory and resolution for this device, unless already changed by hand.
        viewModelScope.launch {
            val s = settingsRepo.current()
            if (s.autoTuned) return@launch
            val tuning = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { dev.verdant.core.device.DeviceTuning.recommend(dev.verdant.core.device.DeviceProbe.profile(context)) }.getOrNull()
            }
            val defaults = dev.verdant.core.model.GlobalGameSettings()
            settingsRepo.update { cur ->
                val g = cur.game
                val untouched = g.ramMb == defaults.ramMb && g.resolutionScale == defaults.resolutionScale
                cur.copy(autoTuned = true, game = if (tuning != null && untouched) tuning.applyTo(g) else g)
            }
        }
    }

    fun setDefault(id: String) = viewModelScope.launch { accountsRepo.setDefault(id) }

    fun finishWelcome() = viewModelScope.launch { settingsRepo.update { it.copy(firstRunDone = true) } }
}
