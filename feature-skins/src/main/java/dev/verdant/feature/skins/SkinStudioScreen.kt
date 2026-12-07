package dev.verdant.feature.skins

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.studio.EditorControls
import dev.verdant.studio.ModelView
import dev.verdant.studio.Motion
import dev.verdant.studio.PixelCanvas
import dev.verdant.studio.PlayerModel
import dev.verdant.studio.SkinLibrary
import dev.verdant.studio.SkinTools
import dev.verdant.studio.renderModel
import dev.verdant.ui.components.AccountBadge
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import dev.verdant.studio.R as StudioR

@Composable
fun SkinStudioScreen(onBack: () -> Unit, vm: SkinStudioViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.skins_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        }
        if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.skins_tab_editor)) })
            Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.skins_tab_library)) })
        }
        ui.message?.let { m ->
            VerdantCard(Modifier.fillMaxWidth().padding(12.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.text ?: stringResource(m.id, *m.args.toTypedArray()), Modifier.weight(1f))
                    IconButton(onClick = vm::dismissMessage) { Icon(Icons.Close, stringResource(R.string.skins_ok)) }
                }
            }
        }
        when (tab) {
            0 -> SkinEditor(vm, ui)
            else -> SkinLibraryTab(vm, ui, onOpen = { vm.open(it); tab = 0 })
        }
    }
}

@Composable
private fun SkinEditor(vm: SkinStudioViewModel, ui: SkinUi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by vm.accountList.collectAsStateWithLifecycle()
    var templates by remember { mutableStateOf(false) }
    var importMenu by remember { mutableStateOf(false) }
    var saveMenu by remember { mutableStateOf(false) }
    var askName by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readCapped(8 shl 20) } }.getOrNull() }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Skin"
            if (bytes != null) vm.importBytes(bytes, name)
        }
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val png = vm.exportPng()
        scope.launch(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(png) } } }
    }
    val parts = remember(ui.slim) { PlayerModel.parts(ui.slim) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.fillMaxWidth().height(320.dp)) {
            if (ui.view3d) ModelView(
                parts, listOf(vm.editor.image), ui.revision, Modifier.fillMaxSize(),
                motion = ui.motion, showOverlay = ui.showOverlay,
                layer = if (ui.paintOnModel) vm.editor.layer else null,
                onPaint = if (ui.paintOnModel) { _, x, y, start -> if (start) vm.editor.beginStroke(); if (vm.editor.apply(x, y) || start) vm.changed() } else null,
                onStrokeEnd = { vm.editor.endStroke(); vm.changed() },
                description = stringResource(R.string.skins_title),
            ) else PixelCanvas(
                vm.editor, ui.revision, Modifier.fillMaxSize(),
                onPaint = { x, y, start -> if (start) vm.editor.beginStroke(); vm.editor.apply(x, y); vm.changed() },
                onStrokeEnd = { vm.editor.endStroke(); vm.changed() },
            )
        }
        Text(stringResource(if (ui.view3d && !ui.paintOnModel) StudioR.string.studio_model_hint else StudioR.string.studio_paint_hint), style = MaterialTheme.typography.bodySmall)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!ui.view3d, { vm.setView3d(false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(StudioR.string.studio_view_2d)) }
            SegmentedButton(ui.view3d, { vm.setView3d(true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(StudioR.string.studio_view_3d)) }
        }
        if (ui.view3d) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Motion.STILL to StudioR.string.studio_still, Motion.WALK to StudioR.string.studio_walk, Motion.RUN to StudioR.string.studio_run).forEach { (m, l) ->
                    FilterChip(ui.motion == m, { vm.setMotion(m) }, label = { Text(stringResource(l)) })
                }
            }
            SwitchLine(stringResource(R.string.skins_paint_on_model), ui.paintOnModel, vm::setPaintOnModel)
            SwitchLine(stringResource(StudioR.string.studio_show_overlay), ui.showOverlay, vm::setShowOverlay)
        }
        EditorControls(vm.editor, ui.revision, vm::changed, showLayers = true)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!ui.slim, { vm.setSlim(false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.skins_classic)) }
            SegmentedButton(ui.slim, { vm.setSlim(true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.skins_slim)) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ templates = true }) { Text(stringResource(R.string.skins_templates)) }
            OutlinedButton(vm::randomize) { Text(stringResource(R.string.skins_randomize)) }
            Box {
                OutlinedButton({ importMenu = true }) { Text(stringResource(R.string.skins_import)) }
                DropdownMenu(importMenu, { importMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.skins_import_username)) }, { importMenu = false; askName = true })
                    DropdownMenuItem({ Text(stringResource(R.string.skins_import_file)) }, { importMenu = false; openFile.launch(arrayOf("image/png")) })
                }
            }
            Box {
                OutlinedButton({ saveMenu = true }) { Text(stringResource(R.string.skins_save)) }
                DropdownMenu(saveMenu, { saveMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.skins_save)) }, { saveMenu = false; vm.save() })
                    DropdownMenuItem({ Text(stringResource(R.string.skins_save_copy)) }, { saveMenu = false; vm.save(asNew = true) })
                    DropdownMenuItem({ Text(stringResource(R.string.skins_export)) }, { saveMenu = false; exportFile.launch("${ui.name.ifBlank { "skin" }}.png") })
                }
            }
        }
        OutlinedTextField(ui.name, vm::setName, label = { Text(stringResource(R.string.skins_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button({ applying = true }, Modifier.fillMaxWidth(), enabled = !ui.busy) { Text(stringResource(R.string.skins_apply)) }
    }

    if (templates) AlertDialog(
        onDismissRequest = { templates = false },
        title = { Text(stringResource(R.string.skins_templates_title)) },
        text = {
            Column {
                SkinTools.TEMPLATES.forEach { t ->
                    Text(t.name, Modifier.fillMaxWidth().clickable { vm.template(t); templates = false }.padding(vertical = 12.dp))
                }
            }
        },
        confirmButton = { TextButton({ templates = false }) { Text(stringResource(R.string.skins_cancel)) } },
    )
    if (askName) TextDialog(stringResource(R.string.skins_import_username_title), stringResource(R.string.skins_username), "", onDismiss = { askName = false }) { vm.importUsername(it); askName = false }
    if (applying) ApplyDialog(accounts, onDismiss = { applying = false }) { vm.apply(it); applying = false }
}

@Composable
private fun SwitchLine(label: String, checked: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) { Text(label, Modifier.weight(1f)); Switch(checked, onChange) }

@Composable
internal fun ApplyDialog(accounts: List<Account>, onDismiss: () -> Unit, onPick: (Account) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.skins_apply_title)) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (accounts.isEmpty()) Text(stringResource(R.string.skins_no_accounts))
            accounts.forEach { a ->
                Column(Modifier.fillMaxWidth().clickable { onPick(a) }.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(a.username, Modifier.weight(1f)); AccountBadge(a.type) }
                    Text(stringResource(if (a.type == AccountType.OFFLINE) R.string.skins_apply_offline_note else R.string.skins_apply_online_note), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    },
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.skins_cancel)) } },
)

@Composable
internal fun TextDialog(title: String, label: String, initial: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { TextButton({ onDone(text.trim()) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.skins_ok)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.skins_cancel)) } },
    )
}

@Composable
private fun SkinLibraryTab(vm: SkinStudioViewModel, ui: SkinUi, onOpen: (String) -> Unit) {
    val accounts by vm.accountList.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var menuFor by remember { mutableStateOf<SkinLibrary.Entry?>(null) }
    var renaming by remember { mutableStateOf<SkinLibrary.Entry?>(null) }
    var tagging by remember { mutableStateOf<SkinLibrary.Entry?>(null) }
    var deleting by remember { mutableStateOf<SkinLibrary.Entry?>(null) }
    var applyFor by remember { mutableStateOf<SkinLibrary.Entry?>(null) }
    val shown = remember(ui.library, query, tag, favorites) { vm.library.search(query, tag, favorites) }

    LazyVerticalGrid(GridCells.Adaptive(140.dp), Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.skins_search_library)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(favorites, { favorites = !favorites }, label = { Text(stringResource(R.string.skins_favorites)) })
                    FilterChip(tag == null, { tag = null }, label = { Text(stringResource(R.string.skins_all_tags)) })
                    ui.tags.forEach { t -> FilterChip(tag == t, { tag = if (tag == t) null else t }, label = { Text(t) }) }
                }
            }
        }
        if (shown.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyState(Icons.Face, stringResource(R.string.skins_empty_library), stringResource(R.string.skins_empty_library_body))
        }
        items(shown, key = { it.id }) { e ->
            VerdantCard(onClick = { onOpen(e.id) }) {
                Column(Modifier.padding(8.dp)) {
                    Box {
                        Thumbnail(vm, e, Modifier.fillMaxWidth().aspectRatio(0.8f))
                        Row(Modifier.align(Alignment.TopEnd)) {
                            IconButton(onClick = { vm.toggleFavorite(e.id) }) { Icon(if (e.favorite) Icons.Star else Icons.StarOutline, stringResource(R.string.skins_favorite)) }
                            Box {
                                IconButton(onClick = { menuFor = e }) { Icon(Icons.More, null) }
                                DropdownMenu(menuFor?.id == e.id, { menuFor = null }) {
                                    DropdownMenuItem({ Text(stringResource(R.string.skins_open)) }, { menuFor = null; onOpen(e.id) })
                                    DropdownMenuItem({ Text(stringResource(R.string.skins_apply)) }, { menuFor = null; applyFor = e })
                                    DropdownMenuItem({ Text(stringResource(R.string.skins_rename)) }, { menuFor = null; renaming = e })
                                    DropdownMenuItem({ Text(stringResource(R.string.skins_edit_tags)) }, { menuFor = null; tagging = e })
                                    DropdownMenuItem({ Text(stringResource(R.string.skins_delete)) }, { menuFor = null; deleting = e })
                                }
                            }
                        }
                    }
                    Text(e.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (e.tags.isNotEmpty()) Text(e.tags.joinToString(", "), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (ui.history.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(R.string.skins_history), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
            items(ui.history.take(20), span = { GridItemSpan(maxLineSpan) }) { h ->
                Text(stringResource(R.string.skins_history_line, h.skinName, h.account, DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(h.at))), style = MaterialTheme.typography.bodyMedium)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(24.dp)) }
    }
    renaming?.let { e -> TextDialog(stringResource(R.string.skins_rename), stringResource(R.string.skins_name), e.name, { renaming = null }) { vm.rename(e.id, it); renaming = null } }
    tagging?.let { e -> TextDialog(stringResource(R.string.skins_edit_tags), stringResource(R.string.skins_tags_hint), e.tags.joinToString(", "), { tagging = null }) { vm.setTags(e.id, it); tagging = null } }
    deleting?.let { e ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.skins_delete_title, e.name)) },
            confirmButton = { TextButton({ vm.delete(e.id); deleting = null }) { Text(stringResource(R.string.skins_delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.skins_cancel)) } })
    }
    applyFor?.let { e -> ApplyDialog(accounts, { applyFor = null }) { a -> vm.open(e.id); vm.apply(a); applyFor = null } }
}

@Composable
private fun Thumbnail(vm: SkinStudioViewModel, e: SkinLibrary.Entry, modifier: Modifier) {
    val bmp by produceState<ImageBitmap?>(null, e.id, e.updatedAt) {
        value = withContext(Dispatchers.Default) {
            vm.thumbnail(e.id)?.let { img -> renderModel(PlayerModel.parts(e.slim), listOf(img), 200, 250).asImageBitmap() }
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) { bmp?.let { Image(it, e.name, Modifier.fillMaxSize()) } ?: Spacer(Modifier.size(1.dp).width(1.dp)) }
}

/** Reads at most [limit] bytes (a picked file could be anything). */
internal fun java.io.InputStream.readCapped(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < limit) { val n = read(buf, 0, minOf(buf.size, limit - out.size())); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}
