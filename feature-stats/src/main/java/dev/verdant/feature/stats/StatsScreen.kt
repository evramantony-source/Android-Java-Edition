package dev.verdant.feature.stats

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.components.playTime
import dev.verdant.ui.components.relativeTime

@Composable
fun StatsScreen(onBack: () -> Unit, onOpenInstance: (String) -> Unit, vm: StatsViewModel = hiltViewModel()) {
    val s by vm.stats.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.stats_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.refresh() }) { Icon(Icons.Refresh, stringResource(R.string.stats_refresh)) }
        }
        val st = s
        when {
            st == null -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            st.instances.isEmpty() && st.launches == 0 -> EmptyState(Icons.Time, stringResource(R.string.stats_empty), stringResource(R.string.stats_empty_body))
            else -> LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tile(stringResource(R.string.stats_total), playTime(st.totalMs), Modifier.weight(1f))
                        Tile(stringResource(R.string.stats_launches), st.launches.toString(), Modifier.weight(1f), stringResource(R.string.stats_launches_30d, st.launches30d))
                    }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Tile(stringResource(R.string.stats_most_version), st.versions.firstOrNull()?.version ?: "—", Modifier.weight(1f), st.versions.firstOrNull()?.let { playTime(it.ms) })
                        Tile(stringResource(R.string.stats_last_played), st.lastPlayed?.name ?: "—", Modifier.weight(1f), st.lastPlayed?.let { relativeTime(it.lastPlayed) })
                    }
                }
                if (st.instances.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.stats_per_instance)) }
                    val top = st.instances.first().playTimeMs.coerceAtLeast(1)
                    items(st.instances, key = { "i-" + it.id }) { i ->
                        VerdantCard(Modifier.fillMaxWidth(), onClick = { onOpenInstance(i.id) }) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                InstanceIcon(i.name, i.iconPath, i.loader, 40.dp)
                                Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                    Row {
                                        Text(i.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(playTime(i.playTimeMs), style = MaterialTheme.typography.labelMedium)
                                    }
                                    Bar(i.playTimeMs.toFloat() / top)
                                    Text(listOf(i.mcVersion, i.loader.display, relativeTime(i.lastPlayed)).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
                if (st.versions.size > 1) {
                    item { SectionTitle(stringResource(R.string.stats_per_version)) }
                    val top = st.versions.first().ms.coerceAtLeast(1)
                    items(st.versions, key = { "v-" + it.version }) { v ->
                        Column(Modifier.padding(horizontal = 4.dp)) {
                            Row { Text(v.version, Modifier.weight(1f)); Text(playTime(v.ms), style = MaterialTheme.typography.labelMedium) }
                            Bar(v.ms.toFloat() / top)
                        }
                    }
                }
                if (st.recent.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.stats_history)) }
                    items(st.recent, key = { "h-" + it.at + it.instanceId }) { r ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp)) {
                            Text(r.instanceName, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(r.mcVersion + " · " + DateUtils.formatDateTime(context, r.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                item { Text(stringResource(R.string.stats_note), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
            }
        }
    }
}

@Composable
private fun Tile(label: String, value: String, modifier: Modifier, sub: String? = null) {
    VerdantCard(modifier) {
        Column(Modifier.padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(value, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            sub?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun Bar(fraction: Float) {
    Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0.02f, 1f)).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.primary))
    }
}
