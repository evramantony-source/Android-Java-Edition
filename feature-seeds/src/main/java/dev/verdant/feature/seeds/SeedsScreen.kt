package dev.verdant.feature.seeds

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.home.SavedSeed
import dev.verdant.core.launch.QuickJoin
import dev.verdant.core.model.Instance
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstancePickerDialog
import dev.verdant.ui.components.VerdantCard

@Composable
fun SeedsScreen(onBack: () -> Unit, onPlay: (String, QuickJoin?) -> Unit, vm: SeedsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val instances by vm.instanceList.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<SavedSeed?>(null) }
    var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SavedSeed?>(null) }
    var creatingFor by remember { mutableStateOf<SavedSeed?>(null) }
    var target by remember { mutableStateOf<Instance?>(null) }
    val clipboard = LocalClipboardManager.current

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.seeds_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { adding = true }) { Icon(Icons.Add, stringResource(R.string.seeds_add)) }
        }
        if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        ui.message?.let { m ->
            VerdantCard(Modifier.fillMaxWidth().padding(12.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(m.id, *m.args.toTypedArray()), Modifier.weight(1f))
                    IconButton(onClick = vm::dismissMessage) { Icon(Icons.Close, null) }
                }
            }
        }
        if (ui.seeds.isEmpty()) EmptyState(Icons.Worlds, stringResource(R.string.seeds_empty), stringResource(R.string.seeds_empty_body)) {
            Button({ adding = true }) { Text(stringResource(R.string.seeds_add)) }
        }
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ui.seeds, key = { it.id }) { s ->
                VerdantCard(Modifier.fillMaxWidth(), onClick = { editing = s }) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.text, style = MaterialTheme.typography.titleMedium)
                                if (s.text != s.value.toString()) Text(stringResource(R.string.seeds_value, s.value), style = MaterialTheme.typography.bodySmall)
                                s.version?.let { Text(stringResource(R.string.seeds_for_version, it), style = MaterialTheme.typography.bodySmall) }
                            }
                            IconButton({ clipboard.setText(AnnotatedString(s.value.toString())) }) { Icon(Icons.Copy, stringResource(R.string.seeds_copy)) }
                            IconButton({ deleting = s }) { Icon(Icons.Delete, stringResource(R.string.seeds_delete)) }
                        }
                        if (s.note.isNotBlank()) Text(s.note, style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton({ creatingFor = s }, Modifier.padding(top = 6.dp)) { Text(stringResource(R.string.seeds_create_world)) }
                    }
                }
            }
        }
    }
    if (adding || editing != null) SeedDialog(editing, onDismiss = { adding = false; editing = null }) { text, note, version ->
        vm.save(editing, text, note, version); adding = false; editing = null
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.seeds_delete)) },
            text = { Text(stringResource(R.string.seeds_delete_body, s.text)) },
            confirmButton = { TextButton({ vm.delete(s); deleting = null }) { Text(stringResource(R.string.seeds_delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.seeds_cancel)) } },
        )
    }
    creatingFor?.let { s ->
        val t = target
        if (t == null) InstancePickerDialog(stringResource(R.string.seeds_pick_instance), instances, onPick = { target = it }, onDismiss = { creatingFor = null })
        else NewWorldDialog(s, t, onDismiss = { creatingFor = null; target = null }) { name, mode, hardcore, play ->
            vm.createWorld(s, t, name, mode, hardcore, play) { id, folder -> onPlay(id, QuickJoin(world = folder)) }
            creatingFor = null; target = null
        }
    }
}

@Composable
private fun SeedDialog(existing: SavedSeed?, onDismiss: () -> Unit, onSave: (String, String, String) -> Unit) {
    var text by remember { mutableStateOf(existing?.text ?: "") }
    var note by remember { mutableStateOf(existing?.note ?: "") }
    var version by remember { mutableStateOf(existing?.version ?: "") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.seeds_add else R.string.seeds_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(text, { text = it.take(64) }, label = { Text(stringResource(R.string.seeds_seed)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(stringResource(R.string.seeds_seed_hint), style = MaterialTheme.typography.bodySmall)
                OutlinedTextField(note, { note = it.take(500) }, label = { Text(stringResource(R.string.seeds_note)) }, modifier = Modifier.fillMaxWidth(), minLines = 2)
                OutlinedTextField(version, { version = it.take(32) }, label = { Text(stringResource(R.string.seeds_version)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton({ onSave(text, note, version) }) { Text(stringResource(R.string.seeds_save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.seeds_cancel)) } },
    )
}

@Composable
private fun NewWorldDialog(seed: SavedSeed, instance: Instance, onDismiss: () -> Unit, onCreate: (String, Int, Boolean, Boolean) -> Unit) {
    var name by remember { mutableStateOf(seed.note.lineSequence().firstOrNull()?.take(32)?.ifBlank { null } ?: "Seed ${seed.text}".take(32)) }
    var mode by remember { mutableIntStateOf(0) }
    var hardcore by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.seeds_new_world_in, instance.name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(32) }, label = { Text(stringResource(R.string.seeds_world_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(R.string.seeds_survival, R.string.seeds_creative, R.string.seeds_adventure).forEachIndexed { i, l ->
                        SegmentedButton(mode == i, { mode = i; if (i != 0) hardcore = false }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(stringResource(l)) }
                    }
                }
                if (mode == 0) Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(hardcore, { hardcore = it }); Text(stringResource(R.string.seeds_hardcore))
                }
                Text(stringResource(R.string.seeds_new_world_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ onCreate(name, mode, hardcore, true) }) { Text(stringResource(R.string.seeds_create_play)) } },
        dismissButton = { TextButton({ onCreate(name, mode, hardcore, false) }) { Text(stringResource(R.string.seeds_create_only)) } },
    )
}
