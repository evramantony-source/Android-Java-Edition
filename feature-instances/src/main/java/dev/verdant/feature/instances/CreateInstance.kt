package dev.verdant.feature.instances

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.verdant.core.install.VersionCatalog
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class CreateUi(
    val loading: Boolean = true,
    val error: String? = null,
    val catalog: VersionCatalog.Catalog? = null,
    val kinds: Set<VersionCatalog.Kind> = setOf(VersionCatalog.Kind.RELEASE),
    val name: String = "",
    val version: String = "",
    val loader: LoaderType = LoaderType.VANILLA,
    val icon: Uri? = null,
    val creating: Boolean = false,
    val created: String? = null,
) {
    val versions get() = catalog?.versions?.filter { it.kind in kinds }.orEmpty()
}

@HiltViewModel
class CreateInstanceViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalog: VersionCatalog,
    private val repo: InstanceRepository,
) : ViewModel() {
    private val _ui = MutableStateFlow(CreateUi())
    val ui: StateFlow<CreateUi> = _ui.asStateFlow()

    init { load() }

    fun load() = viewModelScope.launch {
        _ui.update { it.copy(loading = true, error = null) }
        try {
            val c = catalog.load()
            _ui.update { it.copy(loading = false, catalog = c, version = it.version.ifBlank { c.latestRelease }) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _ui.update { it.copy(loading = false, error = e.message ?: e.toString()) }
        }
    }

    fun setName(n: String) = _ui.update { it.copy(name = n.take(64)) }
    fun setVersion(v: String) = _ui.update { it.copy(version = v) }
    fun toggleKind(k: VersionCatalog.Kind) = _ui.update { u ->
        val next = if (k in u.kinds) u.kinds - k else u.kinds + k
        u.copy(kinds = next.ifEmpty { setOf(VersionCatalog.Kind.RELEASE) })
    }
    fun setLoader(l: LoaderType) = _ui.update { it.copy(loader = l) }
    fun setIcon(uri: Uri?) = _ui.update { it.copy(icon = uri) }

    fun create() = viewModelScope.launch {
        val u = _ui.value
        if (u.version.isBlank() || u.creating) return@launch
        _ui.update { it.copy(creating = true, error = null) }
        try {
            val inst = repo.create(u.name.ifBlank { u.version }, u.version)
            u.icon?.let { uri ->
                val target = File(repo.folder(inst.id), "icon.png")
                withContext(Dispatchers.IO) {
                    val bmp = context.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it) }
                    if (bmp != null) {
                        val scaled = android.graphics.Bitmap.createScaledBitmap(bmp, 128, 128 * bmp.height / bmp.width.coerceAtLeast(1), true)
                        target.outputStream().use { scaled.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                    }
                }
                if (target.isFile) repo.update(inst.id) { it.copy(iconPath = target.absolutePath) }
            }
            _ui.update { it.copy(creating = false, created = inst.id) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _ui.update { it.copy(creating = false, error = e.message ?: e.toString()) }
        }
    }
}

/**
 * "Create instance" sheet (Modrinth's create modal, Custom tab). Mod loaders install with
 * Phase 4; until then only Vanilla can be picked.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateInstanceSheet(onDismiss: () -> Unit, onCreated: (String) -> Unit, vm: CreateInstanceViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(ui.created) { ui.created?.let(onCreated) }
    val pickIcon = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { vm.setIcon(it) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.create_instance), style = MaterialTheme.typography.titleLarge)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(64.dp)) {
                    val preview = ui.icon
                    if (preview != null) dev.verdant.ui.components.UriImage(preview, 64.dp)
                    else InstanceIcon(ui.name.ifBlank { ui.version.ifBlank { "?" } }, null, ui.loader, 64.dp)
                }
                Spacer(Modifier.width(12.dp))
                OutlinedButton(onClick = { pickIcon.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) { Text(stringResource(R.string.choose_icon)) }
                if (ui.icon != null) TextButton(onClick = { vm.setIcon(null) }) { Text(stringResource(R.string.reset)) }
            }
            OutlinedTextField(ui.name, vm::setName, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.name)) }, singleLine = true,
                placeholder = { Text(ui.version.ifBlank { stringResource(R.string.name) }) })

            Text(stringResource(R.string.loader), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(LoaderType.VANILLA, LoaderType.FABRIC, LoaderType.QUILT, LoaderType.FORGE, LoaderType.NEOFORGE, LoaderType.OPTIFINE).forEach { l ->
                    Pill(l.display, ui.loader == l, onClick = { vm.setLoader(l) }, enabled = l == LoaderType.VANILLA)
                }
            }
            if (ui.loader == LoaderType.VANILLA) Text(stringResource(R.string.loaders_later), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            Text(stringResource(R.string.minecraft_version), style = MaterialTheme.typography.labelLarge)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                    VersionCatalog.Kind.RELEASE to R.string.kind_release, VersionCatalog.Kind.SNAPSHOT to R.string.kind_snapshot,
                    VersionCatalog.Kind.BETA to R.string.kind_beta, VersionCatalog.Kind.ALPHA to R.string.kind_alpha, VersionCatalog.Kind.SPECIAL to R.string.kind_special,
                ).forEach { (k, r) -> Pill(stringResource(r), k in ui.kinds, onClick = { vm.toggleKind(k) }) }
            }
            when {
                ui.loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.loading_versions))
                }
                ui.catalog == null -> ErrorCard(ui.error ?: "", stringResource(R.string.versions_offline_fix)) { TextButton(onClick = { vm.load() }) { Text(stringResource(R.string.retry)) } }
                else -> VerdantCard(Modifier.fillMaxWidth()) {
                    ChoiceRow(stringResource(R.string.minecraft_version), ui.version, ui.versions.take(400).map { it.id to it.label }, vm::setVersion)
                }
            }
            if (ui.catalog != null) ui.error?.let { ErrorCard(it, null) }
            Button(onClick = vm::create, enabled = ui.version.isNotBlank() && !ui.creating, modifier = Modifier.fillMaxWidth()) {
                if (ui.creating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else { Icon(Icons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.create)) }
            }
            Text(stringResource(R.string.create_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(8.dp))
        }
    }
}
