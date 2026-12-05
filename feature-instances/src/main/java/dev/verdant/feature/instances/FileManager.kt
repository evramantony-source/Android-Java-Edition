package dev.verdant.feature.instances

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.verdant.core.files.FileEntry
import dev.verdant.core.files.FileStore
import dev.verdant.core.files.TrashEntry
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.fileSize
import dev.verdant.ui.components.relativeTime
import dev.verdant.ui.util.Folders
import dev.verdant.ui.util.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The instance's files (Zalith's file manager): browse folders, edit config and text files,
 * rename, share, and delete into a trash that can be restored.
 */
@Composable
fun FileManagerDialog(root: File, onDismiss: () -> Unit) {
    val store = remember(root) { root.mkdirs(); FileStore(root) }
    var dir by remember { mutableStateOf(store.root) }
    var entries by remember { mutableStateOf<List<FileEntry>>(emptyList()) }
    var trash by remember { mutableStateOf<List<TrashEntry>?>(null) }
    var editing by remember { mutableStateOf<File?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<FileEntry?>(null) }
    var newFolder by remember { mutableStateOf(false) }
    var version by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val copied = stringResource(R.string.path_copied)

    fun io(block: suspend () -> Unit) = scope.launch {
        try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { error = e.message ?: e.javaClass.simpleName }
        version++
    }
    LaunchedEffect(dir, version) {
        entries = withContext(Dispatchers.IO) { runCatching { store.list(dir) }.getOrDefault(emptyList()) }
        if (trash != null) trash = withContext(Dispatchers.IO) { store.trashList() }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            val file = editing
            if (file != null) { TextEditor(store, file, onClose = { editing = null; version++ }); return@Surface }
            BackHandler {
                when {
                    trash != null -> trash = null
                    dir != store.root -> dir = dir.parentFile ?: store.root
                    else -> onDismiss()
                }
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = {
                        when {
                            trash != null -> trash = null
                            dir != store.root -> dir = dir.parentFile ?: store.root
                            else -> onDismiss()
                        }
                    }) { Icon(Icons.Back, null) }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(if (trash != null) R.string.fm_trash else R.string.fm_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        if (trash == null) Text(
                            "/" + store.relative(dir).let { if (it == ".") "" else it }, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (trash == null) {
                        IconButton(onClick = { newFolder = true }) { Icon(Icons.Add, stringResource(R.string.fm_new_folder)) }
                        IconButton(onClick = { Folders.open(context, dir, copied) }) { Icon(Icons.OpenInNew, stringResource(R.string.open_folder)) }
                        IconButton(onClick = { scope.launch { trash = withContext(Dispatchers.IO) { store.trashList() } } }) { Icon(Icons.Delete, stringResource(R.string.fm_trash)) }
                    } else if (trash!!.isNotEmpty()) TextButton(onClick = { io { store.emptyTrash() }; trash = emptyList() }) { Text(stringResource(R.string.fm_empty_trash)) }
                }
                error?.let { ErrorCard(it, null, onDismiss = { error = null }) }
                HorizontalDivider()
                val t = trash
                if (t != null) {
                    if (t.isEmpty()) Text(stringResource(R.string.fm_trash_empty), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(t, key = { it.id }) { e ->
                            Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                                Icon(if (e.isDir) Icons.Folder else Icons.Logs, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                    Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${e.originalPath} · ${relativeTime(e.deletedAt)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TextButton(onClick = { io { store.restore(e.id) } }) { Text(stringResource(R.string.fm_restore)) }
                                IconButton(onClick = { io { store.purge(e.id) } }) { Icon(Icons.Close, stringResource(R.string.fm_delete_forever)) }
                            }
                        }
                    }
                } else {
                    if (entries.isEmpty()) Text(stringResource(R.string.fm_empty_folder), Modifier.padding(24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    LazyColumn(Modifier.fillMaxSize()) {
                        items(entries, key = { it.file.path }) { e ->
                            FileRow(
                                e,
                                onOpen = {
                                    when {
                                        e.isDir -> dir = e.file
                                        FileStore.isText(e.name) -> editing = e.file
                                        else -> Share.files(context, listOf(e.file), e.name, e.name, mime = "*/*")
                                    }
                                },
                                onEdit = { editing = e.file },
                                onRename = { renaming = e },
                                onShare = { Share.files(context, listOf(e.file), e.name, e.name, mime = "*/*") },
                                onDelete = { io { store.trash(e.file) } },
                            )
                        }
                    }
                }
            }
        }
    }

    renaming?.let { e ->
        NameDialog(stringResource(R.string.fm_rename), e.name, onDismiss = { renaming = null }) { n -> renaming = null; io { store.rename(e.file, n) } }
    }
    if (newFolder) NameDialog(stringResource(R.string.fm_new_folder), "", onDismiss = { newFolder = false }) { n -> newFolder = false; io { store.createFolder(dir, n) } }
}

@Composable
private fun FileRow(e: FileEntry, onOpen: () -> Unit, onEdit: () -> Unit, onRename: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().clickable(onClick = onOpen).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (e.isDir) Icons.Folder else if (FileStore.isText(e.name)) Icons.Logs else Icons.Storage, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                (if (e.isDir) "" else fileSize(e.size) + " · ") + relativeTime(e.modified),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.More, null) }
            DropdownMenu(menu, { menu = false }) {
                if (!e.isDir && FileStore.isText(e.name)) DropdownMenuItem({ Text(stringResource(R.string.fm_edit)) }, { menu = false; onEdit() }, leadingIcon = { Icon(Icons.Edit, null) })
                DropdownMenuItem({ Text(stringResource(R.string.fm_rename)) }, { menu = false; onRename() }, leadingIcon = { Icon(Icons.Edit, null) })
                if (!e.isDir) DropdownMenuItem({ Text(stringResource(R.string.share)) }, { menu = false; onShare() }, leadingIcon = { Icon(Icons.Share, null) })
                DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { menu = false; onDelete() }, leadingIcon = { Icon(Icons.Delete, null) })
            }
        }
    }
}

@Composable
private fun NameDialog(title: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { if (name.isNotBlank()) onDone(name) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun TextEditor(store: FileStore, file: File, onClose: () -> Unit) {
    var original by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(file) {
        try {
            val t = withContext(Dispatchers.IO) { store.readText(file) }
            original = t; text = t
        } catch (e: Exception) { error = e.message }
    }
    val dirty = original != null && text != original
    fun save(then: () -> Unit = {}) = scope.launch {
        try { withContext(Dispatchers.IO) { store.writeText(file, text) }; original = text; then() } catch (e: Exception) { error = e.message }
    }
    BackHandler { if (dirty) confirm = true else onClose() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { if (dirty) confirm = true else onClose() }) { Icon(Icons.Back, null) }
            Text(file.name + if (dirty) " •" else "", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { save() }, enabled = dirty) { Text(stringResource(R.string.fm_save)) }
        }
        error?.let { ErrorCard(it, null, onDismiss = { error = null }) }
        if (original != null) OutlinedTextField(
            text, { text = it }, Modifier.fillMaxSize().padding(8.dp),
            textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace, fontSize = 12.sp),
        )
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        text = { Text(stringResource(R.string.fm_unsaved)) },
        confirmButton = { TextButton(onClick = { confirm = false; save(onClose) }) { Text(stringResource(R.string.fm_save)) } },
        dismissButton = {
            Row {
                TextButton(onClick = { confirm = false; onClose() }) { Text(stringResource(R.string.fm_discard)) }
                TextButton(onClick = { confirm = false }) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}
