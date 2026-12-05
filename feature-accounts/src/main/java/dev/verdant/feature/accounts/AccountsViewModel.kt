package dev.verdant.feature.accounts

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.auth.LoginException
import dev.verdant.core.auth.MicrosoftAuth
import dev.verdant.core.auth.YggdrasilAuth
import dev.verdant.core.model.Account
import dev.verdant.core.net.NetworkException
import dev.verdant.core.repo.AccountRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AccountsUi(
    val busy: Boolean = false,
    val error: Pair<String, String?>? = null,
    val msCode: MicrosoftAuth.DeviceCode? = null,
    val profileChoice: List<YggdrasilAuth.Profile>? = null,
    /** Bumped when an add-account flow finished, so the sheet can close. */
    val added: Int = 0,
    /** The Microsoft account whose skin and capes are open, with its profile. */
    val wardrobe: Pair<String, dev.verdant.core.auth.MinecraftProfileApi.Profile>? = null,
)

@HiltViewModel
class AccountsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val repo: AccountRepository,
) : ViewModel() {
    val accounts: StateFlow<List<Account>> = repo.accounts.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val defaultAccount: StateFlow<Account?> = repo.defaultAccount.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    val servers: StateFlow<List<YggdrasilAuth.Server>> = repo.authServers.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val microsoftAvailable get() = repo.microsoftAvailable

    private val _ui = MutableStateFlow(AccountsUi())
    val ui: StateFlow<AccountsUi> = _ui.asStateFlow()
    private var job: Job? = null
    private var choice: CompletableDeferred<YggdrasilAuth.Profile?>? = null

    private fun run(block: suspend () -> Unit) {
        if (_ui.value.busy) return
        job = viewModelScope.launch {
            _ui.update { it.copy(busy = true, error = null) }
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: LoginException) {
                _ui.update { it.copy(error = (e.message ?: "Sign-in failed.") to e.fix) }
            } catch (e: NetworkException) {
                _ui.update { it.copy(error = (e.message ?: "Network error.") to "Check your connection and try again.") }
            } catch (e: Exception) {
                _ui.update { it.copy(error = (e.message ?: e.toString()) to null) }
            } finally {
                _ui.update { it.copy(busy = false, msCode = null, profileChoice = null) }
            }
        }
    }

    private fun finished() = _ui.update { it.copy(added = it.added + 1) }

    fun addOffline(name: String, skin: Uri?, slim: Boolean) = run {
        val acc = repo.addOffline(name.trim())
        skin?.let { uri -> context.contentResolver.openInputStream(uri)?.let { repo.setSkin(acc.id, it, slim) } }
        finished()
    }

    fun signInMicrosoft() = run {
        repo.addMicrosoft { code -> _ui.update { it.copy(msCode = code) } }
        finished()
    }

    fun addServer(address: String) = run { repo.resolveAuthServer(address) }

    fun removeServer(server: YggdrasilAuth.Server) = viewModelScope.launch { repo.removeAuthServer(server.apiRoot) }

    fun signInAuthlib(server: YggdrasilAuth.Server, user: String, password: String) = run {
        repo.addAuthlib(server, user.trim(), password) { c ->
            val d = CompletableDeferred<YggdrasilAuth.Profile?>().also { choice = it }
            _ui.update { it.copy(profileChoice = c.profiles) }
            d.await().also { _ui.update { it.copy(profileChoice = null) } }
        }
        finished()
    }

    fun chooseProfile(p: YggdrasilAuth.Profile?) { choice?.complete(p); choice = null }

    fun cancel() { choice?.complete(null); job?.cancel() }

    fun setDefault(id: String) = viewModelScope.launch { repo.setDefault(id) }

    fun remove(id: String) = viewModelScope.launch { repo.remove(id) }

    fun setSkin(id: String, uri: Uri, slim: Boolean) = run {
        context.contentResolver.openInputStream(uri)?.let { repo.setSkin(id, it, slim) } ?: error("Couldn't open that file.")
    }

    fun clearSkin(id: String) = viewModelScope.launch { repo.clearSkin(id) }

    fun setCape(id: String, uri: Uri) = run {
        context.contentResolver.openInputStream(uri)?.let { repo.setCape(id, it) } ?: error("Couldn't open that file.")
    }

    fun clearCape(id: String) = viewModelScope.launch { repo.clearCape(id) }

    /** Signs in again with the stored token now (instead of at the next launch). */
    fun refresh(account: Account) = run { repo.ensureFresh(account.copy(expiresAt = 0), allowOffline = false) }

    fun clearError() = _ui.update { it.copy(error = null) }

    // Microsoft skin and cape (Mojang's profile API) -----------------------------------------

    fun openWardrobe(id: String) = run { val p = repo.microsoftProfile(id); _ui.update { it.copy(wardrobe = id to p) } }

    fun closeWardrobe() = _ui.update { it.copy(wardrobe = null) }

    fun uploadMicrosoftSkin(id: String, uri: Uri, slim: Boolean) = run {
        val p = context.contentResolver.openInputStream(uri)?.let { repo.uploadMicrosoftSkin(id, it, slim) } ?: error("Couldn't open that file.")
        _ui.update { it.copy(wardrobe = id to p) }
    }

    fun setMicrosoftCape(id: String, capeId: String?) = run {
        val p = repo.setMicrosoftCape(id, capeId)
        _ui.update { it.copy(wardrobe = id to p) }
    }
}
