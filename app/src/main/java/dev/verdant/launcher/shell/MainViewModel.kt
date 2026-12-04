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
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** State shared by the app shell: theme, accounts for the switcher, tasks, running game. */
@HiltViewModel
class MainViewModel @Inject constructor(
    private val settingsRepo: SettingsRepository,
    private val accountsRepo: AccountRepository,
    instancesRepo: InstanceRepository,
    val launcher: LaunchController,
    val tasks: TaskQueue,
) : ViewModel() {
    val settings: StateFlow<LauncherSettings?> = settingsRepo.settings.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val accounts: StateFlow<List<Account>> = accountsRepo.accounts.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val defaultAccount: StateFlow<Account?> = accountsRepo.defaultAccount.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val runningInstance: StateFlow<Instance?> = combine(launcher.running, instancesRepo.instances) { id, list -> id?.let { i -> list.firstOrNull { it.id == i } } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setDefault(id: String) = viewModelScope.launch { accountsRepo.setDefault(id) }

    fun finishWelcome() = viewModelScope.launch { settingsRepo.update { it.copy(firstRunDone = true) } }
}
