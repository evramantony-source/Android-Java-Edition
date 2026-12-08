package dev.verdant.feature.worlds

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.launch.QuickJoin
import dev.verdant.core.model.Instance
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstancePickerDialog
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.components.fileSize
import dev.verdant.ui.components.relativeTime
import dev.verdant.ui.util.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun WorldsScreen(onBack: () -> Unit, onPlay: (String, QuickJoin?) -> Unit, vm: WorldsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val instances by vm.instanceList.collectAsStateWithLifecycle()
    var importUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val pickZip = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { importUri = it }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.worlds_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { pickZip.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) { Icon(Icons.Download, stringResource(R.string.worlds_import)) }
            IconButton(onClick = { vm.refresh() }) { Icon(Icons.Refresh, stringResource(R.string.worlds_refresh)) }
        }
        if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        ui.message?.let { m -> MessageCard(m.text ?: stringResource(m.id, *m.args.toTypedArray()), vm::dismissMessage) }
        val all = ui.worlds
        when {
            all == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            all.isEmpty() -> EmptyState(Icons.Worlds, stringResource(R.string.worlds_empty), stringResource(R.string.worlds_empty_body))
            else -> {
                val owners = all.map { it.instance }.distinctBy { it.id }
                if (owners.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(stringResource(R.string.worlds_all), ui.filter == null, { vm.setFilter(null) })
                    owners.forEach { i -> Pill(i.name, ui.filter == i.id, { vm.setFilter(i.id) }) }
                }
                val shown = all.filter { ui.filter == null || it.instance.id == ui.filter }
                LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shown, key = { it.key }) { w -> WorldCard(w) { vm.select(w) } }
                }
            }
        }
    }
    ui.selected?.let { WorldSheet(vm, ui, it, instances, onPlay) }
    importUri?.let { uri ->
        InstancePickerDialog(stringResource(R.string.worlds_import_to), instances, onPick = { vm.importZip(uri, it); importUri = null }, onDismiss = { importUri = null })
    }
}

@Composable
internal fun MessageCard(text: String, onDismiss: () -> Unit) {
    VerdantCard(Modifier.fillMaxWidth().padding(12.dp)) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(text, Modifier.weight(1f))
            IconButton(onClick = onDismiss) { Icon(Icons.Close, null) }
        }
    }
}

@Composable
private fun WorldIcon(file: File?, size: androidx.compose.ui.unit.Dp) {
    val bmp by produceState<ImageBitmap?>(null, file) {
        value = file?.let { f -> withContext(Dispatchers.IO) { runCatching { BitmapFactory.decodeFile(f.absolutePath)?.asImageBitmap() }.getOrNull() } }
    }
    Box(Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        val b = bmp
        if (b != null) Image(b, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, filterQuality = FilterQuality.None)
        else Icon(Icons.Worlds, null)
    }
}

@Composable
internal fun gameModeName(mode: Int?, hardcore: Boolean): String = when {
    hardcore -> stringResource(R.string.worlds_mode_hardcore)
    else -> when (mode) {
        0 -> stringResource(R.string.worlds_mode_survival)
        1 -> stringResource(R.string.worlds_mode_creative)
        2 -> stringResource(R.string.worlds_mode_adventure)
        3 -> stringResource(R.string.worlds_mode_spectator)
        else -> stringResource(R.string.worlds_mode_unknown)
    }
}

@Composable
private fun WorldCard(w: WorldEntry, onClick: () -> Unit) {
    VerdantCard(Modifier.fillMaxWidth(), onClick = onClick) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            WorldIcon(w.info.iconFile, 56.dp)
            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                Text(w.info.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOf(w.instance.name, gameModeName(w.info.gameMode, w.info.hardcore)).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                if (w.info.lastPlayed > 0) Text(relativeTime(w.info.lastPlayed), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WorldSheet(vm: WorldsViewModel, ui: WorldsUi, w: WorldEntry, instances: List<Instance>, onPlay: (String, QuickJoin?) -> Unit) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var copying by remember { mutableStateOf(false) }
    val shareFailed = stringResource(R.string.worlds_failed, "")
    var restoring by remember { mutableStateOf(false) }
    val d = ui.details
    ModalBottomSheet(onDismissRequest = vm::closeDetails, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                WorldIcon(w.info.iconFile, 64.dp)
                Column(Modifier.padding(start = 12.dp)) {
                    Text(w.info.name, style = MaterialTheme.typography.titleLarge)
                    Text(w.instance.name, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (d == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else {
                Fact(stringResource(R.string.worlds_mode), gameModeName(w.info.gameMode, w.info.hardcore))
                d.seed?.let { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Fact(stringResource(R.string.worlds_seed), s.toString(), Modifier.weight(1f))
                        IconButton({ clipboard.setText(AnnotatedString(s.toString())) }) { Icon(Icons.Copy, stringResource(R.string.worlds_copy_seed)) }
                        IconButton({ vm.saveSeed(w, s) }) { Icon(Icons.StarOutline, stringResource(R.string.worlds_save_seed)) }
                    }
                }
                Fact(stringResource(R.string.worlds_play_time), d.playSeconds?.let { dev.verdant.ui.components.playTime(it * 1000) } ?: stringResource(R.string.worlds_unknown))
                Fact(stringResource(R.string.worlds_size), fileSize(d.sizeBytes))
                w.info.version?.let { Fact(stringResource(R.string.worlds_version), it) }
                if (w.info.lastPlayed > 0) Fact(stringResource(R.string.worlds_last_played), relativeTime(w.info.lastPlayed))
            }
            Button({ vm.closeDetails(); onPlay(w.instance.id, QuickJoin(world = w.info.folder.name)) }, Modifier.fillMaxWidth()) {
                Icon(Icons.Play, null); Text(stringResource(R.string.worlds_play), Modifier.padding(start = 8.dp))
            }
            Text(stringResource(R.string.worlds_play_note), style = MaterialTheme.typography.bodySmall)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(vm::showMap) { Text(stringResource(R.string.worlds_map)) }
                OutlinedButton({ vm.backup(w) }, enabled = !ui.busy) { Text(stringResource(R.string.worlds_backup)) }
                OutlinedButton({ restoring = true }, enabled = ui.backups.isNotEmpty()) { Text(stringResource(R.string.worlds_restore)) }
                OutlinedButton({ copying = true }) { Text(stringResource(R.string.worlds_copy_to)) }
                OutlinedButton({
                    vm.export(w) { zip -> Share.files(context, listOf(zip), w.info.name, shareFailed, "application/zip") }
                }, enabled = !ui.busy) { Text(stringResource(R.string.worlds_export)) }
            }
            if (ui.backups.isNotEmpty()) Text(stringResource(R.string.worlds_backups_count, ui.backups.size), style = MaterialTheme.typography.bodySmall)
            ui.map?.let { MapCard(it, vm::hideMap) }
        }
    }
    if (copying) InstancePickerDialog(stringResource(R.string.worlds_copy_to), instances.filter { it.id != w.instance.id }, onPick = { vm.copyTo(w, it); copying = false }, onDismiss = { copying = false })
    if (restoring) AlertDialog(
        onDismissRequest = { restoring = false },
        title = { Text(stringResource(R.string.worlds_restore)) },
        text = {
            Column {
                Text(stringResource(R.string.worlds_restore_note), style = MaterialTheme.typography.bodySmall)
                ui.backups.forEach { zip ->
                    HorizontalDivider()
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(relativeTime(zip.lastModified()))
                            Text(fileSize(zip.length()), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton({ vm.restore(w, zip); restoring = false }) { Text(stringResource(R.string.worlds_restore_this)) }
                        IconButton({ vm.deleteBackup(w, zip) }) { Icon(Icons.Delete, stringResource(R.string.worlds_delete_backup)) }
                    }
                }
            }
        },
        confirmButton = { TextButton({ restoring = false }) { Text(stringResource(R.string.worlds_close)) } },
    )
}

@Composable
private fun Fact(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun MapCard(map: MapState, onClose: () -> Unit) {
    VerdantCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.worlds_map), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                IconButton(onClose) { Icon(Icons.Close, null) }
            }
            val b = map.bitmap
            when {
                map.loading -> Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                b == null -> Text(stringResource(R.string.worlds_map_empty))
                else -> {
                    val img = remember(b) { b.asImageBitmap() }
                    Image(img, stringResource(R.string.worlds_map), Modifier.fillMaxWidth().aspectRatio(b.width.toFloat() / b.height).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None)
                }
            }
            Text(stringResource(R.string.worlds_map_note), style = MaterialTheme.typography.bodySmall)
        }
    }
}
