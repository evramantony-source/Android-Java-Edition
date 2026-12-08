package dev.verdant.feature.servers

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.home.SavedServer
import dev.verdant.core.home.ServerBook
import dev.verdant.core.home.ServerPing
import dev.verdant.core.home.ServerStatus
import dev.verdant.core.model.Instance
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.core.settings.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.File
import javax.inject.Inject

data class Msg(@StringRes val id: Int, val args: List<Any> = emptyList())

/** A server's last ping: in progress, answered, or failed with a reason. */
data class Ping(val loading: Boolean = true, val status: ServerStatus? = null, val error: String? = null)

data class ServersUi(
    val busy: Boolean = false,
    val message: Msg? = null,
    val servers: List<SavedServer> = emptyList(),
    val pings: Map<String, Ping> = emptyMap(),
)

@HiltViewModel
class ServersViewModel @Inject constructor(
    paths: LauncherPaths,
    private val instances: InstanceRepository,
    private val settings: SettingsRepository,
) : ViewModel() {
    private val book = ServerBook(File(paths.root, "home"))
    private val limit = Semaphore(6)
    private val _ui = MutableStateFlow(ServersUi())
    val ui: StateFlow<ServersUi> = _ui.asStateFlow()
    val instanceList: StateFlow<List<Instance>> = instances.instances.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init { viewModelScope.launch(Dispatchers.IO) { instances.reload(); load(); pingAll() } }

    private fun load() = _ui.update { it.copy(servers = book.all()) }
    fun dismissMessage() = _ui.update { it.copy(message = null) }

    fun pingAll() = _ui.value.servers.forEach(::ping)

    fun ping(s: SavedServer) {
        _ui.update { it.copy(pings = it.pings + (s.id to Ping())) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = limit.withPermit {
                try { Ping(false, ServerPing.ping(s.address)) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    Ping(false, error = e.message ?: e.javaClass.simpleName)
                }
            }
            _ui.update { it.copy(pings = it.pings + (s.id to result)) }
        }
    }

    fun save(existing: SavedServer?, name: String, address: String, instanceId: String?) {
        val a = address.trim()
        if (a.isEmpty()) return
        val s = (existing ?: SavedServer(name = "", address = a)).copy(name = name.trim().ifEmpty { a }, address = a, instanceId = instanceId)
        viewModelScope.launch(Dispatchers.IO) { book.save(s); load(); if (existing?.address != a) ping(s) }
    }

    fun setInstance(s: SavedServer, instanceId: String) = viewModelScope.launch(Dispatchers.IO) { book.save(s.copy(instanceId = instanceId)); load() }

    fun delete(s: SavedServer) = viewModelScope.launch(Dispatchers.IO) { book.delete(s.id); load() }

    /** Adds the servers from an instance's in-game list (servers.dat) that aren't saved yet. */
    fun importFrom(instance: Instance) = viewModelScope.launch(Dispatchers.IO) {
        try {
            val known = book.all().map { it.address.lowercase() }.toSet()
            val found = InstanceFiles.servers(instances.gameDirFor(instance, settings.current().game)).filter { it.ip.isNotBlank() && it.ip.lowercase() !in known }
            found.forEach { book.save(SavedServer(name = it.name.ifBlank { it.ip }, address = it.ip, instanceId = instance.id)) }
            load()
            _ui.update { it.copy(message = Msg(R.string.servers_imported, listOf(found.size, instance.name))) }
            _ui.value.servers.filter { s -> found.any { it.ip == s.address } }.forEach(::ping)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _ui.update { it.copy(message = Msg(R.string.servers_failed, listOf(e.message ?: e.toString()))) }
        }
    }
}
