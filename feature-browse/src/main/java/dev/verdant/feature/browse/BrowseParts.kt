package dev.verdant.feature.browse

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.verdant.core.content.InstallPlan
import dev.verdant.core.content.ProjectSummary
import dev.verdant.core.content.ProjectType
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.LoaderBadge
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.components.compactNumber
import dev.verdant.ui.components.relativeTime

fun ProjectType.icon(): ImageVector = when (this) {
    ProjectType.MOD -> Icons.Mods
    ProjectType.MODPACK -> Icons.Modpacks
    ProjectType.RESOURCE_PACK -> Icons.ResourcePacks
    ProjectType.SHADER -> Icons.Shaders
    ProjectType.DATAPACK -> Icons.DataPacks
    ProjectType.WORLD -> Icons.Worlds
}

fun ProjectType.label(): Int = when (this) {
    ProjectType.MOD -> R.string.type_mods
    ProjectType.MODPACK -> R.string.type_modpacks
    ProjectType.RESOURCE_PACK -> R.string.type_resource_packs
    ProjectType.SHADER -> R.string.type_shaders
    ProjectType.DATAPACK -> R.string.type_datapacks
    ProjectType.WORLD -> R.string.type_worlds
}

/** Project icon from the platform, or the type's symbol while it loads / when there is none. */
@Composable
fun ProjectIcon(url: String?, type: ProjectType, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size / 5)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(type.icon(), null, Modifier.size(size / 2), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (url != null) AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(size))
    }
}

@Composable
fun InstallButton(installed: Boolean, busy: Boolean, modpack: Boolean, onClick: () -> Unit) = when {
    busy -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
    installed && !modpack -> Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(4.dp))
        Text(stringResource(R.string.installed), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
    }
    else -> FilledTonalButton(onClick = onClick) {
        Icon(Icons.Download, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.install))
    }
}

@Composable
fun ProjectCard(p: ProjectSummary, installed: Boolean, busy: Boolean, onClick: () -> Unit, onInstall: () -> Unit) = VerdantCard(Modifier.fillMaxWidth(), onClick = onClick) {
    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
        ProjectIcon(p.iconUrl, p.type, 64.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.author.isNotBlank()) Text(stringResource(R.string.by_author, p.author), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            Text(p.description, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
            // Wraps to a second line beside the Install button on a narrow screen.
            FlowRow(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Stat(Icons.Download, compactNumber(p.downloads))
                Stat(Icons.Heart, compactNumber(p.follows))
                if (p.updated > 0) Stat(Icons.Time, relativeTime(p.updated))
            }
            if (p.categories.isNotEmpty()) Text(
                p.categories.take(4).joinToString(" · ") { it.replace('-', ' ').replaceFirstChar(Char::titlecase) },
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        Spacer(Modifier.width(8.dp))
        InstallButton(installed, busy, p.type == ProjectType.MODPACK, onInstall)
    }
}

@Composable
fun Stat(icon: ImageVector, text: String) = Row(verticalAlignment = Alignment.CenterVertically) {
    Icon(icon, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.width(3.dp))
    Text(text, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, softWrap = false)
}

/** Which instance to install into. Mods need an instance with a mod loader. */
@Composable
fun TargetPicker(project: ProjectSummary, instances: List<Instance>, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    val usable = instances.filter { project.type != ProjectType.MOD || it.loader !in setOf(LoaderType.VANILLA, LoaderType.OPTIFINE) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.install_to_title, project.title)) },
        text = {
            if (usable.isEmpty()) Text(stringResource(if (project.type == ProjectType.MOD) R.string.no_modded_instances else R.string.no_instances))
            else LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(usable, key = { it.id }) { i ->
                    ListItem(
                        headlineContent = { Text(i.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = { Text(i.mcVersion) },
                        leadingContent = { InstanceIcon(i.name, i.iconPath, i.loader, 40.dp) },
                        trailingContent = { LoaderBadge(i.loader) },
                        modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { onPick(i.id) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun WorldPicker(worlds: List<String>, onPick: (String) -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.pick_world)) },
    text = {
        LazyColumn(Modifier.heightIn(max = 360.dp)) {
            items(worlds) { w -> TextButton(onClick = { onPick(w) }, modifier = Modifier.fillMaxWidth()) { Text(w, Modifier.fillMaxWidth()) } }
        }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)

/** Lists what an install will download and anything to watch out for. */
@Composable
fun PlanDialog(title: String, plan: InstallPlan, onConfirm: () -> Unit, onDismiss: () -> Unit, onAlternative: (String, String) -> Unit = { _, _ -> }) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.install_title, title)) },
    text = {
        LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(plan.advice) { a ->
                Column(Modifier.fillMaxWidth()) {
                    Text(a.title, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
                    Text(a.text, style = MaterialTheme.typography.bodySmall)
                    if (a.alternativeSlug != null) TextButton(onClick = { onAlternative(a.alternativeSlug!!, a.alternativeName ?: a.alternativeSlug!!) }) {
                        Text(stringResource(R.string.install_instead, a.alternativeName ?: a.alternativeSlug!!))
                    }
                }
            }
            if (plan.alreadyInstalled) item { Text(stringResource(R.string.already_installed), color = MaterialTheme.colorScheme.primary) }
            items(plan.duplicates) { d ->
                Text(stringResource(R.string.plan_duplicate, d.title, d.platform?.display ?: stringResource(R.string.plan_by_hand), d.fileName), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.tertiary)
            }
            if (plan.items.size > 1) item { Text(pluralStringResource(R.plurals.with_dependencies, plan.items.size - 1, plan.items.size - 1), style = MaterialTheme.typography.titleSmall) }
            items(plan.items) { it ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProjectIcon(it.iconUrl, ProjectType.MOD, 32.dp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(it.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(it.file.fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (it.blocked) Text(stringResource(R.string.plan_blocked), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
            if (plan.missing.isNotEmpty()) item {
                Text(stringResource(R.string.missing_deps, plan.missing.joinToString { it.title }), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (plan.conflicts.isNotEmpty()) item {
                Text(stringResource(R.string.conflicts, plan.conflicts.joinToString { it.title }), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }
            if (plan.optional.isNotEmpty()) item {
                Text(stringResource(R.string.optional_deps, plan.optional.joinToString { it.title }), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
            }
        }
    },
    confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(if (plan.alreadyInstalled) R.string.reinstall else if (plan.duplicates.isNotEmpty()) R.string.plan_replace else R.string.install)) } },
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)
