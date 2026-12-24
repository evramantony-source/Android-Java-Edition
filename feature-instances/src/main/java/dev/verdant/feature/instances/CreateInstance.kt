package dev.verdant.feature.instances

import dev.verdant.core.content.contentLoaders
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
import dev.verdant.core.install.GameInstaller
import dev.verdant.core.install.VersionCatalog
import dev.verdant.core.install.loader.LoaderVersion
import dev.verdant.core.install.loader.TestResult
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.InstanceRepository
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.SwitchRow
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
    val loaderVersions: List<LoaderVersion> = emptyList(),
    val loaderVersion: String? = null,
    val loadingLoaders: Boolean = false,
    val loaderError: String? = null,
    val icon: Uri? = null,
    val creating: Boolean = false,
    val created: String? = null,
    /** Fabric/Quilt: also install Fabric API from Modrinth (Zalith offers the same). */
    val fabricApi: Boolean = true,
) {
    val offersFabricApi get() = loader == LoaderType.FABRIC || loader == LoaderType.QUILT
    val versions get() = catalog?.versions?.filter { it.kind in kinds }.orEmpty()
}

/** Fabric API's Modrinth project id. */
private const val FABRIC_API_ID = "P7dR8mSH"

@HiltViewModel
class CreateInstanceViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val catalog: VersionCatalog,
    private val repo: InstanceRepository,
    private val installer: GameInstaller,
    private val content: dev.verdant.core.content.ContentInstaller,
    private val settings: dev.verdant.core.settings.SettingsRepository,
    private val tasks: dev.verdant.core.tasks.TaskQueue,
) : ViewModel() {
    fun setFabricApi(on: Boolean) = _ui.update { it.copy(fabricApi = on) }

    /** Fabric API's Modrinth project; installed into new Fabric/Quilt instances when asked. */
    private fun installFabricApi(inst: dev.verdant.core.model.Instance) = tasks.run("Installing Fabric API for ${inst.name}") { h ->
        val dir = repo.gameDirFor(inst, settings.current().game)
        val target = dev.verdant.core.content.InstallTarget(dir, inst.mcVersion, inst.loader.contentLoaders(inst.mcVersion), dev.verdant.core.content.ProjectType.MOD)
        val project = dev.verdant.core.content.ProjectSummary(
            dev.verdant.core.content.Platform.MODRINTH, FABRIC_API_ID, "fabric-api", dev.verdant.core.content.ProjectType.MOD,
            "Fabric API", "", "", null, 0, 0, emptyList(), 0,
        )
        h.update("Finding a Fabric API build for ${inst.mcVersion}")
        val plan = content.plan(target, project)
        content.install(plan) { d, t, name -> h.update(name, if (t > 0) d.toFloat() / t else null) }
        "Installed Fabric API"
    }

    private val _ui = MutableStateFlow(CreateUi())
    private var loaderJob: kotlinx.coroutines.Job? = null
    val ui: StateFlow<CreateUi> = _ui.asStateFlow()

    init { load() }

    fun load() = viewModelScope.launch {
        _ui.update { it.copy(loading = true, error = null) }
        try {
            val c = catalog.load()
            _ui.update { u ->
                // A preset version (from News) shows its kind too, so a snapshot is in the list.
                val kinds = c.find(u.version)?.kind?.let { u.kinds + it } ?: u.kinds
                u.copy(loading = false, catalog = c, version = u.version.ifBlank { c.latestRelease }, kinds = kinds)
            }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _ui.update { it.copy(loading = false, error = e.message ?: e.toString()) }
        }
    }

    fun setName(n: String) = _ui.update { it.copy(name = n.take(64)) }

    /** Starts the sheet on [v] (the News screen's "Create instance"). */
    fun preset(v: String) = _ui.update { u -> u.copy(version = v, kinds = u.catalog?.find(v)?.kind?.let { u.kinds + it } ?: u.kinds) }
    fun setVersion(v: String) { _ui.update { it.copy(version = v) }; loadLoaders() }
    fun toggleKind(k: VersionCatalog.Kind) = _ui.update { u ->
        val next = if (k in u.kinds) u.kinds - k else u.kinds + k
        u.copy(kinds = next.ifEmpty { setOf(VersionCatalog.Kind.RELEASE) })
    }
    fun setLoader(l: LoaderType) { _ui.update { it.copy(loader = l) }; loadLoaders() }
    fun setLoaderVersion(v: String) = _ui.update { it.copy(loaderVersion = v) }

    /** Loader builds for the chosen game version; the launcher's pick is preselected (none when no build works). */
    private fun loadLoaders() {
        loaderJob?.cancel()
        val u = _ui.value
        if (u.loader == LoaderType.VANILLA || u.version.isBlank()) { _ui.update { it.copy(loaderVersions = emptyList(), loaderVersion = null, loaderError = null, loadingLoaders = false) }; return }
        _ui.update { it.copy(loadingLoaders = true, loaderError = null, loaderVersions = emptyList(), loaderVersion = null) }
        loaderJob = viewModelScope.launch {
            try {
                val list = installer.loaderVersions(u.loader, u.version)
                _ui.update { it.copy(loadingLoaders = false, loaderVersions = list, loaderVersion = list.firstOrNull { v -> v.suggested }?.version) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                _ui.update { it.copy(loadingLoaders = false, loaderError = e.message ?: e.toString()) }
            }
        }
    }
    fun setIcon(uri: Uri?) = _ui.update { it.copy(icon = uri) }

    fun create() = viewModelScope.launch {
        val u = _ui.value
        if (u.version.isBlank() || u.creating) return@launch
        if (u.loader != LoaderType.VANILLA && u.loaderVersion == null) return@launch
        _ui.update { it.copy(creating = true, error = null) }
        try {
            val defaultName = if (u.loader == LoaderType.VANILLA) u.version else "${u.version} ${u.loader.display}"
            val inst = repo.create(u.name.ifBlank { defaultName }, u.version, loader = u.loader, loaderVersion = u.loaderVersion.takeIf { u.loader != LoaderType.VANILLA })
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
            if (u.offersFabricApi && u.fabricApi) installFabricApi(inst)
            _ui.update { it.copy(creating = false, created = inst.id) }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            _ui.update { it.copy(creating = false, error = e.message ?: e.toString()) }
        }
    }
}

/**
 * "Create instance" sheet (Modrinth's create modal, Custom tab). The loader itself is
 * installed on the first Play, together with the game files.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateInstanceSheet(onDismiss: () -> Unit, onCreated: (String) -> Unit, version: String? = null, vm: CreateInstanceViewModel = hiltViewModel()) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    LaunchedEffect(version) { version?.let(vm::preset) }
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
                CREATE_LOADERS.forEach { l -> Pill(l.display, ui.loader == l, onClick = { vm.setLoader(l) }) }
            }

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
            if (ui.loader != LoaderType.VANILLA && ui.catalog != null) {
                Text(stringResource(R.string.loader_version, ui.loader.display), style = MaterialTheme.typography.labelLarge)
                when {
                    ui.loadingLoaders -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text(stringResource(R.string.loading_versions))
                    }
                    ui.loaderError != null -> ErrorCard(ui.loaderError!!, stringResource(R.string.versions_offline_fix)) { TextButton(onClick = { vm.setLoader(ui.loader) }) { Text(stringResource(R.string.retry)) } }
                    ui.loaderVersions.isEmpty() -> Text(stringResource(R.string.loader_unsupported, ui.loader.display, ui.version), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    ui.loaderVersions.none { it.suggested } -> ErrorCard(
                        stringResource(R.string.loader_not_yet, ui.loader.display, ui.version),
                        ui.loaderVersions.firstNotNullOfOrNull { it.problem },
                    ) { if (ui.loader != LoaderType.FABRIC) TextButton(onClick = { vm.setLoader(LoaderType.FABRIC) }) { Text(stringResource(R.string.use_fabric_instead)) } }
                    else -> VerdantCard(Modifier.fillMaxWidth()) {
                        val labels = loaderLabels()
                        ChoiceRow(stringResource(R.string.loader_version, ui.loader.display), ui.loaderVersion ?: "", ui.loaderVersions.take(300).map { v -> v.version to labels.of(v) }, vm::setLoaderVersion)
                    }
                }
                ui.loaderVersions.firstOrNull { it.version == ui.loaderVersion }?.problem?.let {
                    Text(stringResource(R.string.loader_wont_work, "${ui.loader.display} ${ui.loaderVersions.first { it.version == ui.loaderVersion }.display}", ui.version) + " " + it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            if (ui.offersFabricApi && ui.catalog != null) VerdantCard(Modifier.fillMaxWidth()) {
                SwitchRow(stringResource(R.string.install_fabric_api), ui.fabricApi, vm::setFabricApi, summary = stringResource(R.string.install_fabric_api_summary))
            }
            if (ui.catalog != null) ui.error?.let { ErrorCard(it, null) }
            val ready = ui.version.isNotBlank() && !ui.creating && (ui.loader == LoaderType.VANILLA || ui.loaderVersion != null)
            Button(onClick = vm::create, enabled = ready, modifier = Modifier.fillMaxWidth()) {
                if (ui.creating) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                else { Icon(Icons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.create)) }
            }
            Text(stringResource(R.string.create_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.size(8.dp))
        }
    }
}

/** Loaders offered when creating an instance. */
val CREATE_LOADERS = listOf(LoaderType.VANILLA, LoaderType.FABRIC, LoaderType.QUILT, LoaderType.FORGE, LoaderType.NEOFORGE, LoaderType.OPTIFINE, LoaderType.LEGACY_FABRIC)

/** The words after a loader build's number. */
internal class LoaderLabels(private val recommended: String, private val latest: String, private val untested: String, private val tested: String, private val beta: String, private val broken: String) {
    /**
     * "recommended" only for the launcher's pick when a launch test of exactly this build reached
     * the title screen; "latest" when the pick was only seen starting; "untested" when it was never tested.
     */
    fun of(v: LoaderVersion): String = listOfNotNull(
        v.display,
        beta.takeIf { v.beta },
        when {
            v.problem != null -> broken
            v.suggested && v.tested == TestResult.PASSED -> recommended
            v.suggested -> latest
            v.tested == TestResult.PASSED -> tested
            else -> null
        },
        untested.takeIf { v.suggested && v.tested == TestResult.NONE && v.problem == null },
    ).joinToString(" · ")
}

@Composable
internal fun loaderLabels() = LoaderLabels(
    stringResource(R.string.recommended), stringResource(R.string.loader_latest), stringResource(R.string.loader_untested),
    stringResource(R.string.loader_tested), stringResource(R.string.beta), stringResource(R.string.loader_broken),
)
