package dev.verdant.feature.sync

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.model.Instance
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import javax.inject.Inject

data class SyncUi(
    val busy: String? = null,
    val message: String? = null,
    val remote: List<RemoteInstance>? = null,
    /** The instance being restored and the plan for its chosen snapshot. */
    val restoring: RemoteInstance? = null,
    val plan: RestorePlan? = null,
    val launcherFrom: String? = null,
)

@HiltViewModel
class SyncViewModel @Inject constructor(val manager: SyncManager, private val instances: InstanceRepository) : ViewModel() {
    private val _ui = MutableStateFlow(SyncUi())
    val ui: StateFlow<SyncUi> = _ui.asStateFlow()
    val instanceList get() = instances.instances

    private fun work(label: String, block: suspend () -> Unit) = viewModelScope.launch {
        _ui.update { it.copy(busy = label) }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _ui.update { it.copy(message = e.message ?: e.javaClass.simpleName) }
        } finally {
            _ui.update { it.copy(busy = null) }
        }
    }

    fun pick(uri: Uri) { manager.setFolder(uri); _ui.update { it.copy(remote = null) } }

    fun backup(ids: List<String>) = work("…") {
        val lines = manager.backup(ids, force = false) { p -> _ui.update { it.copy(busy = p) } }
        _ui.update { it.copy(message = lines.joinToString("\n"), remote = null) }
    }

    fun findBackups() = work("…") {
        val r = manager.remote()
        _ui.update { it.copy(remote = r, launcherFrom = manager.launcherSettingsFrom()) }
    }

    fun open(r: RemoteInstance, snapshot: SnapshotInfo = r.latest) = work("…") {
        _ui.update { it.copy(restoring = r, plan = null) }
        val plan = manager.plan(snapshot)
        _ui.update { it.copy(plan = plan) }
    }

    fun closeRestore() = _ui.update { it.copy(restoring = null, plan = null) }

    fun restore(plan: RestorePlan, choices: Map<String, WorldChoice>, settings: Boolean, mods: Boolean) = work("…") {
        val r = manager.restore(plan, choices, settings, mods) { p -> _ui.update { it.copy(busy = p) } }
        val parts = buildList {
            add("${r.instance.name}: restored")
            if (r.restoredWorlds.isNotEmpty()) add("worlds ${r.restoredWorlds.joinToString()}")
            if (r.keptBoth.isNotEmpty()) add("copies ${r.keptBoth.joinToString()}")
            if (r.settings) add("settings")
            if (r.mods > 0) add("${r.mods} mod/pack files added")
        }
        _ui.update { it.copy(message = parts.joinToString(", "), restoring = null, plan = null) }
    }

    fun restoreLauncher() = work("…") {
        val ok = manager.restoreLauncherSettings()
        _ui.update { it.copy(message = if (ok) "Launcher settings restored." else "No launcher settings in the folder.") }
    }

    fun clearMessage() = _ui.update { it.copy(message = null) }
}

/** Settings → Backup & sync. */
@Composable
fun SyncScreen(onBack: () -> Unit, vm: SyncViewModel = hiltViewModel()) {
    val config by vm.manager.config.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val list by vm.instanceList.collectAsStateWithLifecycle()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri -> uri?.let(vm::pick) }
    var choose by remember { mutableStateOf(false) }
    var confirmLauncher by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.sy_back)) }
            Text(stringResource(R.string.sy_title), style = MaterialTheme.typography.titleLarge)
        }
        ui.busy?.let { b ->
            LinearProgressIndicator(Modifier.fillMaxWidth())
            if (b != "…") Text(b, Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
        }
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                VerdantCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.sy_folder), style = MaterialTheme.typography.titleMedium)
                        Text(if (config.folder == null) stringResource(R.string.sy_no_folder) else config.folderLabel, style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.sy_folder_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(onClick = { picker.launch(null) }) { Text(stringResource(if (config.folder == null) R.string.sy_choose else R.string.sy_change)) }
                    }
                }
            }
            item {
                VerdantCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(stringResource(R.string.sy_backup), style = MaterialTheme.typography.titleMedium)
                        SwitchRow(stringResource(R.string.sy_auto), stringResource(R.string.sy_auto_sum), config.autoAfterSession) { v -> vm.manager.update { it.copy(autoAfterSession = v) } }
                        SwitchRow(stringResource(R.string.sy_mods), stringResource(R.string.sy_mods_sum), config.includeMods) { v -> vm.manager.update { it.copy(includeMods = v) } }
                        SwitchRow(stringResource(R.string.sy_launcher), stringResource(R.string.sy_launcher_sum), config.includeLauncherSettings) { v -> vm.manager.update { it.copy(includeLauncherSettings = v) } }
                        Text(stringResource(R.string.sy_keep, config.keep), style = MaterialTheme.typography.bodyMedium)
                        Slider(config.keep.toFloat(), { v -> vm.manager.update { it.copy(keep = v.toInt()) } }, valueRange = 1f..20f, steps = 18)
                        if (config.lastBackupAt > 0) Text(
                            stringResource(R.string.sy_last, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(config.lastBackupAt))),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(onClick = { choose = true }, enabled = config.folder != null && ui.busy == null) { Text(stringResource(R.string.sy_backup_now)) }
                    }
                }
            }
            item {
                VerdantCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.sy_restore), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.sy_restore_sum), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        OutlinedButton(onClick = vm::findBackups, enabled = config.folder != null && ui.busy == null) { Text(stringResource(R.string.sy_find)) }
                        ui.remote?.let { remote ->
                            if (remote.isEmpty()) Text(stringResource(R.string.sy_none), style = MaterialTheme.typography.bodySmall)
                            remote.forEach { r ->
                                HorizontalDivider()
                                Row(Modifier.fillMaxWidth().clickable { vm.open(r) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(r.name, style = MaterialTheme.typography.bodyLarge)
                                        Text(stringResource(R.string.sy_snapshot_line, r.latest.device, when_(r.latest.createdAt), r.latest.worlds.size),
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    Icon(Icons.Backup, null)
                                }
                            }
                            ui.launcherFrom?.let { from ->
                                HorizontalDivider()
                                TextButton(onClick = { confirmLauncher = true }) { Text(stringResource(R.string.sy_restore_launcher, from)) }
                            }
                        }
                    }
                }
            }
            ui.message?.let { m ->
                item {
                    VerdantCard(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp)) {
                            Text(m, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = vm::clearMessage) { Text(stringResource(R.string.sy_ok)) }
                        }
                    }
                }
            }
        }
    }
    if (choose) ChooseInstances(list, onDismiss = { choose = false }) { ids -> choose = false; vm.backup(ids) }
    if (confirmLauncher) AlertDialog(
        onDismissRequest = { confirmLauncher = false },
        title = { Text(stringResource(R.string.sy_launcher_confirm_title)) },
        text = { Text(stringResource(R.string.sy_launcher_confirm)) },
        confirmButton = { TextButton(onClick = { confirmLauncher = false; vm.restoreLauncher() }) { Text(stringResource(R.string.sy_restore_go)) } },
        dismissButton = { TextButton(onClick = { confirmLauncher = false }) { Text(stringResource(R.string.sy_cancel)) } },
    )
    ui.restoring?.let { r -> RestoreDialog(r, ui.plan, ui.busy != null, vm) }
}

private fun when_(t: Long): String = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(t))

@Composable
private fun SwitchRow(title: String, summary: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(value, onChange)
    }
}

@Composable
private fun ChooseInstances(list: List<Instance>, onDismiss: () -> Unit, onConfirm: (List<String>) -> Unit) {
    val picked = remember { mutableStateMapOf<String, Boolean>().apply { list.forEach { put(it.id, true) } } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.sy_backup_now)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(list) { i ->
                    Row(Modifier.fillMaxWidth().clickable { picked[i.id] = picked[i.id] != true }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(picked[i.id] == true, { picked[i.id] = it })
                        Text(i.name)
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = picked.values.any { it }, onClick = { onConfirm(picked.filterValues { it }.keys.toList()) }) { Text(stringResource(R.string.sy_backup_go)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.sy_cancel)) } },
    )
}

@Composable
private fun statusText(s: WorldStatus) = stringResource(when (s) {
    WorldStatus.NEW -> R.string.sy_st_new
    WorldStatus.SAME -> R.string.sy_st_same
    WorldStatus.BACKUP_NEWER -> R.string.sy_st_backup_newer
    WorldStatus.DEVICE_NEWER -> R.string.sy_st_device_newer
    WorldStatus.CONFLICT -> R.string.sy_st_conflict
})

/** Choose a snapshot, then what to restore. Worlds changed on this device need an explicit choice. */
@Composable
private fun RestoreDialog(r: RemoteInstance, plan: RestorePlan?, busy: Boolean, vm: SyncViewModel) {
    // Per world: null = not chosen yet (only possible for conflicts and worlds changed here).
    val choices = remember(plan) { mutableStateMapOf<String, WorldChoice?>().apply { plan?.worlds?.forEach { w -> put(w.name, plan.defaults()[w.name].takeUnless { w.status == WorldStatus.CONFLICT || w.status == WorldStatus.DEVICE_NEWER }) } } }
    var settings by remember(plan) { mutableStateOf(plan?.local == null) }
    var mods by remember(plan) { mutableStateOf(false) }
    var snapMenu by remember { mutableStateOf(false) }
    val undecided = plan?.worlds?.filter { choices[it.name] == null }.orEmpty()
    AlertDialog(
        onDismissRequest = vm::closeRestore,
        title = { Text(stringResource(R.string.sy_restore_title, r.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(plan?.snapshot?.let { stringResource(R.string.sy_from, it.device, when_(it.createdAt)) } ?: "…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    if (r.snapshots.size > 1) {
                        TextButton(onClick = { snapMenu = true }) { Text(stringResource(R.string.sy_other)) }
                        DropdownMenu(snapMenu, { snapMenu = false }) {
                            r.snapshots.forEach { s -> DropdownMenuItem({ Text("${s.device} · ${when_(s.createdAt)}") }, { snapMenu = false; vm.open(r, s) }) }
                        }
                    }
                }
                if (plan == null) { LinearProgressIndicator(Modifier.fillMaxWidth()); return@Column }
                if (plan.local == null) Text(stringResource(R.string.sy_new_instance), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                else Row(Modifier.fillMaxWidth().clickable { settings = !settings }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(settings, { settings = it })
                    Text(stringResource(R.string.sy_settings_too), style = MaterialTheme.typography.bodyMedium)
                }
                if (plan.snapshot.includesMods) Row(Modifier.fillMaxWidth().clickable { mods = !mods }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(mods, { mods = it })
                    Text(stringResource(R.string.sy_mods_too), style = MaterialTheme.typography.bodyMedium)
                }
                if (plan.worlds.isEmpty()) Text(stringResource(R.string.sy_no_worlds), style = MaterialTheme.typography.bodySmall)
                plan.worlds.forEach { w ->
                    HorizontalDivider()
                    Text(w.name, style = MaterialTheme.typography.titleSmall)
                    Text(statusText(w.status), style = MaterialTheme.typography.bodySmall,
                        color = if (w.status == WorldStatus.CONFLICT || w.status == WorldStatus.DEVICE_NEWER) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                    when (w.status) {
                        WorldStatus.SAME -> Unit
                        WorldStatus.NEW, WorldStatus.BACKUP_NEWER -> Row(Modifier.fillMaxWidth().clickable {
                            choices[w.name] = if (choices[w.name] == WorldChoice.USE_BACKUP) WorldChoice.SKIP else WorldChoice.USE_BACKUP
                        }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(choices[w.name] == WorldChoice.USE_BACKUP, { choices[w.name] = if (it) WorldChoice.USE_BACKUP else WorldChoice.SKIP })
                            Text(stringResource(R.string.sy_restore_world), style = MaterialTheme.typography.bodyMedium)
                        }
                        WorldStatus.DEVICE_NEWER, WorldStatus.CONFLICT -> Column {
                            listOf(
                                WorldChoice.SKIP to R.string.sy_keep_device,
                                WorldChoice.USE_BACKUP to R.string.sy_use_backup,
                                WorldChoice.KEEP_BOTH to R.string.sy_keep_both,
                            ).forEach { (c, label) ->
                                Row(Modifier.fillMaxWidth().clickable { choices[w.name] = c }, verticalAlignment = Alignment.CenterVertically) {
                                    RadioButton(choices[w.name] == c, { choices[w.name] = c })
                                    Text(stringResource(label, plan.snapshot.device), style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        }
                    }
                }
                if (undecided.isNotEmpty()) Text(stringResource(R.string.sy_choose_first), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = plan != null && undecided.isEmpty() && !busy, onClick = {
                plan?.let { p -> vm.restore(p, choices.mapValues { it.value ?: WorldChoice.SKIP }, settings, mods) }
            }) { Text(stringResource(R.string.sy_restore_go)) }
        },
        dismissButton = { TextButton(onClick = vm::closeRestore) { Text(stringResource(R.string.sy_cancel)) } },
    )
}
