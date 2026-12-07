package dev.verdant.feature.capes

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import dev.verdant.studio.CapeTools
import dev.verdant.studio.EditorControls
import dev.verdant.studio.ModelView
import dev.verdant.studio.Motion
import dev.verdant.studio.PixelCanvas
import dev.verdant.studio.PlayerModel
import dev.verdant.studio.SkinLibrary
import dev.verdant.studio.renderModel
import dev.verdant.ui.components.AccountBadge
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dev.verdant.studio.R as StudioR

@Composable
fun CapeStudioScreen(onBack: () -> Unit, vm: CapeStudioViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.capes_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        }
        if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.capes_tab_editor)) })
            Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.capes_tab_library)) })
        }
        ui.message?.let { m ->
            VerdantCard(Modifier.fillMaxWidth().padding(12.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.text ?: stringResource(m.id, *m.args.toTypedArray()), Modifier.weight(1f))
                    IconButton(onClick = vm::dismissMessage) { Icon(Icons.Close, stringResource(R.string.capes_ok)) }
                }
            }
        }
        when (tab) {
            0 -> CapeEditor(vm, ui)
            else -> CapeLibraryTab(vm, ui, onOpen = { vm.open(it); tab = 0 })
        }
    }
    if (ui.official != null && ui.officialFor != null) OfficialCapesDialog(vm, ui)
}

@Composable
private fun CapeEditor(vm: CapeStudioViewModel, ui: CapeUi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accounts by vm.accountList.collectAsStateWithLifecycle()
    var styles by remember { mutableStateOf(false) }
    var importMenu by remember { mutableStateOf(false) }
    var saveMenu by remember { mutableStateOf(false) }
    var askName by remember { mutableStateOf(false) }
    var applying by remember { mutableStateOf(false) }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readCapped(4 shl 20) } }.getOrNull() }
            val name = uri.lastPathSegment?.substringAfterLast('/')?.substringBeforeLast('.') ?: "Cape"
            if (bytes != null) vm.importBytes(bytes, name)
        }
    }
    val exportFile = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        val png = vm.exportPng()
        scope.launch(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri)?.use { it.write(png) } } }
    }
    val parts = remember(ui.view, ui.elytra) {
        if (ui.view == CapeView.CLOSE_UP) PlayerModel.capeOnly(ui.elytra)
        else PlayerModel.parts(false, if (ui.elytra) PlayerModel.Extra.ELYTRA else PlayerModel.Extra.CAPE)
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.capes_visibility), style = MaterialTheme.typography.bodySmall)
        Box(Modifier.fillMaxWidth().height(320.dp)) {
            if (ui.view != CapeView.FLAT) ModelView(
                parts, listOf(vm.skin, vm.editor.image), ui.revision, Modifier.fillMaxSize(),
                motion = if (ui.view == CapeView.PLAYER) ui.motion else Motion.STILL,
                layer = if (ui.paintOnModel) vm.editor.layer else null,
                // Only the cape (texture 1) is painted; the player under it is just for show.
                onPaint = if (ui.paintOnModel) { tex, x, y, start -> if (tex == 1) { if (start) vm.editor.beginStroke(); if (vm.editor.apply(x, y) || start) vm.changed() } } else null,
                onStrokeEnd = { vm.editor.endStroke(); vm.changed() },
                description = stringResource(R.string.capes_title),
            ) else PixelCanvas(
                vm.editor, ui.revision, Modifier.fillMaxSize(),
                onPaint = { x, y, start -> if (start) vm.editor.beginStroke(); vm.editor.apply(x, y); vm.changed() },
                onStrokeEnd = { vm.editor.endStroke(); vm.changed() },
            )
        }
        Text(stringResource(if (ui.view != CapeView.FLAT && !ui.paintOnModel) StudioR.string.studio_model_hint else StudioR.string.studio_paint_hint), style = MaterialTheme.typography.bodySmall)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(CapeView.PLAYER to R.string.capes_view_player, CapeView.CLOSE_UP to R.string.capes_view_close, CapeView.FLAT to StudioR.string.studio_view_2d).forEachIndexed { i, (v, l) ->
                SegmentedButton(ui.view == v, { vm.setView(v) }, SegmentedButtonDefaults.itemShape(i, 3)) { Text(stringResource(l)) }
            }
        }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!ui.elytra, { vm.setElytra(false) }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.capes_cape)) }
            SegmentedButton(ui.elytra, { vm.setElytra(true) }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.capes_elytra)) }
        }
        if (ui.view != CapeView.FLAT) {
            if (ui.view == CapeView.PLAYER) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(Motion.STILL to StudioR.string.studio_still, Motion.WALK to StudioR.string.studio_walk, Motion.RUN to StudioR.string.studio_run).forEach { (m, l) ->
                    FilterChip(ui.motion == m, { vm.setMotion(m) }, label = { Text(stringResource(l)) })
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.capes_paint_on_model), Modifier.weight(1f)); Switch(ui.paintOnModel, vm::setPaintOnModel)
            }
        }
        EditorControls(vm.editor, ui.revision, vm::changed, showLayers = false)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ styles = true }) { Text(stringResource(R.string.capes_templates)) }
            OutlinedButton(vm::randomize) { Text(stringResource(R.string.capes_randomize)) }
            Box {
                OutlinedButton({ importMenu = true }) { Text(stringResource(R.string.capes_import)) }
                DropdownMenu(importMenu, { importMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.capes_import_username)) }, { importMenu = false; askName = true })
                    DropdownMenuItem({ Text(stringResource(R.string.capes_import_file)) }, { importMenu = false; openFile.launch(arrayOf("image/png")) })
                }
            }
            Box {
                OutlinedButton({ saveMenu = true }) { Text(stringResource(R.string.capes_save)) }
                DropdownMenu(saveMenu, { saveMenu = false }) {
                    DropdownMenuItem({ Text(stringResource(R.string.capes_save)) }, { saveMenu = false; vm.save() })
                    DropdownMenuItem({ Text(stringResource(R.string.capes_save_copy)) }, { saveMenu = false; vm.save(asNew = true) })
                    DropdownMenuItem({ Text(stringResource(R.string.capes_export)) }, { saveMenu = false; exportFile.launch("${ui.name.ifBlank { "cape" }}.png") })
                }
            }
        }
        OutlinedTextField(ui.name, vm::setName, label = { Text(stringResource(R.string.capes_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Button({ applying = true }, Modifier.fillMaxWidth(), enabled = !ui.busy) { Text(stringResource(R.string.capes_apply)) }
    }

    if (styles) AlertDialog(
        onDismissRequest = { styles = false },
        title = { Text(stringResource(R.string.capes_templates)) },
        text = { Column { CapeTools.STYLES.forEach { s -> Text(s.name, Modifier.fillMaxWidth().clickable { vm.style(s); styles = false }.padding(vertical = 12.dp)) } } },
        confirmButton = { TextButton({ styles = false }) { Text(stringResource(R.string.capes_cancel)) } },
    )
    if (askName) NameDialog(onDismiss = { askName = false }) { vm.importUsername(it); askName = false }
    if (applying) ApplyDialog(accounts, onDismiss = { applying = false }) { vm.apply(it); applying = false }
}

@Composable
private fun NameDialog(onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.capes_import_username)) },
        text = { OutlinedTextField(text, { text = it.take(36) }, label = { Text(stringResource(R.string.capes_username)) }, singleLine = true) },
        confirmButton = { TextButton({ onDone(text.trim()) }, enabled = text.isNotBlank()) { Text(stringResource(R.string.capes_ok)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.capes_cancel)) } },
    )
}

@Composable
private fun ApplyDialog(accounts: List<Account>, onDismiss: () -> Unit, onPick: (Account) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.capes_apply_title)) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (accounts.isEmpty()) Text(stringResource(R.string.capes_no_accounts))
            accounts.forEach { a ->
                Column(Modifier.fillMaxWidth().clickable { onPick(a) }.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(a.username, Modifier.weight(1f)); AccountBadge(a.type) }
                    Text(stringResource(when (a.type) {
                        AccountType.OFFLINE -> R.string.capes_apply_offline_note
                        AccountType.AUTHLIB_INJECTOR -> R.string.capes_apply_authlib_note
                        AccountType.MICROSOFT -> R.string.capes_apply_microsoft_note
                    }), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    },
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.capes_cancel)) } },
)

@Composable
private fun OfficialCapesDialog(vm: CapeStudioViewModel, ui: CapeUi) {
    val capes = ui.official.orEmpty()
    AlertDialog(
        onDismissRequest = vm::closeOfficial,
        title = { Text(stringResource(R.string.capes_official_title, ui.officialFor?.username.orEmpty())) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.capes_official_note), style = MaterialTheme.typography.bodySmall)
                if (capes.isEmpty()) Text(stringResource(R.string.capes_official_none))
                capes.forEach { c ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CapeThumb(c.image, c.id, Modifier.size(48.dp, 60.dp))
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(c.name, style = MaterialTheme.typography.titleSmall)
                            if (c.active) Text(stringResource(R.string.capes_official_active), style = MaterialTheme.typography.bodySmall)
                        }
                        if (!c.active) TextButton({ vm.wearOfficial(c.id) }, enabled = !ui.busy) { Text(stringResource(R.string.capes_official_wear)) }
                    }
                }
                if (capes.any { it.active }) OutlinedButton({ vm.wearOfficial(null) }, enabled = !ui.busy) { Text(stringResource(R.string.capes_official_hide)) }
            }
        },
        confirmButton = { TextButton(vm::closeOfficial) { Text(stringResource(R.string.capes_close)) } },
    )
}

@Composable
private fun CapeLibraryTab(vm: CapeStudioViewModel, ui: CapeUi, onOpen: (String) -> Unit) {
    val accounts by vm.accountList.collectAsStateWithLifecycle()
    var menuFor by remember { mutableStateOf<SkinLibrary.Entry?>(null) }
    var deleting by remember { mutableStateOf<SkinLibrary.Entry?>(null) }
    var applyFor by remember { mutableStateOf<SkinLibrary.Entry?>(null) }
    var showOfficial by remember { mutableStateOf(false) }
    LazyVerticalGrid(GridCells.Adaptive(120.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (accounts.any { it.type == AccountType.MICROSOFT }) item(span = { GridItemSpan(maxLineSpan) }) {
            OutlinedButton({ showOfficial = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.capes_official_button)) }
        }
        if (ui.library.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyState(Icons.Palette, stringResource(R.string.capes_empty_library), stringResource(R.string.capes_empty_library_body))
        }
        items(ui.library, key = { it.id }) { e ->
            VerdantCard(onClick = { onOpen(e.id) }) {
                Column(Modifier.padding(8.dp)) {
                    Box {
                        val img by produceState<dev.verdant.studio.PixelImage?>(null, e.id, e.updatedAt) { value = withContext(Dispatchers.IO) { vm.thumbnail(e.id) } }
                        CapeThumb(img, e.id + e.updatedAt, Modifier.fillMaxWidth().aspectRatio(0.8f))
                        Row(Modifier.align(Alignment.TopEnd)) {
                            IconButton(onClick = { vm.toggleFavorite(e.id) }) { Icon(if (e.favorite) Icons.Star else Icons.StarOutline, stringResource(R.string.capes_favorite)) }
                            Box {
                                IconButton(onClick = { menuFor = e }) { Icon(Icons.More, null) }
                                DropdownMenu(menuFor?.id == e.id, { menuFor = null }) {
                                    DropdownMenuItem({ Text(stringResource(R.string.capes_open)) }, { menuFor = null; onOpen(e.id) })
                                    DropdownMenuItem({ Text(stringResource(R.string.capes_apply)) }, { menuFor = null; applyFor = e })
                                    DropdownMenuItem({ Text(stringResource(R.string.capes_delete)) }, { menuFor = null; deleting = e })
                                }
                            }
                        }
                    }
                    Text(e.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (ui.history.isNotEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) { Text(stringResource(R.string.capes_history), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp)) }
            items(ui.history.take(20), span = { GridItemSpan(maxLineSpan) }) { h ->
                Text(stringResource(R.string.capes_history_line, h.skinName, h.account, java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(java.util.Date(h.at))), style = MaterialTheme.typography.bodyMedium)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(24.dp)) }
    }
    deleting?.let { e ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.capes_delete_title, e.name)) },
            confirmButton = { TextButton({ vm.delete(e.id); deleting = null }) { Text(stringResource(R.string.capes_delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.capes_cancel)) } })
    }
    applyFor?.let { e -> ApplyDialog(accounts, { applyFor = null }) { a -> vm.open(e.id); vm.apply(a); applyFor = null } }
    if (showOfficial) {
        AlertDialog(
            onDismissRequest = { showOfficial = false },
            title = { Text(stringResource(R.string.capes_official_button)) },
            text = {
                Column {
                    accounts.filter { it.type == AccountType.MICROSOFT }.forEach { a ->
                        Text(a.username, Modifier.fillMaxWidth().clickable { vm.showOfficial(a); showOfficial = false }.padding(vertical = 12.dp))
                    }
                }
            },
            confirmButton = { TextButton({ showOfficial = false }) { Text(stringResource(R.string.capes_cancel)) } },
        )
    }
}

/** The cape seen from behind, drawn by the 3D renderer. */
@Composable
private fun CapeThumb(img: dev.verdant.studio.PixelImage?, key: Any, modifier: Modifier) {
    val bmp by produceState<ImageBitmap?>(null, key, img) {
        value = img?.let { withContext(Dispatchers.Default) { renderModel(PlayerModel.capeOnly(false), listOf(null, it), 160, 200, PlayerModel.View(yaw = 180f, pitch = 0f)).asImageBitmap() } }
    }
    Box(modifier, contentAlignment = Alignment.Center) { bmp?.let { Image(it, null, Modifier.fillMaxSize()) } }
}

/** Reads at most [limit] bytes (a picked file could be anything). */
internal fun java.io.InputStream.readCapped(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < limit) { val n = read(buf, 0, minOf(buf.size, limit - out.size())); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}
