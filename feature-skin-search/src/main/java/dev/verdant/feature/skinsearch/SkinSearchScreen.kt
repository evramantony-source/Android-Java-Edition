package dev.verdant.feature.skinsearch

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.skins.MineSkinApi
import dev.verdant.studio.ModelView
import dev.verdant.studio.Motion
import dev.verdant.studio.PlayerModel
import dev.verdant.studio.renderModel
import dev.verdant.ui.components.AccountBadge
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Skin & Cape Search: look up a player through Mojang's official APIs, or browse MineSkin's public
 * gallery. [onOpenInStudio] gets the Skin Studio library id of a skin saved from here.
 */
@Composable
fun SkinSearchScreen(onBack: () -> Unit, onOpenInStudio: (String) -> Unit, vm: SkinSearchViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.search_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
        }
        if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.search_tab_player)) })
            Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.search_tab_gallery)) })
        }
        val note = ui.error ?: ui.notice?.let { stringResource(it, ui.noticeArg) }
        note?.let { text ->
            VerdantCard(Modifier.fillMaxWidth().padding(12.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(text, Modifier.weight(1f))
                    IconButton(onClick = vm::dismiss) { Icon(Icons.Close, stringResource(R.string.search_ok)) }
                }
            }
        }
        when (tab) {
            0 -> PlayerTab(vm, ui, onOpenInStudio)
            else -> GalleryTab(vm, ui)
        }
    }
    ui.open?.let { f -> FoundDialog(vm, f, onOpenInStudio) }
}

@Composable
private fun PlayerTab(vm: SkinSearchViewModel, ui: SearchUi, onOpenInStudio: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(
            name, { name = it.take(36) }, label = { Text(stringResource(R.string.search_player_hint)) }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
            trailingIcon = { IconButton(onClick = { vm.lookup(name) }, enabled = name.isNotBlank() && !ui.busy) { Icon(Icons.Search, stringResource(R.string.search_go)) } },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { if (name.isNotBlank()) vm.lookup(name) }),
        )
        ui.notFound?.let { Text(stringResource(R.string.search_not_found, it)) }
        val p = ui.player
        if (p == null && ui.notFound == null) Text(stringResource(R.string.search_player_intro), style = MaterialTheme.typography.bodyMedium)
        if (p != null) {
            Text(p.title, style = MaterialTheme.typography.headlineSmall)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.search_uuid, p.uuid.orEmpty()), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                IconButton(onClick = { clipboard.setText(AnnotatedString(p.uuid.orEmpty())) }) { Icon(Icons.Copy, stringResource(R.string.search_copy_uuid)) }
            }
            Preview(p, Modifier.fillMaxWidth().height(320.dp))
            Text(
                when {
                    p.skinUrl == null -> stringResource(R.string.search_default_skin)
                    else -> stringResource(if (p.slim) R.string.search_model_slim else R.string.search_model_classic)
                } + " · " + stringResource(if (p.capeUrl != null) R.string.search_has_cape else R.string.search_no_cape),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(stringResource(R.string.search_name_history), style = MaterialTheme.typography.bodySmall)
            UseButtons(vm, p, onOpenInStudio)
        }
    }
}

@Composable
private fun Preview(f: Found, modifier: Modifier) {
    val parts = remember(f.slim, f.cape != null) { PlayerModel.parts(f.slim, if (f.cape != null) PlayerModel.Extra.CAPE else PlayerModel.Extra.NONE) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (f.skin != null) ModelView(parts, listOf(f.skin, f.cape), revision = 0, modifier = Modifier.fillMaxSize(), motion = Motion.WALK, description = f.title)
        else if (f.skinUrl != null) LinearProgressIndicator()
    }
}

@Composable
private fun UseButtons(vm: SkinSearchViewModel, f: Found, onOpenInStudio: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val accounts by vm.accountList.collectAsStateWithLifecycle()
    var applying by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { scope.launch { vm.saveToLibrary(f)?.let(onOpenInStudio) } }, enabled = f.skin != null) { Text(stringResource(R.string.search_use)) }
        OutlinedButton(onClick = { applying = true }, enabled = f.skin != null) { Text(stringResource(R.string.search_apply)) }
    }
    if (applying) AccountPicker(accounts, { applying = false }) { vm.applyTo(f, it); applying = false }
}

@Composable
private fun GalleryTab(vm: SkinSearchViewModel, ui: SearchUi) {
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(Unit) { if (!ui.galleryLoaded) vm.gallery("") }
    LazyVerticalGrid(GridCells.Adaptive(120.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(
                    query, { query = it.take(64) }, label = { Text(stringResource(R.string.search_gallery_hint)) }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    trailingIcon = { IconButton(onClick = { vm.gallery(query) }, enabled = !ui.busy) { Icon(Icons.Search, stringResource(R.string.search_go)) } },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { vm.gallery(query) }),
                )
                Text(stringResource(R.string.search_gallery_source), style = MaterialTheme.typography.bodySmall)
            }
        }
        if (ui.galleryLoaded && ui.gallery.isEmpty() && !ui.busy) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyState(Icons.Face, stringResource(R.string.search_gallery_empty))
        }
        items(ui.gallery, key = { it.uuid }) { s ->
            VerdantCard(onClick = { vm.openGallery(s) }) {
                Column(Modifier.padding(6.dp)) {
                    GalleryThumb(vm, s, Modifier.fillMaxWidth().aspectRatio(0.8f))
                    Text(s.name ?: s.uuid.take(8), style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (ui.next != null) item(span = { GridItemSpan(maxLineSpan) }) {
            OutlinedButton(onClick = { vm.gallery(ui.galleryQuery, more = true) }, enabled = !ui.busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.search_more)) }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
private fun GalleryThumb(vm: SkinSearchViewModel, s: MineSkinApi.Skin, modifier: Modifier) {
    // Thumbnails are drawn classic; the exact model is only fetched when a skin is opened.
    val bmp by produceState<ImageBitmap?>(null, s.uuid) {
        value = vm.image(s.imageUrl)?.let { img -> withContext(Dispatchers.Default) { renderModel(PlayerModel.parts(false), listOf(img), 160, 200).asImageBitmap() } }
    }
    Box(modifier, contentAlignment = Alignment.Center) { bmp?.let { Image(it, s.name, Modifier.fillMaxSize()) } }
}

@Composable
private fun FoundDialog(vm: SkinSearchViewModel, f: Found, onOpenInStudio: (String) -> Unit) = AlertDialog(
    onDismissRequest = vm::close,
    title = { Text(f.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Preview(f, Modifier.fillMaxWidth().height(280.dp))
            Text(stringResource(if (f.slim) R.string.search_model_slim else R.string.search_model_classic), style = MaterialTheme.typography.bodySmall)
            UseButtons(vm, f, onOpenInStudio)
        }
    },
    confirmButton = { TextButton(vm::close) { Text(stringResource(R.string.search_close)) } },
)

@Composable
private fun AccountPicker(accounts: List<Account>, onDismiss: () -> Unit, onPick: (Account) -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.search_apply_title)) },
    text = {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (accounts.isEmpty()) Text(stringResource(R.string.search_no_accounts))
            accounts.forEach { a ->
                Column(Modifier.fillMaxWidth().clickable { onPick(a) }.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) { Text(a.username, Modifier.weight(1f)); AccountBadge(a.type) }
                    Text(stringResource(if (a.type == AccountType.OFFLINE) R.string.search_apply_offline_note else R.string.search_apply_online_note), style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    },
    confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.search_cancel)) } },
)
