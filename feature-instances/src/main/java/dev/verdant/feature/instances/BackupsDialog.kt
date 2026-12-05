package dev.verdant.feature.instances

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.backup.Backup
import dev.verdant.ui.components.SwitchRow
import dev.verdant.ui.components.fileSize
import dev.verdant.ui.components.Icons
import dev.verdant.ui.util.Share
import java.text.DateFormat
import java.util.Date

/** Instance backups (enhancement 4): make, restore, share and delete them. */
@Composable
fun BackupsDialog(name: String, vm: InstanceViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val backups by vm.backups.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.refreshBackups() }
    var creating by remember { mutableStateOf(false) }
    var restoring by remember { mutableStateOf<Backup?>(null) }
    var deleting by remember { mutableStateOf<Backup?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) { vm.importBackup(uri); onDismiss() } }
    val shareTitle = stringResource(R.string.backup_share_title, name)
    val noFile = stringResource(R.string.backup_missing)
    val dates = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.backups_title, name)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.backups_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val list = backups
                when {
                    list == null -> Text(stringResource(R.string.backups_loading))
                    list.isEmpty() -> Text(stringResource(R.string.backups_empty), style = MaterialTheme.typography.bodyMedium)
                    else -> LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        items(list, key = { it.file.path }) { b ->
                            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(dates.format(Date(b.info.createdAt)), fontWeight = FontWeight.SemiBold)
                                    Text(
                                        listOfNotNull(fileSize(b.size), b.info.note.ifBlank { null }, if (!b.info.includesWorlds) stringResource(R.string.backup_no_worlds) else null).joinToString(" · "),
                                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                IconButton(onClick = { restoring = b }) { Icon(Icons.Restore, stringResource(R.string.backup_restore)) }
                                IconButton(onClick = { Share.files(context, listOf(b.file), shareTitle, noFile, "application/zip") }) { Icon(Icons.Share, stringResource(R.string.share)) }
                                IconButton(onClick = { deleting = b }) { Icon(Icons.Delete, stringResource(R.string.delete)) }
                            }
                        }
                    }
                }
                OutlinedButton(onClick = { pick.launch(arrayOf("application/zip", "application/octet-stream")) }) { Text(stringResource(R.string.backup_import)) }
            }
        },
        confirmButton = { TextButton(onClick = { creating = true }) { Text(stringResource(R.string.backup_create)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )

    if (creating) {
        var note by remember { mutableStateOf("") }
        var worlds by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.backup_create)) },
            text = {
                Column {
                    OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.backup_note)) }, singleLine = true)
                    SwitchRow(stringResource(R.string.include_worlds), worlds, { worlds = it })
                }
            },
            confirmButton = { TextButton(onClick = { vm.createBackup(note, worlds); creating = false }) { Text(stringResource(R.string.backup_create)) } },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    restoring?.let { b ->
        var replace by remember(b) { mutableStateOf(true) }
        var newName by remember(b) { mutableStateOf(b.info.name + " (restored)") }
        AlertDialog(
            onDismissRequest = { restoring = null },
            title = { Text(stringResource(R.string.backup_restore)) },
            text = {
                Column {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(replace, { replace = true })
                        Column { Text(stringResource(R.string.backup_replace), fontWeight = FontWeight.SemiBold); Text(stringResource(R.string.backup_replace_body), style = MaterialTheme.typography.bodySmall) }
                    }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(!replace, { replace = false })
                        Column { Text(stringResource(R.string.backup_as_new), fontWeight = FontWeight.SemiBold); Text(stringResource(R.string.backup_as_new_body), style = MaterialTheme.typography.bodySmall) }
                    }
                    if (!replace) OutlinedTextField(newName, { newName = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
                }
            },
            confirmButton = {
                TextButton(onClick = { vm.restoreBackup(b, replace, newName.takeIf { !replace }); restoring = null; onDismiss() }, enabled = replace || newName.isNotBlank()) {
                    Text(stringResource(R.string.backup_restore))
                }
            },
            dismissButton = { TextButton(onClick = { restoring = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    deleting?.let { b ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.backup_delete_title)) },
            text = { Text(stringResource(R.string.backup_delete_body, dates.format(Date(b.info.createdAt)))) },
            confirmButton = { TextButton(onClick = { vm.deleteBackup(b); deleting = null }) { Text(stringResource(R.string.delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}
