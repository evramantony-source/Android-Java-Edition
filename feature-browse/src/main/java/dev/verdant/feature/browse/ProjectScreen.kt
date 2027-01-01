package dev.verdant.feature.browse

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import dev.verdant.core.content.Project
import dev.verdant.core.content.ProjectType
import dev.verdant.core.content.ProjectVersion
import dev.verdant.core.content.ReleaseType
import dev.verdant.core.install.loader.VersionOrder
import dev.verdant.ui.components.Badge
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.MarkdownText
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.components.compactNumber
import dev.verdant.ui.components.relativeTime

/** One project: description, versions and gallery, with install to the chosen instance. */
@Composable
fun ProjectScreen(onBack: () -> Unit, onCurseForgeKey: () -> Unit = {}, vm: ProjectViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val instances by vm.instances.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val uri = LocalUriHandler.current
    val p = ui.project

    Column(Modifier.fillMaxSize()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 4.dp)) {
            IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.back)) }
            Text(p?.summary?.title.orEmpty(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (p != null) IconButton(onClick = { vm.toggleFavorite() }) {
                Icon(
                    if (ui.favorite) Icons.Heart else Icons.HeartOutline,
                    stringResource(if (ui.favorite) R.string.favorite_remove else R.string.favorite_add),
                    tint = if (ui.favorite) MaterialTheme.colorScheme.primary else LocalContentColor.current,
                )
            }
            if (p != null) IconButton(onClick = { runCatching { uri.openUri(p.pageUrl) } }) { Icon(Icons.OpenInNew, stringResource(R.string.open_website)) }
        }
        when {
            ui.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            p == null -> Box(Modifier.padding(16.dp)) { ErrorCard(ui.error ?: "", ui.fix, action = {
                Row {
                    if (ui.keyProblem) TextButton(onClick = onCurseForgeKey) { Text(stringResource(R.string.cf_enter_key)) }
                    TextButton(onClick = { vm.load() }) { Text(stringResource(R.string.retry)) }
                }
            }) }
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                item { Header(p, ui, vm) }
                item {
                    PrimaryTabRow(selectedTabIndex = tab) {
                        listOf(R.string.tab_description, R.string.tab_versions, R.string.tab_gallery).forEachIndexed { i, r ->
                            Tab(selected = tab == i, onClick = { tab = i }, text = { Text(stringResource(r)) })
                        }
                    }
                }
                when (tab) {
                    0 -> item {
                        if (p.body.isBlank()) Text(p.summary.description)
                        else MarkdownText(p.body, html = p.bodyIsHtml)
                    }
                    1 -> {
                        if (ui.target != null && p.summary.type != ProjectType.MODPACK) item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(stringResource(R.string.only_compatible, ui.target!!.name), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                                Switch(ui.compatibleOnly, vm::setCompatibleOnly)
                            }
                        }
                        ui.versionsError?.let { e -> item { ErrorCard(e, null, action = { TextButton(onClick = { vm.loadVersions() }) { Text(stringResource(R.string.retry)) } }) } }
                        if (ui.versionsLoading) item { Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                        else if (ui.versions.isEmpty() && ui.versionsError == null) item { EmptyState(Icons.Info, stringResource(R.string.no_versions)) }
                        items(ui.versions, key = { it.id }) { v -> VersionRow(v, v.id in ui.installedVersionIds, ui.busy) { vm.install(v) } }
                    }
                    else -> {
                        if (p.gallery.isEmpty()) item { EmptyState(Icons.Screenshot, stringResource(R.string.no_gallery)) }
                        items(p.gallery) { g ->
                            Column {
                                AsyncImage(g.url, g.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(12.dp)))
                                g.title?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp)) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (ui.pickTargetOpen && p != null) TargetPicker(p.summary, instances, vm::pickTarget, vm::dismiss)
    val blocked by vm.blocked.collectAsStateWithLifecycle()
    blocked?.let { BlockedDialog(it, { u -> vm.importBlocked(u) }, vm::dismissBlocked) }
    ui.pickWorld?.let { WorldPicker(it, vm::pickWorld, vm::dismiss) }
    ui.confirm?.let { plan -> PlanDialog(p?.summary?.title.orEmpty(), plan, vm::confirmInstall, vm::dismiss, vm::installAlternative) }
    ui.message?.let { m -> AlertDialog(onDismissRequest = vm::clearMessage, text = { Text(m) }, confirmButton = { TextButton(onClick = vm::clearMessage) { Text(stringResource(R.string.ok)) } }) }
}

@Composable
private fun Header(p: Project, ui: ProjectUi, vm: ProjectViewModel) {
    val uri = LocalUriHandler.current
    val s = p.summary
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProjectIcon(s.iconUrl, s.type, 80.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(s.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                if (s.author.isNotBlank()) Text(stringResource(R.string.by_author, s.author), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                androidx.compose.foundation.layout.FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Stat(Icons.Download, compactNumber(s.downloads))
                    Stat(Icons.Heart, compactNumber(s.follows))
                    if (s.updated > 0) Stat(Icons.Time, relativeTime(s.updated))
                }
            }
        }
        Text(s.description, style = MaterialTheme.typography.bodyMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        s.type == ProjectType.MODPACK -> stringResource(R.string.modpack_new_instance)
                        ui.target != null -> stringResource(R.string.installing_to, ui.target.name)
                        else -> stringResource(R.string.no_target)
                    },
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            InstallButton(ui.installed, ui.busy, s.type == ProjectType.MODPACK) { vm.install() }
        }
        if (s.categories.isNotEmpty() || p.loaders.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (p.loaders + s.categories).distinct().take(12).forEach { c -> AssistChip(onClick = {}, label = { Text(c.replace('-', ' ').replaceFirstChar(Char::titlecase)) }) }
        }
        if (p.links.isNotEmpty() || p.license != null) Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            p.links.forEach { l -> AssistChip(onClick = { runCatching { uri.openUri(l.url) } }, label = { Text(l.label) }, leadingIcon = { Icon(Icons.Link, null, Modifier.size(16.dp)) }) }
            p.license?.let { AssistChip(onClick = {}, label = { Text(it) }) }
        }
    }
}

@Composable
private fun VersionRow(v: ProjectVersion, installed: Boolean, busy: Boolean, onInstall: () -> Unit) = VerdantCard(Modifier.fillMaxWidth()) {
    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val (label, color) = when (v.releaseType) {
                    ReleaseType.RELEASE -> R.string.release to MaterialTheme.colorScheme.primary
                    ReleaseType.BETA -> R.string.beta to MaterialTheme.colorScheme.tertiary
                    ReleaseType.ALPHA -> R.string.alpha to MaterialTheme.colorScheme.error
                }
                Badge(stringResource(label), color)
                Text(v.name.ifBlank { v.versionNumber }, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                listOf(v.versionNumber.takeIf { it != v.name }, v.loaders.joinToString { it.replaceFirstChar(Char::titlecase) }.ifBlank { null }, gameVersionsSummary(v.gameVersions), relativeTime(v.published).ifBlank { null })
                    .filterNotNull().joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        InstallButton(installed, busy, false, onInstall)
    }
}

/** "1.20.1" or "1.20–1.20.4" for long lists. */
private fun gameVersionsSummary(list: List<String>): String? = when {
    list.isEmpty() -> null
    list.size <= 3 -> list.joinToString(", ")
    else -> list.sortedWith(VersionOrder).let { "${it.first()}–${it.last()}" }
}
