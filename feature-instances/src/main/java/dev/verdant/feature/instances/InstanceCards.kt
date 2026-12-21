package dev.verdant.feature.instances

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import dev.verdant.core.launch.LaunchState
import dev.verdant.core.model.Instance
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.LoaderBadge
import dev.verdant.ui.components.PlayButton
import dev.verdant.ui.components.playTime
import dev.verdant.ui.components.relativeTime

/** Play-button state for one instance, from the shared launch state. */
data class PlayState(val preparing: Boolean, val progress: Float?, val running: Boolean)

fun playStateOf(id: String, launch: LaunchState, running: String?) = PlayState(
    preparing = launch is LaunchState.Working && launch.instanceId == id,
    progress = (launch as? LaunchState.Working)?.takeIf { it.instanceId == id }?.progress,
    running = running == id,
)

/** Menu actions shared by grid cards, list rows and the instance page. */
class InstanceActions(
    val open: (Instance) -> Unit,
    val play: (Instance) -> Unit,
    val stop: () -> Unit,
    val pin: (Instance) -> Unit,
    val duplicate: (Instance, String) -> Unit,
    val delete: (Instance) -> Unit,
    /** Game folder for the Play button's mod-profile menu; null = no menu (feature off). */
    val profilesDir: (Instance) -> java.io.File? = { null },
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun InstanceCard(i: Instance, play: PlayState, actions: InstanceActions, modifier: Modifier = Modifier, wide: Boolean = false) {
    var menu by remember { mutableStateOf(false) }
    // The profile menu's state is made on the first long press only (it reads the mod jars), then kept
    // so a switch in progress and its result message outlive the menu.
    var profiles by remember { mutableStateOf<java.io.File?>(null) }
    var profileMenu by remember { mutableStateOf(false) }
    val longPress: (() -> Unit)? = if (actions.profilesDir(i) == null) null else ({ actions.profilesDir(i)?.let { profiles = it; profileMenu = true } })
    Surface(
        shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier.combinedClickable(onClick = { actions.open(i) }, onLongClick = { menu = true }),
    ) {
        Box {
            if (wide) Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                InstanceIcon(i.name, i.iconPath, i.loader, 48.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Title(i); Meta(i) }
                PlayButton({ actions.play(i) }, preparing = play.preparing, progress = play.progress, running = play.running, onStop = actions.stop, compact = true, onLongClick = longPress,
                    label = stringResource(dev.verdant.ui.R.string.play), stopLabel = stringResource(dev.verdant.ui.R.string.stop))
            } else Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    InstanceIcon(i.name, i.iconPath, i.loader, 48.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) { Title(i) }
                }
                Meta(i)
                PlayButton({ actions.play(i) }, Modifier.fillMaxWidth(), preparing = play.preparing, progress = play.progress, running = play.running, onStop = actions.stop, onLongClick = longPress,
                    label = stringResource(dev.verdant.ui.R.string.play), stopLabel = stringResource(dev.verdant.ui.R.string.stop))
            }
            InstanceMenu(i, menu, { menu = false }, actions)
            profiles?.let { dir ->
                val st = dev.verdant.feature.modprofiles.rememberModProfiles(dir)
                dev.verdant.feature.modprofiles.ModProfileMenu(st, profileMenu, play.running || play.preparing, { profileMenu = false }, {})
            }
        }
    }
}

@Composable
private fun Title(i: Instance) = Row(verticalAlignment = Alignment.CenterVertically) {
    if (i.pinned) { Icon(Icons.Pin, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.primary); Spacer(Modifier.width(4.dp)) }
    Text(i.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Meta(i: Instance) = Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(i.mcVersion, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        LoaderBadge(i.loader, i.loaderVersion)
    }
    Text(
        listOf(playTime(i.playTimeMs), relativeTime(i.lastPlayed)).filter { it.isNotBlank() }.joinToString(" · "),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
    )
}

@Composable
fun InstanceMenu(i: Instance, open: Boolean, onClose: () -> Unit, actions: InstanceActions) {
    var dup by remember { mutableStateOf(false) }
    var del by remember { mutableStateOf(false) }
    DropdownMenu(open, onClose) {
        DropdownMenuItem({ Text(stringResource(R.string.play)) }, { onClose(); actions.play(i) }, leadingIcon = { Icon(Icons.Play, null) })
        DropdownMenuItem({ Text(stringResource(R.string.open)) }, { onClose(); actions.open(i) }, leadingIcon = { Icon(Icons.OpenInNew, null) })
        DropdownMenuItem({ Text(stringResource(if (i.pinned) R.string.unpin else R.string.pin)) }, { onClose(); actions.pin(i) }, leadingIcon = { Icon(Icons.Pin, null) })
        DropdownMenuItem({ Text(stringResource(R.string.duplicate)) }, { onClose(); dup = true }, leadingIcon = { Icon(Icons.Copy, null) })
        DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { onClose(); del = true }, leadingIcon = { Icon(Icons.Delete, null) })
    }
    if (dup) {
        val copyName = stringResource(R.string.copy_of, i.name)
        var name by remember { mutableStateOf(copyName) }
        AlertDialog(
            onDismissRequest = { dup = false },
            title = { Text(stringResource(R.string.duplicate)) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { actions.duplicate(i, name); dup = false }, enabled = name.isNotBlank()) { Text(stringResource(R.string.duplicate)) } },
            dismissButton = { TextButton(onClick = { dup = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (del) DeleteInstanceDialog(i.name, onConfirm = { actions.delete(i); del = false }, onDismiss = { del = false })
}

@Composable
fun DeleteInstanceDialog(name: String, onConfirm: () -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    icon = { Icon(Icons.Warning, null, tint = MaterialTheme.colorScheme.error) },
    title = { Text(stringResource(R.string.delete_title, name)) },
    text = { Text(stringResource(R.string.delete_body)) },
    confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)
