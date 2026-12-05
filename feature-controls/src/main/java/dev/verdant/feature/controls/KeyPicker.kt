package dev.verdant.feature.controls

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.movtery.layer_controller.event.ClickEvent
import dev.verdant.controls.KeyNames
import dev.verdant.controls.LauncherEvents
import dev.verdant.ui.components.Pill

/** A label for a launcher event key. */
@Composable
fun launcherEventLabel(key: String): String = when (key) {
    LauncherEvents.SWITCH_IME -> stringResource(R.string.c_ev_ime)
    LauncherEvents.SWITCH_MENU -> stringResource(R.string.c_ev_menu)
    LauncherEvents.SCROLL_UP -> stringResource(R.string.c_ev_scroll_up)
    LauncherEvents.SCROLL_UP_SINGLE -> stringResource(R.string.c_ev_scroll_up_single)
    LauncherEvents.SCROLL_DOWN -> stringResource(R.string.c_ev_scroll_down)
    LauncherEvents.SCROLL_DOWN_SINGLE -> stringResource(R.string.c_ev_scroll_down_single)
    else -> KeyNames.label(key)
}

/** A label for any click event that sends input. */
@Composable
fun eventLabel(e: ClickEvent): String = when (e.type) {
    ClickEvent.Type.Key -> KeyNames.label(e.key)
    ClickEvent.Type.LauncherEvent -> launcherEventLabel(e.key)
    else -> e.key
}

/**
 * Picks a keyboard key, mouse button or (with [launcherEvents]) a launcher action. Keyboard keys
 * come back as [ClickEvent.Type.Key]; mouse buttons and launcher actions as
 * [ClickEvent.Type.LauncherEvent], as in Zalith's layout format.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun KeyPickerDialog(onDismiss: () -> Unit, launcherEvents: Boolean = true, onPick: (ClickEvent) -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.c_pick_key)) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(stringResource(R.string.c_tab_keyboard), tab == 0, { tab = 0 })
                    Pill(stringResource(R.string.c_keys_mouse), tab == 1, { tab = 1 })
                    if (launcherEvents) Pill(stringResource(R.string.c_keys_launcher), tab == 2, { tab = 2 })
                }
                if (tab == 0) OutlinedTextField(
                    query, { query = it }, Modifier.fillMaxWidth().padding(top = 8.dp),
                    singleLine = true, placeholder = { Text(stringResource(R.string.c_search_keys)) },
                    shape = MaterialTheme.shapes.small,
                )
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()).padding(top = 8.dp)) {
                    when (tab) {
                        0 -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val q = query.trim().lowercase()
                            KeyNames.KEYBOARD.filter { q.isEmpty() || KeyNames.label(it).lowercase().contains(q) || it.lowercase().contains(q) }.forEach { k ->
                                SuggestionChip(onClick = { onPick(ClickEvent(ClickEvent.Type.Key, k)); onDismiss() }, label = { Text(KeyNames.label(k)) })
                            }
                        }
                        1 -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            KeyNames.MOUSE.forEach { k ->
                                SuggestionChip(onClick = { onPick(ClickEvent(ClickEvent.Type.LauncherEvent, k)); onDismiss() }, label = { Text(KeyNames.label(k)) })
                            }
                        }
                        else -> KeyNames.LAUNCHER.forEach { k ->
                            TextButton(onClick = { onPick(ClickEvent(ClickEvent.Type.LauncherEvent, k)); onDismiss() }) { Text(launcherEventLabel(k)) }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.c_cancel)) } },
    )
}
