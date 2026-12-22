package dev.verdant.feature.server

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.model.Instance
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

@HiltViewModel
class ServerViewModel @Inject constructor(val manager: ServerManager, private val instances: InstanceRepository) : ViewModel() {
    private val _settings = MutableStateFlow<ServerSettings?>(null)
    val settings: StateFlow<ServerSettings?> = _settings.asStateFlow()
    var instance: Instance? = null; private set

    fun load(id: String) {
        if (instance?.id == id) return
        instance = instances.get(id)
        _settings.value = manager.settingsFor(id)
    }

    fun update(transform: (ServerSettings) -> ServerSettings) {
        val id = instance?.id ?: return
        val s = transform(_settings.value ?: return)
        _settings.value = s
        manager.save(id, s)
    }
}

private val MODES = listOf("survival" to R.string.sv_mode_survival, "creative" to R.string.sv_mode_creative, "adventure" to R.string.sv_mode_adventure)
private val DIFFICULTIES = listOf("peaceful" to R.string.sv_diff_peaceful, "easy" to R.string.sv_diff_easy, "normal" to R.string.sv_diff_normal, "hard" to R.string.sv_diff_hard)

/** "Host a server" for one instance. */
@Composable
fun ServerScreen(instanceId: String, onBack: () -> Unit, vm: ServerViewModel = hiltViewModel()) {
    LaunchedEffect(instanceId) { vm.load(instanceId) }
    val state by vm.manager.state.collectAsStateWithLifecycle()
    val s = vm.settings.collectAsStateWithLifecycle().value ?: return
    val instance = vm.instance ?: return
    val mine = state.instanceId == instance.id
    val other = state.active && !mine
    val running = mine && state.active
    var eula by remember { mutableStateOf(false) }
    var offlineWarn by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.sv_back)) }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.sv_title), style = MaterialTheme.typography.titleLarge)
                Text(instance.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (mine && (state.status == ServerStatus.PREPARING || state.status == ServerStatus.STARTING || state.status == ServerStatus.STOPPING)) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                VerdantCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val status = if (!mine) ServerStatus.STOPPED else state.status
                        Text(stringResource(statusText(status)), style = MaterialTheme.typography.titleMedium)
                        if (mine && state.summary.isNotEmpty()) Text(state.summary, style = MaterialTheme.typography.bodySmall)
                        if (!vm.manager.supported(instance)) Text(stringResource(R.string.sv_err_loader, instance.loader.display), color = MaterialTheme.colorScheme.error)
                        if (other) Text(stringResource(R.string.sv_other_running, state.name), color = MaterialTheme.colorScheme.error)
                        if (mine && state.status == ServerStatus.RUNNING) {
                            val addresses = state.addresses
                            if (addresses.isEmpty()) Text(stringResource(R.string.sv_no_network), style = MaterialTheme.typography.bodyMedium)
                            else {
                                Text(stringResource(R.string.sv_join_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                addresses.forEach { a ->
                                    val full = if (state.port == 25565) a else "$a:${state.port}"
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(full, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                                        IconButton(onClick = { clipboard.setText(AnnotatedString(full)) }) { Icon(Icons.Copy, stringResource(R.string.sv_copy)) }
                                    }
                                }
                                Text(stringResource(R.string.sv_lan_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (mine) state.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!running) Button(
                                onClick = { if (!s.eulaAccepted) eula = true else vm.manager.start(instance.id) },
                                enabled = !other && vm.manager.supported(instance),
                            ) { Icon(Icons.Play, null); Text(stringResource(R.string.sv_start)) }
                            else {
                                Button(onClick = vm.manager::stop, enabled = state.status != ServerStatus.STOPPING) { Icon(Icons.Stop, null); Text(stringResource(R.string.sv_stop)) }
                                OutlinedButton(onClick = vm.manager::restart, enabled = state.status == ServerStatus.RUNNING) { Icon(Icons.Refresh, null); Text(stringResource(R.string.sv_restart)) }
                            }
                            if (mine && state.status == ServerStatus.STOPPING) TextButton(onClick = vm.manager::kill) { Text(stringResource(R.string.sv_kill)) }
                        }
                    }
                }
            }
            if (mine && state.status == ServerStatus.RUNNING) item {
                VerdantCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.sv_players, state.players.size, s.maxPlayers), style = MaterialTheme.typography.titleMedium)
                        if (state.players.isEmpty()) Text(stringResource(R.string.sv_no_players), style = MaterialTheme.typography.bodySmall)
                        state.players.forEach { p ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(p, Modifier.weight(1f))
                                TextButton(onClick = { vm.manager.command("op $p") }) { Text(stringResource(R.string.sv_op)) }
                                TextButton(onClick = { vm.manager.command("kick $p") }) { Text(stringResource(R.string.sv_kick)) }
                            }
                        }
                    }
                }
            }
            if (mine && state.console.isNotEmpty()) item { Console(state.console, state.status == ServerStatus.RUNNING, vm.manager::command) }
            item { SettingsCard(vm, s, instance, enabled = !running, onOffline = { offlineWarn = true }) }
            if (!vm.manager.serverWorldExists(instance.id) || s.copyFrom != null) item { WorldCard(vm, s, instance, enabled = !running) }
        }
    }
    if (eula) AlertDialog(
        onDismissRequest = { eula = false },
        title = { Text(stringResource(R.string.sv_eula_title)) },
        text = { Text(stringResource(R.string.sv_eula_text)) },
        confirmButton = { TextButton(onClick = { eula = false; vm.update { it.copy(eulaAccepted = true) }; vm.manager.start(instance.id) }) { Text(stringResource(R.string.sv_eula_accept)) } },
        dismissButton = { TextButton(onClick = { eula = false }) { Text(stringResource(R.string.sv_cancel)) } },
    )
    if (offlineWarn) AlertDialog(
        onDismissRequest = { offlineWarn = false },
        icon = { Icon(Icons.Warning, null) },
        title = { Text(stringResource(R.string.sv_offline_title)) },
        text = { Text(stringResource(R.string.sv_offline_text)) },
        confirmButton = { TextButton(onClick = { offlineWarn = false; vm.update { it.copy(onlineMode = false) } }) { Text(stringResource(R.string.sv_offline_confirm)) } },
        dismissButton = { TextButton(onClick = { offlineWarn = false }) { Text(stringResource(R.string.sv_cancel)) } },
    )
}

private fun statusText(s: ServerStatus) = when (s) {
    ServerStatus.STOPPED -> R.string.sv_status_stopped
    ServerStatus.PREPARING -> R.string.sv_status_preparing
    ServerStatus.STARTING -> R.string.sv_status_starting
    ServerStatus.RUNNING -> R.string.sv_status_running
    ServerStatus.STOPPING -> R.string.sv_status_stopping
    ServerStatus.FAILED -> R.string.sv_status_failed
}

@Composable
private fun Console(lines: List<String>, canSend: Boolean, send: (String) -> Unit) {
    var input by remember { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) list.scrollToItem(lines.size - 1) }
    VerdantCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.sv_console), style = MaterialTheme.typography.titleMedium)
            Box(Modifier.fillMaxWidth().height(260.dp).background(Color(0xFF101410), MaterialTheme.shapes.small).padding(6.dp)) {
                LazyColumn(state = list, modifier = Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
                    items(lines) { l -> Text(l, color = Color(0xFFD8E6D8), fontFamily = FontFamily.Monospace, fontSize = 11.sp, softWrap = false) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    input, { input = it }, Modifier.weight(1f), enabled = canSend, singleLine = true,
                    placeholder = { Text(stringResource(R.string.sv_command_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { send(input); input = "" }),
                )
                IconButton(onClick = { send(input); input = "" }, enabled = canSend && input.isNotBlank()) { Icon(Icons.Play, stringResource(R.string.sv_send)) }
            }
        }
    }
}

@Composable
private fun SettingsCard(vm: ServerViewModel, s: ServerSettings, instance: Instance, enabled: Boolean, onOffline: () -> Unit) {
    VerdantCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.sv_settings), style = MaterialTheme.typography.titleMedium)
            if (!enabled) Text(stringResource(R.string.sv_settings_locked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.sv_mode), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MODES.forEach { (id, label) -> FilterChip(s.gameMode == id, { vm.update { it.copy(gameMode = id) } }, { Text(stringResource(label)) }, enabled = enabled) }
            }
            Text(stringResource(R.string.sv_difficulty), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                DIFFICULTIES.forEach { (id, label) -> FilterChip(s.difficulty == id, { vm.update { it.copy(difficulty = id) } }, { Text(stringResource(label)) }, enabled = enabled) }
            }
            Text(stringResource(R.string.sv_max_players, s.maxPlayers), style = MaterialTheme.typography.labelLarge)
            Slider(s.maxPlayers.toFloat(), { v -> vm.update { it.copy(maxPlayers = v.toInt()) } }, valueRange = 1f..20f, steps = 18, enabled = enabled)
            Text(stringResource(R.string.sv_view, s.viewDistance), style = MaterialTheme.typography.labelLarge)
            Slider(s.viewDistance.toFloat(), { v -> vm.update { it.copy(viewDistance = v.toInt()) } }, valueRange = 3f..16f, steps = 12, enabled = enabled)
            val ram = if (s.ramMb > 0) s.ramMb else vm.manager.defaultRamMb()
            Text(stringResource(R.string.sv_ram, ram) + if (s.ramMb == 0) " · " + stringResource(R.string.sv_auto) else "", style = MaterialTheme.typography.labelLarge)
            Slider(ram.toFloat(), { v -> vm.update { it.copy(ramMb = (v.toInt() / 128) * 128) } }, valueRange = 512f..4096f, enabled = enabled)
            Text(stringResource(R.string.sv_ram_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.sv_online))
                    Text(stringResource(if (s.onlineMode) R.string.sv_online_on else R.string.sv_online_off), style = MaterialTheme.typography.bodySmall,
                        color = if (s.onlineMode) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error)
                }
                Switch(s.onlineMode, { on -> if (on) vm.update { it.copy(onlineMode = true) } else onOffline() }, enabled = enabled)
            }
            OutlinedTextField(s.motd, { t -> vm.update { it.copy(motd = t.take(59)) } }, Modifier.fillMaxWidth(), enabled = enabled, singleLine = true,
                label = { Text(stringResource(R.string.sv_motd)) }, placeholder = { Text(instance.name) })
            // Typed text is kept as it is; only a valid port is saved.
            var port by remember(instance.id) { mutableStateOf(s.port.toString()) }
            OutlinedTextField(port, { t -> port = t.filter(Char::isDigit).take(5); port.toIntOrNull()?.takeIf { it in 1024..65525 }?.let { p -> vm.update { it.copy(port = p) } } },
                Modifier.fillMaxWidth(), enabled = enabled, singleLine = true, isError = port.toIntOrNull() !in 1024..65525, label = { Text(stringResource(R.string.sv_port)) },
                keyboardOptions = KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
            val mods = remember(instance.id, enabled) { vm.manager.mods(instance) }
            if (mods.isNotEmpty()) {
                HorizontalDivider()
                Text(stringResource(R.string.sv_mods, mods.count { it.onServer }, mods.size), style = MaterialTheme.typography.labelLarge)
                mods.filterNot { it.onServer }.takeIf { it.isNotEmpty() }?.let { off ->
                    Text(stringResource(R.string.sv_mods_client, off.joinToString { it.name }), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
private fun WorldCard(vm: ServerViewModel, s: ServerSettings, instance: Instance, enabled: Boolean) {
    val worlds = remember(instance.id) { vm.manager.singleplayerWorlds(instance) }
    VerdantCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.sv_world), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.sv_world_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(s.copyFrom == null, { vm.update { it.copy(copyFrom = null) } }, enabled = enabled)
                Text(stringResource(R.string.sv_world_new))
            }
            worlds.forEach { w ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(s.copyFrom == w, { vm.update { it.copy(copyFrom = w) } }, enabled = enabled)
                    Text(stringResource(R.string.sv_world_copy, w))
                }
            }
        }
    }
}
