package dev.verdant.feature.instances

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.verdant.core.content.ReleaseType
import dev.verdant.ui.components.SwitchRow

/** The update checker's results (enhancement 6): pick what to update, or update all. */
@Composable
fun UpdatesDialog(state: UpdatesUi, vm: InstanceViewModel) {
    var unchecked by remember(state.list) { mutableStateOf(emptySet<String>()) }
    var backup by remember { mutableStateOf(true) }
    val selected = state.list.filter { it.current.path !in unchecked }
    AlertDialog(
        onDismissRequest = vm::closeUpdates,
        title = { Text(stringResource(R.string.updates_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (state.unchecked > 0) Text(stringResource(R.string.updates_unchecked, state.unchecked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                when {
                    state.checking -> {
                        Text(stringResource(R.string.updates_checking))
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                    }
                    state.error != null -> Text(state.error, color = MaterialTheme.colorScheme.error)
                    state.list.isEmpty() -> Text(stringResource(R.string.updates_none))
                    else -> {
                        Text(stringResource(R.string.updates_found, state.list.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        LazyColumn(Modifier.heightIn(max = 340.dp)) {
                            items(state.list, key = { it.current.path }) { u ->
                                val on = u.current.path !in unchecked
                                Row(
                                    Modifier.fillMaxWidth().clickable { unchecked = if (on) unchecked + u.current.path else unchecked - u.current.path }.padding(vertical = 2.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(on, { unchecked = if (it) unchecked - u.current.path else unchecked + u.current.path })
                                    Column(Modifier.weight(1f)) {
                                        Text(u.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        val type = when (u.version.releaseType) {
                                            ReleaseType.BETA -> stringResource(R.string.updates_beta)
                                            ReleaseType.ALPHA -> stringResource(R.string.updates_alpha)
                                            ReleaseType.RELEASE -> null
                                        }
                                        Text(
                                            listOfNotNull("${u.currentVersion} → ${u.version.versionNumber.ifBlank { u.file.fileName }}", type, u.platform.display).joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                        SwitchRow(stringResource(R.string.updates_backup), backup, { backup = it }, summary = stringResource(R.string.updates_backup_sum))
                    }
                }
            }
        },
        confirmButton = {
            if (state.list.isNotEmpty()) TextButton(onClick = { vm.applyUpdates(selected, backup) }, enabled = selected.isNotEmpty()) {
                Text(if (selected.size == state.list.size) stringResource(R.string.updates_all, selected.size) else stringResource(R.string.updates_selected, selected.size))
            }
        },
        dismissButton = { TextButton(onClick = vm::closeUpdates) { Text(stringResource(R.string.close)) } },
    )
}
