package dev.verdant.feature.screenshots

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.util.Share

@Composable
fun ScreenshotsScreen(onBack: () -> Unit, vm: ScreenshotsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Shot?>(null) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.shots_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.refresh() }) { Icon(Icons.Refresh, stringResource(R.string.shots_refresh)) }
        }
        ui.message?.let { m ->
            VerdantCard(Modifier.fillMaxWidth().padding(12.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(m.id, *m.args.toTypedArray()), Modifier.weight(1f))
                    IconButton(onClick = vm::dismissMessage) { Icon(Icons.Close, null) }
                }
            }
        }
        val all = ui.shots
        when {
            all == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            all.isEmpty() -> EmptyState(Icons.Screenshot, stringResource(R.string.shots_empty), stringResource(R.string.shots_empty_body))
            else -> {
                val owners = all.map { it.instance }.distinctBy { it.id }
                if (owners.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Pill(stringResource(R.string.shots_all), ui.filter == null, { vm.setFilter(null) })
                    owners.forEach { i -> Pill(i.name, ui.filter == i.id, { vm.setFilter(i.id) }) }
                }
                val shown = all.filter { ui.filter == null || it.instance.id == ui.filter }
                LazyVerticalGrid(GridCells.Adaptive(150.dp), contentPadding = PaddingValues(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(shown, key = { it.file.path }) { s ->
                        VerdantCard(Modifier.fillMaxWidth().aspectRatio(16f / 9f), onClick = { open = s }) {
                            AsyncImage(s.file, s.file.name, Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
                        }
                    }
                }
            }
        }
    }
    open?.let { s -> Viewer(s, vm, onClose = { open = null }) }
}

@Composable
private fun Viewer(s: Shot, vm: ScreenshotsViewModel, onClose: () -> Unit) {
    val context = LocalContext.current
    var deleting by remember { mutableStateOf(false) }
    val shareFailed = stringResource(R.string.shots_failed, "")
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    val zoom = rememberTransformableState { z, pan, _ ->
        scale = (scale * z).coerceIn(1f, 6f)
        offset = if (scale == 1f) Offset.Zero else offset + pan
    }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black)) {
            Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) { Icon(Icons.Close, stringResource(R.string.shots_close), tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(s.instance.name, color = Color.White, style = MaterialTheme.typography.titleMedium)
                    Text(DateUtils.formatDateTime(context, s.file.lastModified(), DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME), color = Color.White.copy(alpha = 0.7f), style = MaterialTheme.typography.bodySmall)
                }
                IconButton({ Share.files(context, listOf(s.file), s.file.name, shareFailed, if (s.file.extension.lowercase() == "png") "image/png" else "image/jpeg") }) {
                    Icon(Icons.Share, stringResource(R.string.shots_share), tint = Color.White)
                }
                IconButton({ vm.setAsBackground(s) }) { Icon(Icons.Palette, stringResource(R.string.shots_set_background), tint = Color.White) }
                IconButton({ deleting = true }) { Icon(Icons.Delete, stringResource(R.string.shots_delete), tint = Color.White) }
            }
            Box(Modifier.fillMaxSize().transformable(zoom), contentAlignment = Alignment.Center) {
                AsyncImage(s.file, s.file.name, Modifier.fillMaxWidth().graphicsLayer {
                    scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y
                }, contentScale = ContentScale.Fit)
            }
        }
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(stringResource(R.string.shots_delete)) },
        text = { Text(stringResource(R.string.shots_delete_body)) },
        confirmButton = { TextButton({ vm.delete(s); deleting = false; onClose() }) { Text(stringResource(R.string.shots_delete)) } },
        dismissButton = { TextButton({ deleting = false }) { Text(stringResource(R.string.shots_cancel)) } },
    )
}
