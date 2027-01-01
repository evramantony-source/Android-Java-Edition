package dev.verdant.feature.instances

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.ContentFile
import dev.verdant.core.repo.ContentKind
import dev.verdant.core.repo.LogFile
import dev.verdant.core.repo.WorldInfo
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.util.Folders
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.LoaderBadge
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.PlayButton
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.components.fileSize
import dev.verdant.ui.components.playTime
import dev.verdant.ui.components.relativeTime
import dev.verdant.ui.util.Share

@Composable
fun InstanceScreen(
    onBack: () -> Unit, onOpen: (String) -> Unit, onBrowse: (instanceId: String, type: String) -> Unit = { _, _ -> },
    onFindMod: (instanceId: String, query: String) -> Unit = { id, _ -> onBrowse(id, "MOD") },
    onHostServer: ((instanceId: String) -> Unit)? = null, vm: InstanceViewModel = hiltViewModel(),
) {
    val serverOn by vm.serverOn.collectAsStateWithLifecycle()
    val hostServer = onHostServer?.takeIf { serverOn }
    val inst by vm.instance.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val launch by vm.launcher.state.collectAsStateWithLifecycle()
    val running by vm.launcher.running.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refreshAll(); vm.launcher.refreshRunning() }
    LaunchedEffect(ui.deleted) { if (ui.deleted) onBack() }
    val i = inst ?: run { EmptyState(Icons.Warning, stringResource(R.string.instance_missing)); return }
    val play = playStateOf(i.id, launch, running)
    val profilesOn by vm.modProfilesOn.collectAsStateWithLifecycle()
    val profiles = if (profilesOn) dev.verdant.feature.modprofiles.rememberModProfiles(vm.gameFolder()) else null

    Column(Modifier.fillMaxSize()) {
        Header(i, play, onBack, vm, profiles, hostServer)
        ui.message?.let { Box(Modifier.padding(horizontal = 16.dp)) { ErrorCard(it, null, onDismiss = vm::clearMessage) } }
        // A loader build known not to work here, or picked by mistake by an earlier version of the app.
        ui.loaderOffer?.let { o ->
            val p = o.problem ?: return@let
            Box(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                ErrorCard(
                    if (p.blocks) stringResource(R.string.loader_wont_work, "${i.loader.display} ${i.loaderVersion.orEmpty()}", i.mcVersion)
                    else stringResource(R.string.loader_update_offer, i.loader.display, o.display),
                    p.reason.ifBlank { null },
                ) { TextButton(onClick = { vm.changeLoaderVersion(o.version) }, enabled = !play.running && !play.preparing) { Text(stringResource(R.string.update_loader)) } }
            }
        }
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 16.dp) {
            listOf(R.string.tab_content, R.string.tab_worlds, R.string.tab_screenshots, R.string.tab_logs, R.string.tab_settings).forEachIndexed { idx, r ->
                Tab(selected = tab == idx, onClick = { tab = idx; if (idx == 2) vm.refreshScreenshots(); if (idx == 3) vm.refreshLogs() }, text = { Text(stringResource(r)) })
            }
        }
        when (tab) {
            0 -> ContentTab(i, ui, vm, onBrowse, profiles, play.running || play.preparing, onFindMod)
            1 -> WorldsTab(ui, vm)
            2 -> ScreenshotsTab(ui, vm)
            3 -> LogsTab(ui, vm, running == i.id)
            else -> InstanceSettingsTab(i, vm)
        }
    }
}

@Composable
private fun Header(i: Instance, play: PlayState, onBack: () -> Unit, vm: InstanceViewModel, profiles: dev.verdant.feature.modprofiles.ModProfilesState?, hostServer: ((String) -> Unit)?) {
    var profileMenu by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val copied = stringResource(R.string.path_copied)
    var menu by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var dup by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    var files by remember { mutableStateOf(false) }
    var backups by remember { mutableStateOf(false) }
    val noPin = stringResource(R.string.add_to_home_failed)
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.back)) }
        InstanceIcon(i.name, i.iconPath, i.loader, 56.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(i.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(i.mcVersion, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LoaderBadge(i.loader, i.loaderVersion)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Time, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.width(4.dp))
                Text(listOf(playTime(i.playTimeMs), relativeTime(i.lastPlayed)).filter { it.isNotBlank() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Box {
            PlayButton({ vm.launcher.launch(i.id) }, preparing = play.preparing, progress = play.progress, running = play.running, onStop = vm.launcher::stopGame,
                label = stringResource(dev.verdant.ui.R.string.play), stopLabel = stringResource(dev.verdant.ui.R.string.stop),
                onLongClick = profiles?.let { { profileMenu = true } })
            profiles?.let { dev.verdant.feature.modprofiles.ModProfileMenu(it, profileMenu, play.running || play.preparing, { profileMenu = false }, vm::refreshAll) }
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.More, stringResource(R.string.more)) }
            DropdownMenu(menu, { menu = false }) {
                if (play.preparing) DropdownMenuItem({ Text(stringResource(R.string.cancel_launch)) }, { menu = false; vm.launcher.cancel() }, leadingIcon = { Icon(Icons.Close, null) })
                DropdownMenuItem({ Text(stringResource(R.string.fm_files)) }, { menu = false; files = true }, leadingIcon = { Icon(Icons.Storage, null) })
                DropdownMenuItem({ Text(stringResource(R.string.open_folder)) }, { menu = false; Folders.open(context, vm.gameFolder(), copied) }, leadingIcon = { Icon(Icons.Folder, null) })
                DropdownMenuItem({ Text(stringResource(R.string.duplicate)) }, { menu = false; dup = true }, leadingIcon = { Icon(Icons.Copy, null) })
                DropdownMenuItem({ Text(stringResource(R.string.export)) }, { menu = false; export = true }, leadingIcon = { Icon(Icons.Share, null) })
                DropdownMenuItem({ Text(stringResource(R.string.backups)) }, { menu = false; backups = true }, leadingIcon = { Icon(Icons.Backup, null) })
                if (hostServer != null) DropdownMenuItem({ Text(stringResource(R.string.host_server)) }, { menu = false; hostServer(i.id) }, leadingIcon = { Icon(Icons.Servers, null) })
                if (dev.verdant.ui.util.InstanceShortcuts.pinSupported(context)) DropdownMenuItem(
                    { Text(stringResource(R.string.add_to_home)) },
                    { menu = false; if (!dev.verdant.ui.util.InstanceShortcuts.pin(context, i)) android.widget.Toast.makeText(context, noPin, android.widget.Toast.LENGTH_LONG).show() },
                    leadingIcon = { Icon(Icons.AddHome, null) },
                )
                DropdownMenuItem({ Text(stringResource(R.string.delete)) }, { menu = false; delete = true }, leadingIcon = { Icon(Icons.Delete, null) })
            }
        }
    }
    if (export) ExportDialog(i.name, vm) { export = false }
    if (backups) BackupsDialog(i.name, vm) { backups = false }
    if (files) FileManagerDialog(vm.gameFolder()) { files = false }
    if (delete) DeleteInstanceDialog(i.name, onConfirm = { delete = false; vm.delete() }, onDismiss = { delete = false })
    if (dup) {
        val copyName = stringResource(R.string.copy_of, i.name)
        var name by remember { mutableStateOf(copyName) }
        AlertDialog(
            onDismissRequest = { dup = false },
            title = { Text(stringResource(R.string.duplicate)) },
            text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.duplicate(name); dup = false }, enabled = name.isNotBlank()) { Text(stringResource(R.string.duplicate)) } },
            dismissButton = { TextButton(onClick = { dup = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ContentTab(i: Instance, ui: InstanceUi, vm: InstanceViewModel, onBrowse: (String, String) -> Unit,
                       profiles: dev.verdant.feature.modprofiles.ModProfilesState?, running: Boolean, onFindMod: (String, String) -> Unit) {
    val adviceOn by vm.modAdviceOn.collectAsStateWithLifecycle()
    val modCheck = if (adviceOn) dev.verdant.feature.modadvice.rememberModCheck(vm.gameFolder(), i.mcVersion, i.loader, vm::androidMods, vm.modFixer) else null
    // The list changes when mods are added, removed or switched: check again.
    LaunchedEffect(modCheck, ui.content) { modCheck?.refresh() }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.importContent(it) }
    var deleting by remember { mutableStateOf<ContentFile?>(null) }
    val updatable by vm.updatable.collectAsStateWithLifecycle()
    val updates by vm.updates.collectAsStateWithLifecycle()
    LaunchedEffect(i.id) { vm.checkUpdates(open = false) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (profiles != null) item { dev.verdant.feature.modprofiles.ModProfilesBar(profiles, running) { vm.refreshAll() } }
        if (modCheck != null) item {
            dev.verdant.feature.modadvice.ModCheckCard(
                modCheck, running,
                onFix = { fix -> if (fix is dev.verdant.core.launch.LaunchFix.UseRenderer) { vm.useRenderer(fix.id); modCheck.message = fix.name } },
                onFindMod = { q -> onFindMod(i.id, q) },
                onChanged = { vm.refreshAll() },
            )
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                ContentKind.gameFolder.forEach { k -> Pill(stringResource(k.label()), ui.kind == k, onClick = { vm.setKind(k) }) }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.items_count, ui.content.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) {
                    Icon(Icons.Upload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.add_from_file))
                }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { onBrowse(i.id, ui.kind.projectType) }) {
                    Icon(Icons.Browse, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.browse_content))
                }
            }
        }
        if (ui.kind != ContentKind.DATAPACKS && !(ui.kind == ContentKind.MODS && i.loader == LoaderType.VANILLA)) item {
            TextButton(onClick = { vm.checkUpdates() }) {
                Icon(Icons.Update, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(if (updatable.isEmpty()) stringResource(R.string.updates_check) else stringResource(R.string.updates_available, updatable.size))
            }
        }
        if (ui.manual.isNotEmpty()) item { ManualDownloadsCard(ui.manual, { u -> vm.importManual(u) }, { vm.dismissManual() }, if (ui.canFetchPackFiles) ({ vm.fetchPackFiles() }) else null) }
        if (ui.kind == ContentKind.MODS && i.loader == LoaderType.FORGE) item {
            TextButton(onClick = vm::openOptiFine) { Icon(Icons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.add_optifine)) }
        }
        if (ui.kind == ContentKind.MODS && i.loader == LoaderType.VANILLA) item {
            VerdantCard(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.vanilla_no_mods), Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (ui.content.isEmpty()) item { EmptyState(ui.kind.icon(), stringResource(R.string.no_content)) }
        items(ui.content, key = { it.file.path }) { c ->
            VerdantCard(Modifier.fillMaxWidth()) {
                val meta = ui.meta[c.file.path]
                Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    ContentIcon(meta, c.kind.icon(), c.enabled)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(meta?.title ?: c.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            color = if (c.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(
                            listOfNotNull(meta?.version, c.displayName.takeIf { meta != null && it != meta.title }, if (c.size > 0) fileSize(c.size) else null).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    updatable[c.file.path]?.let { u ->
                        IconButton(onClick = { vm.applyUpdates(listOf(u), backupFirst = false) }) {
                            Icon(Icons.Update, stringResource(R.string.updates_one, u.version.versionNumber), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                    Switch(c.enabled, { vm.toggle(c) })
                    IconButton(onClick = { deleting = c }) { Icon(Icons.Delete, stringResource(R.string.delete)) }
                }
            }
        }
    }
    updates?.let { UpdatesDialog(it, vm) }
    ui.optiFineBuilds?.let { builds -> OptiFinePicker(builds, ui.optiFineLoading, vm::addOptiFineMod, vm::closeOptiFine) }
    deleting?.let { c ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_file_title, c.displayName)) },
            confirmButton = { TextButton(onClick = { vm.deleteContent(c); deleting = null }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

/** Browse page type for each content folder (ProjectType names). */
private val ContentKind.projectType get() = when (this) {
    ContentKind.MODS -> "MOD"
    ContentKind.RESOURCE_PACKS -> "RESOURCE_PACK"
    ContentKind.SHADER_PACKS -> "SHADER"
    ContentKind.DATAPACKS -> "DATAPACK"
}

private fun ContentKind.label() = when (this) {
    ContentKind.MODS -> R.string.kind_mods
    ContentKind.RESOURCE_PACKS -> R.string.kind_resource_packs
    ContentKind.SHADER_PACKS -> R.string.kind_shaders
    ContentKind.DATAPACKS -> R.string.kind_datapacks
}

private fun ContentKind.icon() = when (this) {
    ContentKind.MODS -> Icons.Mods
    ContentKind.RESOURCE_PACKS -> Icons.ResourcePacks
    ContentKind.SHADER_PACKS -> Icons.Shaders
    ContentKind.DATAPACKS -> Icons.DataPacks
}

@Composable
private fun WorldsTab(ui: InstanceUi, vm: InstanceViewModel) {
    var deleting by remember { mutableStateOf<WorldInfo?>(null) }
    val pickWorld = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(vm::importWorld) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionTitle(stringResource(R.string.worlds_count, ui.worlds.size)) {
                TextButton(onClick = { pickWorld.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) }) {
                    Icon(Icons.Upload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.import_world))
                }
            }
        }
        if (ui.worlds.isEmpty()) item { EmptyState(Icons.Worlds, stringResource(R.string.no_worlds), stringResource(R.string.no_worlds_body)) }
        items(ui.worlds, key = { it.folder.path }) { w ->
            VerdantCard(Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    val icon = remember(w.iconFile) { w.iconFile?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path) }.getOrNull() } }
                    if (icon != null) Image(BitmapPainter(icon.asImageBitmap(), filterQuality = FilterQuality.None), null, Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)))
                    else Icon(Icons.Worlds, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(w.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(
                            listOfNotNull(gameModeText(w), w.version, relativeTime(w.lastPlayed)).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    IconButton(onClick = { vm.openDatapacks(w) }) { Icon(Icons.DataPacks, stringResource(R.string.kind_datapacks)) }
                    IconButton(onClick = { deleting = w }) { Icon(Icons.Delete, stringResource(R.string.delete)) }
                }
            }
        }
        if (ui.servers.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.servers)) }
            items(ui.servers, key = { "srv:" + it.ip + it.name }) { s ->
                VerdantCard(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Servers, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.titleSmall)
                            Text(s.ip, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { vm.update { it.copy(serverIp = s.ip) } }) { Text(stringResource(R.string.join_on_launch)) }
                    }
                }
            }
        }
    }
    ui.datapackWorld?.let { w -> DatapacksSheet(w, ui.datapacks, vm) }
    deleting?.let { w ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            icon = { Icon(Icons.Warning, null, tint = MaterialTheme.colorScheme.error) },
            title = { Text(stringResource(R.string.delete_world_title, w.name)) },
            text = { Text(stringResource(R.string.delete_world_body)) },
            confirmButton = { TextButton(onClick = { vm.deleteWorld(w); deleting = null }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun gameModeText(w: WorldInfo): String? = when {
    w.hardcore -> stringResource(R.string.mode_hardcore)
    w.gameMode == 0 -> stringResource(R.string.mode_survival)
    w.gameMode == 1 -> stringResource(R.string.mode_creative)
    w.gameMode == 2 -> stringResource(R.string.mode_adventure)
    w.gameMode == 3 -> stringResource(R.string.mode_spectator)
    else -> null
}

@Composable
private fun LogsTab(ui: InstanceUi, vm: InstanceViewModel, running: Boolean) {
    val context = LocalContext.current
    val open = ui.openLog
    if (open == null) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (ui.logs.isEmpty()) item { EmptyState(Icons.Logs, stringResource(R.string.no_logs), stringResource(R.string.no_logs_body)) }
            items(ui.logs, key = { it.file.path }) { l -> LogRow(l) { vm.openLog(l) } }
        }
        return
    }
    var query by rememberSaveable { mutableStateOf("") }
    val lines = remember(ui.logText, query) {
        val all = ui.logText.lines()
        if (query.isBlank()) all.takeLast(4000) else all.filter { it.contains(query, ignoreCase = true) }.takeLast(4000)
    }
    val listState = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty() && query.isBlank()) listState.scrollToItem(lines.lastIndex) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { vm.openLog(null) }) { Icon(Icons.Back, stringResource(R.string.back)) }
            Column(Modifier.weight(1f)) {
                Text(open.file.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (running && open.file.name.endsWith("latest.log")) Text(stringResource(R.string.live), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            }
            IconButton(onClick = { Share.files(context, listOf(open.file), open.file.name, open.file.name) }) { Icon(Icons.Share, stringResource(R.string.share)) }
        }
        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), singleLine = true,
            placeholder = { Text(stringResource(R.string.search_log)) }, leadingIcon = { Icon(Icons.Search, null) }, shape = MaterialTheme.shapes.small)
        SelectionContainer(Modifier.weight(1f)) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp), state = listState, contentPadding = PaddingValues(vertical = 8.dp)) {
                items(lines.size) { idx ->
                    val line = lines[idx]
                    Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp, color = logColor(line))
                }
            }
        }
    }
}

@Composable
private fun LogRow(l: LogFile, onClick: () -> Unit) = VerdantCard(Modifier.fillMaxWidth(), onClick = onClick) {
    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (l.crash) Icons.Bug else Icons.Logs, null, tint = if (l.crash) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(l.file.name, style = MaterialTheme.typography.bodyMedium)
            Text("${relativeTime(l.file.lastModified())} · ${fileSize(l.file.length())}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun logColor(line: String) = when {
    line.contains("/ERROR]") || line.contains("FATAL") || line.contains("Exception") || line.startsWith("\tat ") -> MaterialTheme.colorScheme.error
    line.contains("/WARN]") -> dev.verdant.ui.theme.VerdantColors.Warning
    else -> MaterialTheme.colorScheme.onSurface
}
