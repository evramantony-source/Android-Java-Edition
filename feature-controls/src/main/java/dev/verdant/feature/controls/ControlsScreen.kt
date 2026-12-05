package dev.verdant.feature.controls

import android.content.pm.ActivityInfo
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.controls.LayoutEntry
import dev.verdant.controls.LayoutStore
import dev.verdant.ui.components.Badge
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.util.Share
import dev.verdant.ui.util.findActivity

/**
 * Controls: the layout manager (Zalith's control management page) and every touch, mouse,
 * controller and overlay setting. Shown from Settings.
 */
@Composable
fun ControlsScreen(onBack: () -> Unit, vm: ControlsViewModel = hiltViewModel()) {
    val editing by vm.editing.collectAsStateWithLifecycle()
    editing?.let { e ->
        EditorHost(e, vm)
        return
    }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val settings by vm.settings.collectAsStateWithLifecycle()
    val entries by vm.entries.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    LifecycleResumeEffect(Unit) { vm.refresh(); onPauseOrDispose {} }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.c_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(stringResource(R.string.c_tab_layouts), tab == 0, { tab = 0 })
            Pill(stringResource(R.string.c_tab_settings), tab == 1, { tab = 1 })
        }
        message?.let { ErrorCard(it, null, onDismiss = vm::clearMessage) }
        if (tab == 0) LayoutList(entries, settings.layout, vm)
        else ControlSettingsList(settings, vm::update, vm.gyroAvailable)
    }
}

@Composable
private fun LayoutList(entries: List<LayoutEntry>, inUse: String, vm: ControlsViewModel) {
    val context = LocalContext.current
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<LayoutEntry?>(null) }
    var exporting by remember { mutableStateOf<String?>(null) }
    val importedText = stringResource(R.string.c_imported)
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val name = context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
            vm.import(uri, name) { n -> importedText.format(n) }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val name = exporting
        if (uri != null && name != null) vm.export(name, uri)
        exporting = null
    }

    SectionTitle(stringResource(R.string.c_tab_layouts)) {
        Row {
            TextButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text(stringResource(R.string.c_import)) }
            TextButton(onClick = { creating = true }) { Icon(Icons.Add, null); Text(stringResource(R.string.c_new_layout)) }
        }
    }
    Text(stringResource(R.string.c_layout_compat), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 8.dp))
    val active = inUse.ifBlank { LayoutStore.DEFAULT }.let { n -> if (entries.any { it.fileName == n }) n else LayoutStore.DEFAULT }
    entries.forEach { e ->
        LayoutCard(
            e, inUse = e.fileName == active,
            onUse = { vm.setDefault(e.fileName) },
            onEdit = { vm.edit(e.fileName) },
            onDuplicate = { vm.duplicate(e.fileName) },
            onExport = { exporting = e.fileName; exporter.launch(e.fileName) },
            onShare = {
                Share.files(context, listOf(vm.file(e.fileName)), e.name, e.name, mime = "application/json")
            },
            onDelete = { deleting = e },
        )
    }

    if (creating) {
        var title by remember { mutableStateOf("") }
        val layerName = stringResource(R.string.c_default_layer)
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(stringResource(R.string.c_new_layout)) },
            text = { OutlinedTextField(title, { title = it }, label = { Text(stringResource(R.string.c_name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { creating = false; vm.create(title.trim(), layerName, edit = true) }) { Text(stringResource(R.string.c_create)) } },
            dismissButton = { TextButton(onClick = { creating = false }) { Text(stringResource(R.string.c_cancel)) } },
        )
    }
    deleting?.let { e ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            text = { Text(if (e.isDefault) stringResource(R.string.c_delete_default) else stringResource(R.string.c_delete_confirm, e.name)) },
            confirmButton = { TextButton(onClick = { deleting = null; vm.delete(e.fileName) }) { Text(stringResource(R.string.c_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.c_cancel)) } },
        )
    }
}

@Composable
private fun LayoutCard(
    e: LayoutEntry,
    inUse: Boolean,
    onUse: () -> Unit,
    onEdit: () -> Unit,
    onDuplicate: () -> Unit,
    onExport: () -> Unit,
    onShare: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    VerdantCard(Modifier.fillMaxWidth().padding(vertical = 4.dp), onClick = if (e.problem == null) onEdit else null) {
        Row(Modifier.padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(e.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (inUse) Badge(stringResource(R.string.c_in_use), MaterialTheme.colorScheme.primary)
                    if (e.isDefault) Badge(stringResource(R.string.c_builtin), MaterialTheme.colorScheme.secondary)
                }
                val sub = listOfNotNull(
                    e.author.takeIf { it.isNotBlank() }?.let { stringResource(R.string.c_by, it) },
                    e.version.takeIf { it.isNotBlank() },
                ).joinToString(" · ")
                if (sub.isNotEmpty()) Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodySmall, maxLines = 2)
                e.problem?.let { Text(stringResource(R.string.c_broken, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            }
            if (!inUse && e.problem == null) TextButton(onClick = onUse) { Text(stringResource(R.string.c_use_default)) }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.More, null) }
                DropdownMenu(menu, { menu = false }) {
                    if (e.problem == null) DropdownMenuItem(text = { Text(stringResource(R.string.c_edit)) }, leadingIcon = { Icon(Icons.Edit, null) }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.c_duplicate)) }, leadingIcon = { Icon(Icons.Copy, null) }, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.c_export)) }, leadingIcon = { Icon(Icons.Download, null) }, onClick = { menu = false; onExport() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.c_share)) }, leadingIcon = { Icon(Icons.Share, null) }, onClick = { menu = false; onShare() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.c_delete)) }, leadingIcon = { Icon(Icons.Delete, null) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

/** The editor, full screen and in landscape like the game. */
@Composable
private fun EditorHost(e: EditingLayout, vm: ControlsViewModel) {
    val activity = LocalContext.current.findActivity()
    DisposableEffect(Unit) {
        val before = activity?.requestedOrientation
        activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (before != null) activity.requestedOrientation = before }
    }
    BackHandler {}
    Dialog(onDismissRequest = {}, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false, dismissOnBackPress = false)) {
        LayoutEditor(e.layout, onSave = vm::saveEditing, onExit = vm::closeEditor)
    }
}
