package dev.verdant.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.verdant.core.model.Instance
import dev.verdant.ui.R

/** A dialog listing [instances]; [onPick] gets the one tapped. Shows a note when there are none. */
@Composable
fun InstancePickerDialog(title: String, instances: List<Instance>, onPick: (Instance) -> Unit, onDismiss: () -> Unit, note: String? = null) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 8.dp)) }
                if (instances.isEmpty()) Text(stringResource(R.string.pick_no_instances))
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(instances, key = { it.id }) { inst ->
                        Row(Modifier.fillMaxWidth().clickable { onPick(inst) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            InstanceIcon(inst.name, inst.iconPath, inst.loader, 36.dp)
                            Column(Modifier.padding(start = 12.dp)) {
                                Text(inst.name, style = MaterialTheme.typography.bodyLarge)
                                Text(listOf(inst.mcVersion, inst.loader.display).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.pick_cancel)) } },
    )
}
