package dev.verdant.feature.instances

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.ui.components.ChoiceRowCompact
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons

@Composable
fun LibraryScreen(onOpen: (String) -> Unit, onCreate: () -> Unit, vm: InstancesViewModel = hiltViewModel()) {
    val instances by vm.instances.collectAsStateWithLifecycle()
    val ui by vm.library.collectAsStateWithLifecycle()
    val launch by vm.launcher.state.collectAsStateWithLifecycle()
    val running by vm.launcher.running.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    val other = stringResource(R.string.ungrouped)
    val groups = remember(instances, ui, other) { InstancesViewModel.filterSortGroup(instances, ui, other) }
    val actions = remember(vm) { InstanceActions({ onOpen(it.id) }, { vm.play(it.id) }, vm::stop, vm::pin, vm::duplicate, vm::delete, vm::profilesDir) }
    val importPick = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { it?.let(vm::importPack) }

    LazyVerticalGrid(
        columns = if (ui.grid) GridCells.Adaptive(220.dp) else GridCells.Fixed(1),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    ui.query, vm::setQuery, Modifier.weight(1f), singleLine = true, shape = MaterialTheme.shapes.small,
                    placeholder = { Text(stringResource(R.string.search_instances)) }, leadingIcon = { Icon(Icons.Search, null) },
                )
                IconButton(onClick = { importPick.launch(arrayOf("application/zip", "application/x-modrinth-modpack+zip", "application/octet-stream", "*/*")) }) {
                    Icon(Icons.Upload, stringResource(R.string.import_pack))
                }
                Button(onClick = onCreate) { Icon(Icons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(4.dp)); Text(stringResource(R.string.new_instance)) }
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ChoiceRowCompact(Icons.Sort, stringResource(R.string.sort), ui.sort, listOf(
                    SortBy.LAST_PLAYED to stringResource(R.string.sort_last_played), SortBy.NAME to stringResource(R.string.sort_name),
                    SortBy.CREATED to stringResource(R.string.sort_created), SortBy.PLAY_TIME to stringResource(R.string.sort_play_time),
                    SortBy.GAME_VERSION to stringResource(R.string.sort_game_version),
                ), vm::setSort)
                ChoiceRowCompact(Icons.Library, stringResource(R.string.group), ui.group, listOf(
                    GroupBy.NONE to stringResource(R.string.group_none), GroupBy.LOADER to stringResource(R.string.group_loader),
                    GroupBy.GAME_VERSION to stringResource(R.string.sort_game_version), GroupBy.GROUP to stringResource(R.string.group_group),
                ), vm::setGroup)
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { vm.setGrid(!ui.grid) }) { Icon(if (ui.grid) Icons.List else Icons.Grid, stringResource(R.string.toggle_view)) }
            }
        }
        if (instances.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyState(Icons.Library, stringResource(R.string.no_instances), stringResource(R.string.welcome_body)) {
                Button(onClick = onCreate) { Text(stringResource(R.string.create_first)) }
            }
        } else if (groups.all { it.second.isEmpty() }) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyState(Icons.Search, stringResource(R.string.no_matches))
        }
        groups.forEach { (title, list) ->
            if (title != null && list.isNotEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
                Text("$title (${list.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
            items(list, key = { it.id }) { i ->
                InstanceCard(i, playStateOf(i.id, launch, running), actions, Modifier.fillMaxWidth(), wide = !ui.grid)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Box(Modifier.size(24.dp)) }
    }
}
