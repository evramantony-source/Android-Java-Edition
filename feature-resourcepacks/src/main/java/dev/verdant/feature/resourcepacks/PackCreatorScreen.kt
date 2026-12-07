package dev.verdant.feature.resourcepacks

import android.graphics.BitmapFactory
import android.media.MediaPlayer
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.model.Instance
import dev.verdant.core.packs.PackProject
import dev.verdant.core.packs.SoundAsset
import dev.verdant.studio.EditorControls
import dev.verdant.studio.PixelCanvas
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.util.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Resource Pack Creator: pick a pack (or make one), then change textures, sounds, strings and item
 * models; export, install or test it. [onPlay] launches the given instance.
 */
@Composable
fun PackCreatorScreen(onBack: () -> Unit, onPlay: (String) -> Unit, vm: PackViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize()) {
        val current = ui.current
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { when { ui.texture != null -> vm.closeTexture(); current != null -> vm.closeProject(); else -> onBack() } }) { Icon(Icons.Back, null) }
            Text(
                ui.texture?.path?.substringAfterLast('/') ?: current?.name ?: stringResource(R.string.packs_title),
                style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            if (ui.texture != null) TextButton(vm::saveTexture, enabled = !ui.busy) { Text(stringResource(R.string.packs_save)) }
        }
        if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        ui.message?.let { m ->
            VerdantCard(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(m.text ?: stringResource(m.id, *m.args.toTypedArray()), Modifier.weight(1f))
                    IconButton(onClick = vm::dismissMessage) { Icon(Icons.Close, stringResource(R.string.packs_ok)) }
                }
            }
        }
        when {
            current == null -> ProjectList(vm, ui)
            ui.texture != null -> TextureEditorPane(vm, ui)
            else -> ProjectTabs(vm, ui, current, onPlay)
        }
    }
}

// Project list and wizard ----------------------------------------------------------------------------

@Composable
private fun ProjectList(vm: PackViewModel, ui: PackUi) {
    var creating by rememberSaveable { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<PackProject.Meta?>(null) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Text(stringResource(R.string.packs_intro), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Button({ creating = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.packs_new)) }
        }
        if (ui.projects.isEmpty()) item { EmptyState(Icons.ResourcePacks, stringResource(R.string.packs_empty)) }
        items(ui.projects, key = { it.id }) { m ->
            VerdantCard(Modifier.fillMaxWidth(), onClick = { vm.open(m.id) }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    PngFile(vm.icon(m), m.updatedAt, Modifier.size(48.dp))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(m.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(stringResource(R.string.packs_for_version, m.versionId), style = MaterialTheme.typography.bodySmall)
                    }
                    IconButton(onClick = { deleting = m }) { Icon(Icons.Delete, stringResource(R.string.packs_delete)) }
                }
            }
        }
    }
    if (creating) NewPackDialog(vm, ui) { creating = false }
    deleting?.let { m ->
        AlertDialog(onDismissRequest = { deleting = null }, title = { Text(stringResource(R.string.packs_delete_title, m.name)) },
            confirmButton = { TextButton({ vm.delete(m.id); deleting = null }) { Text(stringResource(R.string.packs_delete)) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.packs_cancel)) } })
    }
}

@Composable
private fun NewPackDialog(vm: PackViewModel, ui: PackUi, onDone: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var version by remember { mutableStateOf<BaseVersion?>(null) }
    var icon by remember { mutableStateOf<ByteArray?>(null) }
    var picking by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.loadVersions() }
    LaunchedEffect(ui.versions) { if (version == null) version = ui.versions?.firstOrNull { it.format != null } }
    val pickIcon = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { icon = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readCapped(8 shl 20) } }.getOrNull() } }
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.packs_new)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it.take(48) }, label = { Text(stringResource(R.string.packs_name)) }, singleLine = true)
                OutlinedTextField(description, { description = it.take(200) }, label = { Text(stringResource(R.string.packs_description)) })
                Text(stringResource(R.string.packs_version), style = MaterialTheme.typography.labelLarge)
                when {
                    ui.versions == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    ui.versions.isEmpty() -> Text(stringResource(R.string.packs_no_versions), style = MaterialTheme.typography.bodySmall)
                    else -> Box {
                        OutlinedButton({ picking = true }) { Text(version?.id ?: "—") }
                        DropdownMenu(picking, { picking = false }) {
                            ui.versions.forEach { v -> DropdownMenuItem({ Text(v.id) }, { version = v; picking = false }, enabled = v.format != null) }
                        }
                    }
                }
                version?.let { v ->
                    Text(
                        v.format?.let { stringResource(R.string.packs_format_read, it.label) } ?: stringResource(R.string.packs_no_format, v.id),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedButton({ pickIcon.launch(arrayOf("image/*")) }) { Text(stringResource(if (icon == null) R.string.packs_pick_icon else R.string.packs_icon_chosen)) }
                }
            }
        },
        confirmButton = {
            TextButton({ version?.let { vm.create(name, description, it, icon) }; onDone() }, enabled = name.isNotBlank() && version?.format != null) { Text(stringResource(R.string.packs_create)) }
        },
        dismissButton = { TextButton(onDone) { Text(stringResource(R.string.packs_cancel)) } },
    )
}

// Project tabs -----------------------------------------------------------------------------------------

@Composable
private fun ProjectTabs(vm: PackViewModel, ui: PackUi, meta: PackProject.Meta, onPlay: (String) -> Unit) {
    var tab by rememberSaveable { mutableStateOf(0) }
    val titles = listOf(R.string.packs_tab_textures, R.string.packs_tab_sounds, R.string.packs_tab_languages, R.string.packs_tab_models, R.string.packs_tab_pack)
    PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
        titles.forEachIndexed { i, t -> Tab(tab == i, { tab = i }, text = { Text(stringResource(t)) }) }
    }
    if (ui.jarMissing) Text(stringResource(R.string.packs_jar_missing, meta.versionId), Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
    when (tab) {
        0 -> TexturesTab(vm, ui)
        1 -> SoundsTab(vm, ui)
        2 -> LanguagesTab(vm, ui)
        3 -> ModelsTab(vm, ui)
        else -> PackTab(vm, ui, meta, onPlay)
    }
}

@Composable
private fun TexturesTab(vm: PackViewModel, ui: PackUi) {
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var changedOnly by rememberSaveable { mutableStateOf(false) }
    val shown = remember(ui.textures, query, category, changedOnly, ui.changedTextures) {
        ui.textures.filter { p ->
            (category == null || p.startsWith("$category/")) && (!changedOnly || p in ui.changedTextures) && (query.isBlank() || p.contains(query.trim(), ignoreCase = true))
        }
    }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.packs_search_textures)) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(changedOnly, { changedOnly = !changedOnly }, label = { Text(stringResource(R.string.packs_changed, ui.changedTextures.size)) })
            FilterChip(category == null, { category = null }, label = { Text(stringResource(R.string.packs_all)) })
            ui.categories.forEach { c -> FilterChip(category == c, { category = if (category == c) null else c }, label = { Text(c) }) }
        }
        Text(stringResource(R.string.packs_textures_note), Modifier.padding(horizontal = 12.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall)
        LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(shown, key = { it }) { p ->
                Column(Modifier.clickable { vm.openTexture(p) }, horizontalAlignment = Alignment.CenterHorizontally) {
                    TextureThumb(vm, p, ui.changedTextures.contains(p), ui.revision, Modifier.fillMaxWidth().aspectRatio(1f))
                    Text(
                        (if (p in ui.changedTextures) "● " else "") + p.substringAfterLast('/').removeSuffix(".png"),
                        style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun TextureThumb(vm: PackViewModel, path: String, changed: Boolean, revision: Int, modifier: Modifier) {
    val bmp by produceState<ImageBitmap?>(null, path, changed, if (changed) revision else 0) {
        value = withContext(Dispatchers.IO) {
            vm.textureBytes(path)?.let { b ->
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(b, 0, b.size, opts)
                // Animated strips show their first frame; big GUI sheets are read at a smaller size.
                opts.inSampleSize = generateSequence(1) { it * 2 }.first { opts.outWidth / it <= 128 }
                opts.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(b, 0, b.size, opts)?.let { full ->
                    if (full.height > full.width && full.height % full.width == 0) android.graphics.Bitmap.createBitmap(full, 0, 0, full.width, full.width) else full
                }?.asImageBitmap()
            }
        }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        bmp?.let { Image(it, path, Modifier.fillMaxSize(), contentScale = ContentScale.Fit, filterQuality = FilterQuality.None) }
    }
}

@Composable
private fun TextureEditorPane(vm: PackViewModel, ui: PackUi) {
    val t = ui.texture ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readCapped(16 shl 20) } }.getOrNull() }
            if (bytes != null) vm.importTexture(bytes)
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(t.path, style = MaterialTheme.typography.bodySmall)
        Box(Modifier.fillMaxWidth().height(340.dp)) {
            PixelCanvas(
                vm.editor, ui.revision, Modifier.fillMaxSize(),
                onPaint = { x, y, start -> if (start) vm.editor.beginStroke(); vm.editor.apply(x, y); vm.changed() },
                onStrokeEnd = { vm.editor.endStroke(); vm.changed() },
                description = t.path,
            )
        }
        if (t.frames > 1) {
            Text(stringResource(R.string.packs_frames, t.frames), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                (0 until t.frames).forEach { i -> FilterChip(ui.frame == i, { vm.setFrame(i) }, label = { Text("${i + 1}") }) }
            }
        }
        EditorControls(vm.editor, ui.revision, vm::changed, showLayers = false)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(vm::saveTexture, enabled = !ui.busy) { Text(stringResource(R.string.packs_save)) }
            OutlinedButton({ import.launch(arrayOf("image/png")) }) { Text(stringResource(R.string.packs_import_png)) }
            if (t.changed) OutlinedButton({ vm.revertTexture(t.path) }) { Text(stringResource(R.string.packs_revert)) }
        }
    }
}

@Composable
private fun SoundsTab(vm: PackViewModel, ui: PackUi) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var query by rememberSaveable { mutableStateOf("") }
    var target by remember { mutableStateOf<String?>(null) }
    val player = remember { arrayOfNulls<MediaPlayer>(1) }
    DisposableEffect(Unit) { onDispose { player[0]?.release() } }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        val path = target ?: return@rememberLauncherForActivityResult
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readCapped(16 shl 20) } }.getOrNull() }
            if (bytes != null) vm.replaceSound(path, bytes)
        }
    }
    fun play(s: SoundAsset) {
        val f = vm.soundFile(s) ?: return
        player[0]?.release()
        player[0] = runCatching { MediaPlayer().apply { setDataSource(f.path); prepare(); start() } }.getOrNull()
    }
    val shown = remember(ui.sounds, query) { ui.sounds.filter { query.isBlank() || it.path.contains(query.trim(), ignoreCase = true) } }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.packs_search_sounds)) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
        Text(stringResource(R.string.packs_sounds_note), Modifier.padding(horizontal = 12.dp), style = MaterialTheme.typography.bodySmall)
        if (ui.sounds.isEmpty()) EmptyState(Icons.Info, stringResource(R.string.packs_no_sounds))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
            items(shown, key = { it.path }) { s ->
                val changed = s.path in ui.changedSounds
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { play(s) }) { Icon(Icons.Play, stringResource(R.string.packs_play)) }
                    Text((if (changed) "● " else "") + s.path.removeSuffix(".ogg"), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    TextButton({ target = s.path; pick.launch(arrayOf("audio/ogg", "application/ogg", "audio/*")) }) { Text(stringResource(R.string.packs_replace)) }
                    if (changed) TextButton({ vm.revertSound(s.path) }) { Text(stringResource(R.string.packs_revert)) }
                }
            }
        }
    }
}

@Composable
private fun LanguagesTab(vm: PackViewModel, ui: PackUi) {
    var query by rememberSaveable { mutableStateOf("") }
    var changedOnly by rememberSaveable { mutableStateOf(false) }
    var picking by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<String?>(null) }
    val keys = remember(ui.baseStrings, ui.packStrings, query, changedOnly) {
        (ui.baseStrings.keys + ui.packStrings.keys).distinct().filter { k ->
            (!changedOnly || k in ui.packStrings) &&
                (query.isBlank() || k.contains(query.trim(), true) || (ui.packStrings[k] ?: ui.baseStrings[k]).orEmpty().contains(query.trim(), true))
        }.sorted()
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.packs_language), Modifier.padding(end = 8.dp))
            Box {
                OutlinedButton({ picking = true }) { Text(ui.lang) }
                DropdownMenu(picking, { picking = false }) { ui.languages.forEach { c -> DropdownMenuItem({ Text(c) }, { vm.loadLang(c); picking = false }) } }
            }
            Spacer(Modifier.weight(1f))
            FilterChip(changedOnly, { changedOnly = !changedOnly }, label = { Text(stringResource(R.string.packs_changed, ui.packStrings.size)) })
        }
        OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.packs_search_strings)) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
            items(keys.take(500), key = { it }) { k ->
                Column(Modifier.fillMaxWidth().clickable { editing = k }.padding(vertical = 6.dp)) {
                    Text((if (k in ui.packStrings) "● " else "") + k, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(ui.packStrings[k] ?: ui.baseStrings[k].orEmpty(), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (keys.size > 500) item { Text(stringResource(R.string.packs_more_strings, keys.size - 500), style = MaterialTheme.typography.bodySmall) }
        }
    }
    editing?.let { k ->
        var text by remember(k) { mutableStateOf(ui.packStrings[k] ?: ui.baseStrings[k].orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(k, style = MaterialTheme.typography.titleSmall) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ui.baseStrings[k]?.let { Text(stringResource(R.string.packs_original, it), style = MaterialTheme.typography.bodySmall) }
                    OutlinedTextField(text, { text = it.take(2000) })
                }
            },
            confirmButton = { TextButton({ vm.setString(k, text); editing = null }) { Text(stringResource(R.string.packs_save)) } },
            dismissButton = { TextButton({ vm.setString(k, null); editing = null }) { Text(stringResource(R.string.packs_revert)) } },
        )
    }
}

@Composable
private fun ModelsTab(vm: PackViewModel, ui: PackUi) {
    if (!ui.canMakeModels) { Text(stringResource(R.string.packs_models_unsupported), Modifier.padding(12.dp)); return }
    var item by rememberSaveable { mutableStateOf("") }
    var texture by rememberSaveable { mutableStateOf("") }
    var handheld by rememberSaveable { mutableStateOf(false) }
    val items = remember(ui.current?.id) { vm.vanillaItems() }
    val itemHits = remember(item, items) { if (item.length < 2) emptyList() else items.filter { it.contains(item, true) && it != item }.take(6) }
    val texHits = remember(texture, ui.textures) { if (texture.length < 2) emptyList() else ui.textures.filter { it.contains(texture, true) && it.removeSuffix(".png") != texture }.take(6) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.packs_models_intro), style = MaterialTheme.typography.bodyMedium)
        OutlinedTextField(item, { item = it.take(64) }, label = { Text(stringResource(R.string.packs_model_item)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        itemHits.forEach { h -> Text(h, Modifier.fillMaxWidth().clickable { item = h }.padding(6.dp), style = MaterialTheme.typography.bodySmall) }
        OutlinedTextField(texture, { texture = it.take(96) }, label = { Text(stringResource(R.string.packs_model_texture)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        texHits.forEach { h -> Text(h, Modifier.fillMaxWidth().clickable { texture = h.removeSuffix(".png") }.padding(6.dp), style = MaterialTheme.typography.bodySmall) }
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(!handheld, { handheld = false }, SegmentedButtonDefaults.itemShape(0, 2)) { Text(stringResource(R.string.packs_model_flat)) }
            SegmentedButton(handheld, { handheld = true }, SegmentedButtonDefaults.itemShape(1, 2)) { Text(stringResource(R.string.packs_model_tool)) }
        }
        Button({ vm.saveItemModel(item, handheld, texture) }, enabled = item.isNotBlank() && texture.isNotBlank() && !ui.busy) { Text(stringResource(R.string.packs_model_save)) }
        if (ui.itemModels.isNotEmpty()) Text(stringResource(R.string.packs_models_made), style = MaterialTheme.typography.titleSmall)
        ui.itemModels.forEach { m ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(m, Modifier.weight(1f))
                IconButton(onClick = { vm.deleteItemModel(m) }) { Icon(Icons.Delete, stringResource(R.string.packs_delete)) }
            }
        }
        Text(stringResource(R.string.packs_fonts_note), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PackTab(vm: PackViewModel, ui: PackUi, meta: PackProject.Meta, onPlay: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val instances by vm.instanceList.collectAsStateWithLifecycle()
    var name by remember(meta.id) { mutableStateOf(meta.name) }
    var description by remember(meta.id) { mutableStateOf(meta.description) }
    var installing by remember { mutableStateOf(false) }
    val pickIcon = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val b = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)?.use { it.readCapped(8 shl 20) } }.getOrNull() }
            if (b != null) vm.setIcon(b)
        }
    }
    val saveZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val zip = vm.exportZip() ?: return@launch
            withContext(Dispatchers.IO) { runCatching { context.contentResolver.openOutputStream(uri)?.use { out -> zip.inputStream().use { it.copyTo(out) } } } }
        }
    }
    val shareSubject = stringResource(R.string.packs_share_subject, meta.name)
    val nothing = stringResource(R.string.packs_error_export)
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            PngFile(vm.icon(meta), meta.updatedAt, Modifier.size(64.dp))
            Column(Modifier.padding(start = 12.dp)) {
                Text(stringResource(R.string.packs_for_version, meta.versionId), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.packs_format_line, if (meta.formatMajor >= dev.verdant.core.packs.PackFormat.RANGE_FROM) "${meta.formatMajor}.${meta.formatMinor}" else "${meta.formatMajor}"), style = MaterialTheme.typography.bodySmall)
                TextButton({ pickIcon.launch(arrayOf("image/*")) }) { Text(stringResource(R.string.packs_change_icon)) }
            }
        }
        OutlinedTextField(name, { name = it.take(48) }, label = { Text(stringResource(R.string.packs_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(description, { description = it.take(200) }, label = { Text(stringResource(R.string.packs_description)) }, modifier = Modifier.fillMaxWidth())
        OutlinedButton({ vm.updateDetails(name, description) }, enabled = name != meta.name || description != meta.description) { Text(stringResource(R.string.packs_save_details)) }
        Button({ vm.prepareTest(onPlay) }, Modifier.fillMaxWidth(), enabled = !ui.busy && !ui.jarMissing) { Text(stringResource(R.string.packs_test)) }
        Text(stringResource(R.string.packs_test_note, meta.versionId), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ saveZip.launch(meta.name.replace(Regex("[^A-Za-z0-9 _.()-]"), "_") + ".zip") }) { Text(stringResource(R.string.packs_export)) }
            OutlinedButton({ scope.launch { vm.exportZip()?.let { Share.files(context, listOf(it), shareSubject, nothing, "application/zip") } } }) { Text(stringResource(R.string.packs_share)) }
            OutlinedButton({ installing = true }) { Text(stringResource(R.string.packs_install)) }
        }
    }
    if (installing) InstallDialog(instances, onDismiss = { installing = false }) { inst, enable -> vm.installTo(inst, enable); installing = false }
}

@Composable
private fun InstallDialog(instances: List<Instance>, onDismiss: () -> Unit, onPick: (Instance, Boolean) -> Unit) {
    var enable by remember { mutableStateOf(true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.packs_install)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(verticalAlignment = Alignment.CenterVertically) { Checkbox(enable, { enable = it }); Text(stringResource(R.string.packs_install_enable)) }
                if (instances.isEmpty()) Text(stringResource(R.string.packs_no_instances))
                instances.forEach { i -> Text("${i.name} (${i.mcVersion})", Modifier.fillMaxWidth().clickable { onPick(i, enable) }.padding(vertical = 10.dp)) }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.packs_cancel)) } },
    )
}

/** A PNG file (pack icon), reloaded when [stamp] changes. */
@Composable
private fun PngFile(file: File, stamp: Long, modifier: Modifier) {
    val bmp by produceState<ImageBitmap?>(null, file.path, stamp) {
        value = withContext(Dispatchers.IO) { if (file.isFile) BitmapFactory.decodeFile(file.path)?.asImageBitmap() else null }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        bmp?.let { Image(it, null, Modifier.fillMaxSize(), filterQuality = FilterQuality.None) } ?: Icon(Icons.ResourcePacks, null, Modifier.fillMaxSize())
    }
}

/** Reads at most [limit] bytes (a picked file could be anything). */
internal fun java.io.InputStream.readCapped(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(16 * 1024)
    while (out.size() < limit) { val n = read(buf, 0, minOf(buf.size, limit - out.size())); if (n < 0) break; out.write(buf, 0, n) }
    return out.toByteArray()
}
