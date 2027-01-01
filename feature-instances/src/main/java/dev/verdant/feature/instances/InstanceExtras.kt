package dev.verdant.feature.instances

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.verdant.core.content.modpack.ManualFile
import dev.verdant.core.repo.ContentFile
import dev.verdant.core.repo.WorldInfo
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.SwitchRow
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.util.Share
import java.io.File

/** Icon for a content row: the jar's own logo, else the platform icon, else [fallback]. */
@Composable
fun ContentIcon(meta: ItemMeta?, fallback: androidx.compose.ui.graphics.vector.ImageVector, enabled: Boolean) {
    val bmp = remember(meta?.icon) { meta?.icon?.let { b -> runCatching { BitmapFactory.decodeByteArray(b, 0, b.size)?.asImageBitmap() }.getOrNull() } }
    Box(Modifier.size(40.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant), contentAlignment = Alignment.Center) {
        Icon(fallback, null, tint = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        when {
            bmp != null -> Image(bmp, null, Modifier.size(40.dp), contentScale = ContentScale.Crop, alpha = if (enabled) 1f else 0.5f)
            meta?.iconUrl != null -> AsyncImage(meta.iconUrl, null, Modifier.size(40.dp), contentScale = ContentScale.Crop, alpha = if (enabled) 1f else 0.5f)
        }
    }
}

/** Files a CurseForge pack couldn't download because their authors block other apps. */
@Composable
fun ManualDownloadsCard(files: List<ManualFile>, onImport: (List<android.net.Uri>) -> Unit, onDismiss: () -> Unit, onFetch: (() -> Unit)? = null) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) onImport(it) }
    val uri = LocalUriHandler.current
    VerdantCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Warning, null, tint = MaterialTheme.colorScheme.error)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.manual_title, files.size), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.hide)) }
            }
            Text(stringResource(if (files.any { it.sha1 == null && !it.lookedUp && it.platform != null }) R.string.manual_pack_body else R.string.manual_body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            onFetch?.let { androidx.compose.material3.Button(onClick = it) { Text(stringResource(R.string.manual_fetch)) } }
            androidx.compose.material3.OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.manual_import)) }
            files.forEach { f ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(f.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${f.folder}/${f.fileName}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { runCatching { uri.openUri(f.pageUrl) } }) { Icon(Icons.OpenInNew, stringResource(R.string.open_page)) }
                }
            }
        }
    }
}

@Composable
fun ScreenshotsTab(ui: InstanceUi, vm: InstanceViewModel) {
    val context = LocalContext.current
    var open by remember { mutableStateOf<File?>(null) }
    if (ui.screenshots.isEmpty()) { EmptyState(Icons.Screenshot, stringResource(R.string.no_screenshots), stringResource(R.string.no_screenshots_body)); return }
    LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ui.screenshots, key = { it.path }) { f ->
            AsyncImage(f, f.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)).clickable { open = f })
        }
    }
    open?.let { f ->
        AlertDialog(
            onDismissRequest = { open = null },
            title = { Text(f.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = { AsyncImage(f, f.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth().heightIn(max = 420.dp).clip(RoundedCornerShape(8.dp))) },
            confirmButton = { TextButton(onClick = { Share.files(context, listOf(f), f.name, "", mime = "image/png") }) { Text(stringResource(R.string.share)) } },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.deleteScreenshot(f); open = null }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { open = null }) { Text(stringResource(R.string.close)) }
                }
            },
        )
    }
}

/** A world's data packs: add from file, switch on/off, delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DatapacksSheet(world: WorldInfo, packs: List<ContentFile>, vm: InstanceViewModel) {
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) vm.addDatapacks(it) }
    ModalBottomSheet(onDismissRequest = { vm.openDatapacks(null) }) {
        Column(Modifier.padding(horizontal = 16.dp).navigationBarsPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.datapacks_of, world.name), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                OutlinedButton(onClick = { pick.launch(arrayOf("application/zip", "application/x-zip-compressed", "*/*")) }) {
                    Icon(Icons.Upload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.add_from_file))
                }
            }
            Text(stringResource(R.string.datapacks_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 6.dp))
            if (packs.isEmpty()) EmptyState(Icons.DataPacks, stringResource(R.string.no_datapacks))
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(6.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(packs, key = { it.file.path }) { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.DataPacks, null, tint = if (p.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                        Spacer(Modifier.width(10.dp))
                        Text(p.displayName, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Switch(p.enabled, { vm.toggleDatapack(p) })
                        IconButton(onClick = { vm.deleteDatapack(p) }) { Icon(Icons.Delete, stringResource(R.string.delete)) }
                    }
                }
            }
        }
    }
}

/** Export formats offered by the export dialog (Zalith's: zip, Modrinth, CurseForge, MultiMC). */
enum class ExportFormat(val ext: String) { MRPACK("mrpack"), CURSEFORGE("zip"), MULTIMC("zip"), ZIP("zip") }

/** Export as a Modrinth, CurseForge or MultiMC pack or a full launcher zip, then pick where to save it. */
@Composable
fun ExportDialog(name: String, vm: InstanceViewModel, onDismiss: () -> Unit) {
    var format by remember { mutableStateOf(ExportFormat.MRPACK) }
    var version by remember { mutableStateOf("1.0.0") }
    var worlds by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.export(uri, format, version, worlds)
        onDismiss()
    }
    val options = listOf(
        Triple(ExportFormat.MRPACK, R.string.export_mrpack, R.string.export_mrpack_body),
        Triple(ExportFormat.CURSEFORGE, R.string.export_curseforge, R.string.export_curseforge_body),
        Triple(ExportFormat.MULTIMC, R.string.export_multimc, R.string.export_multimc_body),
        Triple(ExportFormat.ZIP, R.string.export_zip, R.string.export_zip_body),
    )
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.export_title, name)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                options.forEach { (f, title, body) ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { format = f }) {
                        RadioButton(format == f, { format = f })
                        Column { Text(stringResource(title), fontWeight = FontWeight.SemiBold); Text(stringResource(body), style = MaterialTheme.typography.bodySmall) }
                    }
                }
                if (format == ExportFormat.MRPACK || format == ExportFormat.CURSEFORGE)
                    OutlinedTextField(version, { version = it }, label = { Text(stringResource(R.string.pack_version)) }, singleLine = true, modifier = Modifier.padding(top = 8.dp))
                SwitchRow(stringResource(R.string.include_worlds), worlds, { worlds = it })
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val base = name.replace(Regex("[^A-Za-z0-9 ._-]"), "_").trim().ifEmpty { "instance" }
                save.launch(when (format) {
                    ExportFormat.MRPACK -> "$base-$version.mrpack"
                    ExportFormat.CURSEFORGE -> "$base-$version-curseforge.zip"
                    ExportFormat.MULTIMC -> "$base-multimc.zip"
                    ExportFormat.ZIP -> "$base.zip"
                })
            }) { Text(stringResource(R.string.export)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** OptiFine builds for this game version; each notes the Forge build it was made for. */
@Composable
fun OptiFinePicker(builds: List<dev.verdant.core.install.loader.OptiFineBuild>, loading: Boolean, onPick: (dev.verdant.core.install.loader.OptiFineBuild) -> Unit, onDismiss: () -> Unit) = AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.add_optifine)) },
    text = {
        Column {
            Text(stringResource(R.string.optifine_forge_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                loading -> androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().padding(vertical = 16.dp))
                builds.isEmpty() -> Text(stringResource(R.string.optifine_none), Modifier.padding(top = 12.dp))
                else -> LazyColumn(Modifier.heightIn(max = 400.dp).padding(top = 8.dp)) {
                    items(builds, key = { it.edition }) { b ->
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPick(b) }.padding(vertical = 8.dp, horizontal = 4.dp)) {
                            Text(b.display + if (b.preview) " (preview)" else "", style = MaterialTheme.typography.bodyMedium)
                            Text(listOfNotNull(b.forge, b.date).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    },
    confirmButton = {},
    dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
)
