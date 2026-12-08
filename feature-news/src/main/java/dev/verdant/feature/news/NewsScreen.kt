package dev.verdant.feature.news

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.verdant.core.home.MinecraftNews
import dev.verdant.core.install.VersionCatalog
import dev.verdant.ui.components.Badge
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.MarkdownText
import dev.verdant.ui.components.VerdantCard

@Composable
fun NewsScreen(onBack: () -> Unit, onCreateInstance: (String) -> Unit, vm: NewsViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val context = LocalContext.current
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, null) }
            Text(stringResource(R.string.news_title), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            IconButton(onClick = { vm.refresh() }) { Icon(Icons.Refresh, stringResource(R.string.news_refresh)) }
        }
        if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
        PrimaryTabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.news_tab_versions)) })
            Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.news_tab_news)) })
        }
        ui.error?.let { ErrorCard(stringResource(R.string.news_error, it), stringResource(R.string.news_error_fix)) }
        LazyColumn(contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (tab == 0) {
                ui.latest?.let { l -> item { LatestCard(l, onCreateInstance) } }
                items(ui.notes, key = { "n-" + it.id + it.version }) { n ->
                    VerdantCard(Modifier.fillMaxWidth(), onClick = { vm.open(n) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            vm.news.imageUrl(n.image)?.let { url ->
                                AsyncImage(url, null, Modifier.size(72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
                            }
                            Column(Modifier.padding(start = 12.dp).weight(1f)) {
                                Text(n.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Badge(if (n.type == "release") stringResource(R.string.news_release) else stringResource(R.string.news_snapshot),
                                        if (n.type == "release") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.tertiary)
                                    Text(n.date.take(10), style = MaterialTheme.typography.bodySmall)
                                }
                                if (n.shortText.isNotBlank()) Text(n.shortText, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                if (!ui.loading && ui.notes.isEmpty() && ui.latest == null) item { EmptyState(Icons.Info, stringResource(R.string.news_none)) }
            } else {
                items(ui.articles, key = { "a-" + it.id + it.title }) { a ->
                    val link = a.readMoreLink.takeIf { it.startsWith("https://") }
                    VerdantCard(Modifier.fillMaxWidth(), onClick = link?.let { l -> { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(l))) } } }) {
                        Column {
                            vm.news.imageUrl(a.playPageImage)?.let { url ->
                                AsyncImage(url, null, Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(MaterialTheme.colorScheme.surfaceVariant), contentScale = ContentScale.Crop)
                            }
                            Column(Modifier.padding(12.dp)) {
                                Text(a.title, style = MaterialTheme.typography.titleSmall)
                                if (a.text.isNotBlank()) Text(a.text, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                Text(a.date.take(10), style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                if (!ui.loading && ui.articles.isEmpty()) item { EmptyState(Icons.Info, stringResource(R.string.news_none)) }
            }
            item { Text(stringResource(R.string.news_source), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp)) }
        }
    }
    ui.open?.let { n -> PatchNoteSheet(n, ui, vm, onCreateInstance) }
}

@Composable
private fun LatestCard(l: Latest, onCreate: (String) -> Unit) {
    VerdantCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.news_latest), style = MaterialTheme.typography.titleMedium)
            listOfNotNull(l.release?.let { it to R.string.news_latest_release }, l.snapshot?.takeIf { s -> s.id != l.release?.id }?.let { it to R.string.news_latest_snapshot }).forEach { (v, label) ->
                LatestRow(v, stringResource(label), onCreate)
            }
        }
    }
}

@Composable
private fun LatestRow(v: VersionCatalog.GameVersion, label: String, onCreate: (String) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(v.label, style = MaterialTheme.typography.titleMedium)
            Text(v.releaseTime.take(10), style = MaterialTheme.typography.bodySmall)
        }
        OutlinedButton({ onCreate(v.id) }) { Text(stringResource(R.string.news_create)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PatchNoteSheet(n: MinecraftNews.PatchNote, ui: NewsUi, vm: NewsViewModel, onCreate: (String) -> Unit) {
    ModalBottomSheet(onDismissRequest = vm::close, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(n.title, style = MaterialTheme.typography.titleLarge)
            if (n.version.isNotBlank()) Button({ vm.close(); onCreate(n.version) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.news_create_for, n.version)) }
            val body = ui.body
            when {
                body != null -> MarkdownText(body, html = true)
                ui.bodyError != null -> Text(stringResource(R.string.news_error, ui.bodyError), color = MaterialTheme.colorScheme.error)
                else -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
        }
    }
}
