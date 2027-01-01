package dev.verdant.feature.browse

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.content.ProjectType
import dev.verdant.core.content.SortOrder
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.LoaderBadge
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.VerdantCard

/** Tab order follows Modrinth: modpacks first, then mods and packs. */
private val TYPES = listOf(ProjectType.MODPACK, ProjectType.MOD, ProjectType.RESOURCE_PACK, ProjectType.DATAPACK, ProjectType.SHADER, ProjectType.WORLD)

/**
 * Browse Modrinth or CurseForge (which needs the player's own key). With an instance ([onBack] set,
 * opened from its Content tab) results follow that instance's game version and loader.
 */
@Composable
fun BrowseScreen(
    onOpenProject: (platform: String, id: String, instanceId: String?) -> Unit,
    onBack: (() -> Unit)? = null,
    onCurseForgeKey: () -> Unit = {},
    vm: BrowseViewModel = hiltViewModel(),
) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val instances by vm.instances.collectAsStateWithLifecycle()
    val blocked by vm.blocked.collectAsStateWithLifecycle()
    var filters by rememberSaveable { mutableStateOf(false) }
    val list = rememberLazyListState()
    val nearEnd by remember { derivedStateOf { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index?.let { it >= list.layoutInfo.totalItemsCount - 4 } == true } }
    LaunchedEffect(nearEnd, ui.hits.size) { if (nearEnd) vm.loadMore() }
    LaunchedEffect(ui.openProject) { ui.openProject?.let { p -> vm.projectOpened(); onOpenProject(p.platform.name, p.id, ui.target?.id) } }

    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (onBack != null) item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.back)) }
                Text(stringResource(R.string.add_content_to, ui.target?.name.orEmpty()), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        item {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                ui.platforms.forEachIndexed { i, p ->
                    SegmentedButton(selected = ui.platform == p, onClick = { vm.setFavoritesOnly(false); vm.setPlatform(p) }, shape = SegmentedButtonDefaults.itemShape(i, ui.platforms.size)) { Text(p.display) }
                }
            }
        }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TYPES.filter { it in ui.types }.forEach { t -> Pill(stringResource(t.label()), ui.type == t, onClick = { vm.setType(t) }) }
            }
        }
        item {
            OutlinedTextField(
                value = ui.query, onValueChange = vm::setQuery, modifier = Modifier.fillMaxWidth(), singleLine = true,
                placeholder = { Text(stringResource(R.string.search_hint, stringResource(ui.type.label()).lowercase())) },
                leadingIcon = { Icon(Icons.Search, null) },
                trailingIcon = { if (ui.query.isNotEmpty()) IconButton(onClick = { vm.setQuery("") }) { Icon(Icons.Close, stringResource(R.string.clear)) } },
            )
        }
        item { Toolbar(ui, vm, onFilters = { filters = true }) }
        if (ui.type != ProjectType.MODPACK) item { TargetBar(ui, vm, instances.map { it.id to it.name }) }
        ui.error?.let { e -> item { ErrorCard(e, ui.fix, action = {
            Row {
                if (ui.keyProblem) TextButton(onClick = onCurseForgeKey) { Text(stringResource(R.string.cf_enter_key)) }
                TextButton(onClick = { vm.search() }) { Text(stringResource(R.string.retry)) }
            }
        }) } }
        if (ui.needsKey) item { CurseForgeGuide(onCurseForgeKey) }
        else if (ui.loading) item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        else if (ui.hits.isEmpty() && ui.error == null) item {
            if (ui.favoritesOnly) EmptyState(Icons.HeartOutline, stringResource(R.string.no_favorites), stringResource(R.string.no_favorites_body))
            else EmptyState(Icons.Search, stringResource(R.string.no_results), stringResource(R.string.no_results_body))
        }
        items(ui.hits, key = { it.platform.name + it.id }) { p ->
            ProjectCard(
                p, installed = p.id in ui.installed, busy = p.id in ui.busy,
                onClick = { onOpenProject(p.platform.name, p.id, ui.target?.id) },
                onInstall = { vm.install(p) },
            )
        }
        if (ui.loadingMore) item { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(28.dp)) } }
    }

    if (filters) FilterSheet(ui, vm) { filters = false }
    ui.pickTargetFor?.let { p -> TargetPicker(p, instances, vm::pickTarget, vm::dismissDialogs) }
    ui.pickWorldFor?.let { (_, worlds) -> WorldPicker(worlds, vm::pickWorld, vm::dismissDialogs) }
    ui.confirm?.let { plan -> PlanDialog(ui.confirmTitle, plan, vm::confirmInstall, vm::dismissDialogs, vm::installAlternative) }
    blocked?.let { BlockedDialog(it, { u -> vm.importBlocked(u) }, vm::dismissBlocked) }
    if (ui.idOpen) OpenByIdDialog(ui, vm)
    ui.message?.let { m ->
        AlertDialog(onDismissRequest = vm::clearMessage, text = { Text(m) }, confirmButton = { TextButton(onClick = vm::clearMessage) { Text(stringResource(R.string.ok)) } })
    }
}

@Composable
private fun Toolbar(ui: BrowseUi, vm: BrowseViewModel, onFilters: () -> Unit) {
    var sortOpen by remember { mutableStateOf(false) }
    var moreOpen by remember { mutableStateOf(false) }
    val active = listOfNotNull(ui.gameVersion.takeIf { ui.lockedTarget == null }, ui.loader).size + ui.categories.size
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(stringResource(R.string.favorites), ui.favoritesOnly, onClick = { vm.setFavoritesOnly(!ui.favoritesOnly) })
        }
        if (!ui.favoritesOnly) {
            Box {
                TextButton(onClick = { sortOpen = true }) {
                    Icon(Icons.Sort, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(ui.sort.label()))
                }
                DropdownMenu(sortOpen, { sortOpen = false }) {
                    SortOrder.entries.forEach { s -> DropdownMenuItem(text = { Text(stringResource(s.label())) }, onClick = { vm.setSort(s); sortOpen = false }) }
                }
            }
            BadgedBox(badge = { if (active > 0) androidx.compose.material3.Badge { Text("$active") } }) {
                IconButton(onClick = onFilters) { Icon(Icons.Filter, stringResource(R.string.filters)) }
            }
        }
        Box {
            IconButton(onClick = { moreOpen = true }) { Icon(Icons.More, stringResource(R.string.more)) }
            DropdownMenu(moreOpen, { moreOpen = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.open_by_id)) }, leadingIcon = { Icon(Icons.Link, null) }, onClick = { moreOpen = false; vm.openIdDialog(true) })
            }
        }
    }
    if (ui.total > 0 && !ui.favoritesOnly) Text(
        pluralStringResource(R.plurals.results, ui.total, ui.total),
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** "Installing to …" with a switch to stop matching the instance's version and loader. */
@Composable
private fun TargetBar(ui: BrowseUi, vm: BrowseViewModel, instances: List<Pair<String, String>>) {
    var open by remember { mutableStateOf(false) }
    VerdantCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val t = ui.target
                if (t != null) {
                    InstanceIcon(t.name, t.iconPath, t.loader, 36.dp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.installing_to, t.name), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Row(verticalAlignment = Alignment.CenterVertically) { Text(t.mcVersion, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.width(6.dp)); LoaderBadge(t.loader) }
                    }
                } else {
                    Text(stringResource(R.string.no_target), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Box {
                    TextButton(onClick = { open = true }) { Text(stringResource(if (ui.target == null) R.string.choose else R.string.change)) }
                    DropdownMenu(open, { open = false }) {
                        if (ui.target != null) DropdownMenuItem(text = { Text(stringResource(R.string.no_instance)) }, onClick = { vm.setTarget(null); open = false })
                        instances.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { vm.setTarget(id); open = false }) }
                    }
                }
            }
            if (ui.target != null) Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.match_instance), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                Switch(ui.lockToTarget, vm::setLock)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(ui: BrowseUi, vm: BrowseViewModel, onDismiss: () -> Unit) = ModalBottomSheet(onDismissRequest = onDismiss) {
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.filters), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = vm::clearFilters) { Text(stringResource(R.string.clear_filters)) }
        }
        if (ui.lockedTarget != null) {
            Text(stringResource(R.string.filters_locked, ui.lockedTarget!!.name), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            ChoiceRow(
                stringResource(R.string.game_version), ui.gameVersion,
                listOf<Pair<String?, String>>(null to stringResource(R.string.any)) + ui.versionOptions.map { it to it }, vm::setGameVersion,
            )
        }
        val loaders = loaderOptions(ui.type, ui.platform)
        if (loaders.isNotEmpty() && !(ui.type == ProjectType.MOD && ui.lockedTarget != null)) {
            Text(stringResource(R.string.loader), style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                loaders.forEach { (key, name) -> FilterChip(ui.loader == key, { vm.setLoader(if (ui.loader == key) null else key) }, label = { Text(name) }) }
            }
        }
        if (ui.categoryOptions.isNotEmpty()) {
            ui.categoryOptions.groupBy { it.header }.forEach { (header, cats) ->
                Text(header?.replaceFirstChar(Char::titlecase) ?: stringResource(R.string.categories), style = MaterialTheme.typography.titleSmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    cats.forEach { c -> FilterChip(c.id in ui.categories, { vm.toggleCategory(c.id) }, label = { Text(c.name) }) }
                }
            }
        }
        OutlinedButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp)) { Text(stringResource(R.string.done)) }
    }
}

private fun SortOrder.label() = when (this) {
    SortOrder.RELEVANCE -> R.string.sort_relevance
    SortOrder.DOWNLOADS -> R.string.sort_downloads
    SortOrder.FOLLOWS -> R.string.sort_follows
    SortOrder.NEWEST -> R.string.sort_newest
    SortOrder.UPDATED -> R.string.sort_updated
}

/** Opens a project from its ID, slug or page link (Zalith's search by ID). */
@Composable
private fun OpenByIdDialog(ui: BrowseUi, vm: BrowseViewModel) {
    var text by rememberSaveable { mutableStateOf("") }
    var platform by rememberSaveable { mutableStateOf(ui.platform) }
    AlertDialog(
        onDismissRequest = { vm.openIdDialog(false) },
        title = { Text(stringResource(R.string.open_by_id)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.open_by_id_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.id_or_link)) },
                    isError = ui.idNotFound || ui.idError != null,
                    supportingText = {
                        when {
                            ui.idNotFound -> Text(stringResource(R.string.id_not_found))
                            ui.idError != null -> Text(ui.idError)
                        }
                    },
                )
                if (ui.platforms.size > 1) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ui.platforms.forEach { p -> Pill(p.display, platform == p, onClick = { platform = p }) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { vm.lookup(text, platform) }, enabled = text.isNotBlank() && !ui.idBusy) {
                if (ui.idBusy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.open))
            }
        },
        dismissButton = { TextButton(onClick = { vm.openIdDialog(false) }) { Text(stringResource(R.string.cancel)) } },
    )
}
