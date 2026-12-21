package dev.verdant.feature.instances

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.ui.components.ArchMismatchBanner
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.components.relativeTime

@Composable
fun HomeScreen(onOpen: (String) -> Unit, onCreate: () -> Unit, onLibrary: () -> Unit, vm: InstancesViewModel = hiltViewModel()) {
    val instances by vm.instances.collectAsStateWithLifecycle()
    val launch by vm.launcher.state.collectAsStateWithLifecycle()
    val running by vm.launcher.running.collectAsStateWithLifecycle()
    val worlds by vm.recentWorlds.collectAsStateWithLifecycle()
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    val actions = remember(vm) {
        InstanceActions({ onOpen(it.id) }, { vm.play(it.id) }, vm::stop, vm::pin, vm::duplicate, vm::delete, vm::profilesDir)
    }
    val recent = remember(instances) {
        instances.sortedWith(compareByDescending<dev.verdant.core.model.Instance> { it.pinned }.thenByDescending { it.lastPlayed }).take(10)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 8.dp)) {
        item { ArchMismatchBanner(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) }
        if (instances.isEmpty()) {
            item {
                EmptyState(Icons.Game, stringResource(R.string.welcome), stringResource(R.string.welcome_body)) {
                    Button(onClick = onCreate) { Icon(Icons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.create_first)) }
                }
            }
            return@LazyColumn
        }
        item { SectionTitle(stringResource(R.string.jump_back_in), Modifier.padding(horizontal = 16.dp)) {
            androidx.compose.material3.TextButton(onClick = onLibrary) { Text(stringResource(R.string.see_all)) }
        } }
        item {
            LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(recent, key = { it.id }) { i ->
                    InstanceCard(i, playStateOf(i.id, launch, running), actions, Modifier.width(220.dp))
                }
            }
        }
        if (worlds.isNotEmpty()) {
            item { SectionTitle(stringResource(R.string.recent_worlds), Modifier.padding(horizontal = 16.dp)) }
            items(worlds, key = { it.instance.id + "/" + it.world.folder.name }) { rw ->
                VerdantCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), onClick = { onOpen(rw.instance.id) }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val icon = remember(rw.world.iconFile) { rw.world.iconFile?.let { runCatching { android.graphics.BitmapFactory.decodeFile(it.path) }.getOrNull() } }
                        if (icon != null) Image(
                            androidx.compose.ui.graphics.painter.BitmapPainter(icon.asImageBitmap(), filterQuality = FilterQuality.None), null,
                            Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)),
                        ) else InstanceIcon(rw.world.name, null, rw.instance.loader, 44.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(rw.world.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("${rw.instance.name} · ${relativeTime(rw.world.lastPlayed)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        val ps = playStateOf(rw.instance.id, launch, running)
                        dev.verdant.ui.components.PlayButton({ vm.play(rw.instance.id) }, preparing = ps.preparing, progress = ps.progress, running = ps.running, onStop = vm::stop, compact = true,
                            label = stringResource(dev.verdant.ui.R.string.play), stopLabel = stringResource(dev.verdant.ui.R.string.stop))
                    }
                }
            }
        }
        item { Column(Modifier.padding(16.dp)) {} }
    }
}
