package dev.verdant.feature.servers

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.home.SavedServer
import dev.verdant.core.home.ServerPing
import dev.verdant.core.launch.QuickJoin
import dev.verdant.core.model.Instance
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstancePickerDialog
import dev.verdant.ui.components.VerdantCard

@Composable
fun ServersScreen(onBack: () -> Unit, onPlay: (String, QuickJoin?) -> Unit, vm: ServersViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val instances by vm.instanceList.collectAsStateWithLifecycle()
    var editing by remember { mutableStateOf<SavedServer?>(null) }
    var adding by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var joining by remember { mutableStateOf<SavedServer?>(null) }
    var deleting by remember { mutableStateOf<SavedServer?>(null) }
    var menu by remember { mutableStateOf(false) }

    fun join(s: SavedServer) {
        val inst = s.instanceId?.takeIf { id -> instances.any { it.id == id } }
        if (inst != null) onPlay(inst, QuickJoin(server = s.address)) else joining = s
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.servers_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = vm::pingAll) { Icon(Icons.Refresh, stringResource(R.string.servers_refresh)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Add, stringResource(R.string.servers_add)) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.servers_add)) }, { menu = false; adding = true })
                    DropdownMenuItem({ Text(stringResource(R.string.servers_import)) }, { menu = false; importing = true })
                }
            }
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
        if (ui.servers.isEmpty()) EmptyState(Icons.Servers, stringResource(R.string.servers_empty), stringResource(R.string.servers_empty_body)) {
            Button({ adding = true }) { Text(stringResource(R.string.servers_add)) }
        }
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ui.servers, key = { it.id }) { s ->
                ServerCard(s, ui.pings[s.id], instances.firstOrNull { it.id == s.instanceId }, onJoin = { join(s) }, onEdit = { editing = s }, onDelete = { deleting = s }, onPing = { vm.ping(s) })
            }
        }
    }
    if (adding || editing != null) ServerDialog(editing, instances, onDismiss = { adding = false; editing = null }) { name, address, inst ->
        vm.save(editing, name, address, inst); adding = false; editing = null
    }
    if (importing) InstancePickerDialog(stringResource(R.string.servers_import_from), instances, onPick = { vm.importFrom(it); importing = false }, onDismiss = { importing = false })
    joining?.let { s ->
        InstancePickerDialog(stringResource(R.string.servers_join_with), instances, note = stringResource(R.string.servers_join_note), onPick = { inst ->
            vm.setInstance(s, inst.id); joining = null; onPlay(inst.id, QuickJoin(server = s.address))
        }, onDismiss = { joining = null })
    }
    deleting?.let { s ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.servers_delete)) },
            text = { Text(stringResource(R.string.servers_delete_body, s.name)) },
            confirmButton = { TextButton({ vm.delete(s); deleting = null }) { Text(stringResource(R.string.servers_delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.servers_cancel)) } },
        )
    }
}

@Composable
private fun ServerCard(s: SavedServer, ping: Ping?, instance: Instance?, onJoin: () -> Unit, onEdit: () -> Unit, onDelete: () -> Unit, onPing: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    VerdantCard(Modifier.fillMaxWidth(), onClick = onJoin) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            val icon = ping?.status?.icon
            val bmp = remember(icon) { icon?.let { runCatching { BitmapFactory.decodeByteArray(it, 0, it.size)?.asImageBitmap() }.getOrNull() } }
            Box(Modifier.size(56.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
                if (bmp != null) Image(bmp, null, Modifier.size(56.dp), filterQuality = FilterQuality.None) else Icon(Icons.Servers, null)
            }
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(s.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                when {
                    ping == null || ping.loading -> Text(stringResource(R.string.servers_pinging), style = MaterialTheme.typography.bodySmall)
                    ping.status != null -> {
                        val st = ping.status
                        Text(ServerPing.stripCodes(st.motd).lines().filter { it.isNotBlank() }.joinToString("\n") { it.trim() }, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.servers_status, st.online, st.max, st.pingMs, ServerPing.stripCodes(st.version)), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    else -> Text(stringResource(R.string.servers_offline, ping.error ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, maxLines = 2)
                }
                Text(listOfNotNull(s.address, instance?.name).joinToString(" · "), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (ping?.loading == true) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            Box {
                IconButton({ menu = true }) { Icon(Icons.More, null) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.servers_join)) }, { menu = false; onJoin() })
                    DropdownMenuItem({ Text(stringResource(R.string.servers_refresh)) }, { menu = false; onPing() })
                    DropdownMenuItem({ Text(stringResource(R.string.servers_edit)) }, { menu = false; onEdit() })
                    DropdownMenuItem({ Text(stringResource(R.string.servers_delete)) }, { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun ServerDialog(existing: SavedServer?, instances: List<Instance>, onDismiss: () -> Unit, onSave: (String, String, String?) -> Unit) {
    var name by remember { mutableStateOf(existing?.name ?: "") }
    var address by remember { mutableStateOf(existing?.address ?: "") }
    var inst by remember { mutableStateOf(existing?.instanceId) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (existing == null) R.string.servers_add else R.string.servers_edit)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(64) }, label = { Text(stringResource(R.string.servers_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(address, { address = it.take(255).trim() }, label = { Text(stringResource(R.string.servers_address)) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    placeholder = { Text("play.example.net") })
                ChoiceRow(stringResource(R.string.servers_instance), inst, listOf<Pair<String?, String>>(null to stringResource(R.string.servers_ask)) + instances.map { it.id to it.name }, { inst = it })
                Text(stringResource(R.string.servers_srv_note), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton({ onSave(name, address, inst) }, enabled = address.isNotBlank()) { Text(stringResource(R.string.servers_save)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.servers_cancel)) } },
    )
}
