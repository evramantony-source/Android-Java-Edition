package dev.verdant.feature.instances

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.model.Instance
import dev.verdant.core.model.InstanceSettings
import dev.verdant.core.model.LoaderType
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.OverrideRow
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.SettingRow
import dev.verdant.ui.components.SliderRow
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.util.DeviceInfo

/**
 * Per-instance settings. Every value has a "use global" state (null in [InstanceSettings]),
 * Zalith's FOLLOW_GLOBAL, shown as an override switch.
 */
@Composable
fun InstanceSettingsTab(i: Instance, vm: InstanceViewModel) {
    val g by vm.global.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val s = i.settings
    val context = LocalContext.current
    val maxRam = remember { DeviceInfo.maxGameRamMb(context) }
    var editing by remember { mutableStateOf<TextEdit?>(null) }
    val pickIcon = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { vm.setIcon(it ?: return@rememberLauncherForActivityResult) }
    val auto = stringResource(R.string.automatic)
    val useGlobal = stringResource(R.string.using_global)
    fun upd(f: (InstanceSettings) -> InstanceSettings) = vm.update(f)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        SectionTitle(stringResource(R.string.section_general))
        Card {
            SettingRow(stringResource(R.string.name), i.name, onClick = { editing = TextEdit(R.string.name, i.name) { vm.rename(it) } }, leading = Icons.Edit)
            SettingRow(stringResource(R.string.icon), stringResource(R.string.icon_summary), onClick = { pickIcon.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, leading = Icons.ResourcePacks) {
                if (i.iconPath != null) TextButton(onClick = { vm.setIcon(null) }) { Text(stringResource(R.string.reset)) }
            }
            SettingRow(stringResource(R.string.group_group), i.group ?: stringResource(R.string.ungrouped), onClick = { editing = TextEdit(R.string.group_group, i.group ?: "") { vm.setGroup(it) } }, leading = Icons.Library)
        }

        SectionTitle(stringResource(R.string.section_installation))
        Card {
            LaunchedEffect(Unit) { vm.loadReleases(); vm.loadLoaderVersions() }
            ChoiceRow(stringResource(R.string.minecraft_version), i.mcVersion, (ui.releases.ifEmpty { listOf(i.mcVersion) }).take(80).map { it to it }, vm::changeVersion)
            if (i.loader != LoaderType.VANILLA) {
                val labels = loaderLabels()
                val current = i.loaderVersion ?: ""
                val options = ui.loaderVersions.ifEmpty { listOf(dev.verdant.core.install.loader.LoaderVersion(current)) }.take(300)
                    .map { v -> v.version to labels.of(v) }
                ChoiceRow(stringResource(R.string.loader_version, i.loader.display), current, options, vm::changeLoaderVersion,
                    summary = stringResource(R.string.loader_reinstall_note))
                ui.loaderOffer?.let { o ->
                    SettingRow(stringResource(R.string.update_loader), stringResource(R.string.update_loader_to, o.display), onClick = { vm.changeLoaderVersion(o.version) }, leading = Icons.Download)
                }
            }
            val repairTitle = stringResource(R.string.repairing, i.name)
            val repairDone = stringResource(R.string.repair_done)
            SettingRow(stringResource(R.string.repair), stringResource(R.string.repair_summary), onClick = { vm.repair(repairTitle, repairDone) }, leading = Icons.Refresh)
        }

        SectionTitle(stringResource(R.string.section_java))
        Card {
            val runtimes = listOf<String?>(null) + ui.runtimes.filter { it.compatible }.map { it.name }
            OverrideRow(stringResource(R.string.java_runtime), s.javaRuntime != null, { on -> upd { it.copy(javaRuntime = if (on) runtimes.getOrNull(1) ?: "" else null) } },
                if (g.autoPickJava || g.javaRuntime.isBlank()) "$useGlobal: $auto" else "$useGlobal: ${g.javaRuntime}") {
                ChoiceRow(stringResource(R.string.java_runtime), s.javaRuntime, ui.runtimes.filter { it.compatible }.map { r -> r.name to "${r.name} (Java ${r.javaVersion})" }, { v -> upd { it.copy(javaRuntime = v) } })
            }
            OverrideRow(stringResource(R.string.memory), s.ramMb != null, { on -> upd { it.copy(ramMb = if (on) g.ramMb else null) } }, "$useGlobal: ${g.ramMb} MB") {
                SliderRow(stringResource(R.string.memory), (s.ramMb ?: g.ramMb).coerceIn(512, maxRam), 512..maxRam, { v -> upd { it.copy(ramMb = v) } }, step = 128, format = { "$it MB" })
            }
            OverrideRow(stringResource(R.string.jvm_args), s.jvmArgs != null, { on -> upd { it.copy(jvmArgs = if (on) g.jvmArgs else null) } }, "$useGlobal: ${g.jvmArgs.ifBlank { "—" }}") {
                SettingRow(stringResource(R.string.jvm_args), s.jvmArgs.orEmpty().ifBlank { "—" }, onClick = { editing = TextEdit(R.string.jvm_args, s.jvmArgs.orEmpty()) { v -> upd { it.copy(jvmArgs = v) } } })
            }
        }

        SectionTitle(stringResource(R.string.section_graphics))
        Card {
            val recommended = stringResource(R.string.recommended)
            OverrideRow(stringResource(R.string.renderer), s.renderer != null, { on -> upd { it.copy(renderer = if (on) ui.renderers.firstOrNull()?.id ?: "" else null) } },
                "$useGlobal: ${ui.renderers.firstOrNull { it.id == g.renderer }?.name ?: auto}") {
                ChoiceRow(stringResource(R.string.renderer), s.renderer, ui.renderers.map { r -> r.id to (r.name + if (r.id in ui.recommended) " · $recommended" else "") }, { v -> upd { it.copy(renderer = v) } })
            }
            if (ui.drivers.size > 1) OverrideRow(stringResource(R.string.vulkan_driver), s.driver != null, { on -> upd { it.copy(driver = if (on) g.vulkanDriver else null) } },
                "$useGlobal: ${ui.drivers.firstOrNull { it.id == g.vulkanDriver }?.name ?: ui.drivers.first().name}") {
                ChoiceRow(stringResource(R.string.vulkan_driver), s.driver ?: g.vulkanDriver, ui.drivers.map { it.id to it.name }, { v -> upd { it.copy(driver = v) } })
            }
            val apis = listOf("auto" to stringResource(R.string.api_auto), "vulkan" to stringResource(R.string.api_vulkan), "opengl" to stringResource(R.string.api_opengl))
            OverrideRow(stringResource(R.string.graphics_api), s.graphicsApi != null, { on -> upd { it.copy(graphicsApi = if (on) g.graphicsApi else null) } },
                "$useGlobal: ${apis.firstOrNull { it.first == apiKey(g.graphicsApi) }?.second ?: g.graphicsApi}") {
                ChoiceRow(stringResource(R.string.graphics_api), apiKey(s.graphicsApi ?: g.graphicsApi), apis, { v -> upd { it.copy(graphicsApi = v) } }, summary = stringResource(R.string.graphics_api_summary))
            }
            OverrideRow(stringResource(R.string.resolution), s.resolutionScale != null, { on -> upd { it.copy(resolutionScale = if (on) g.resolutionScale else null) } }, "$useGlobal: ${g.resolutionScale}%") {
                SliderRow(stringResource(R.string.resolution), s.resolutionScale ?: g.resolutionScale, 25..100, { v -> upd { it.copy(resolutionScale = v) } }, step = 5, format = { "$it%" },
                    summary = stringResource(R.string.resolution_summary))
            }
            val layouts by vm.layouts.collectAsStateWithLifecycle()
            ChoiceRow(
                stringResource(R.string.control_layout), s.controlLayout.orEmpty(),
                listOf("" to stringResource(R.string.control_layout_global)) + layouts.filter { it.problem == null }.map { it.fileName to it.name },
                { v -> upd { it.copy(controlLayout = v.ifBlank { null }) } },
            )
            val pads by vm.padProfiles.collectAsStateWithLifecycle()
            pads?.let { list ->
                ChoiceRow(
                    stringResource(R.string.controller_profile), s.controllerProfile.orEmpty(),
                    listOf("" to stringResource(R.string.controller_profile_auto)) + list.map { it.id to it.name },
                    { v -> upd { it.copy(controllerProfile = v.ifBlank { null }) } },
                )
            }
        }

        SectionTitle(stringResource(R.string.section_game))
        Card {
            SettingRow(stringResource(R.string.game_args), s.gameArgs.orEmpty().ifBlank { "—" }, onClick = { editing = TextEdit(R.string.game_args, s.gameArgs.orEmpty()) { v -> upd { it.copy(gameArgs = v.ifBlank { null }) } } })
            SettingRow(stringResource(R.string.auto_join), s.serverIp ?: stringResource(R.string.off), onClick = { editing = TextEdit(R.string.auto_join, s.serverIp.orEmpty()) { v -> upd { it.copy(serverIp = v.trim().ifBlank { null }) } } })
            OverrideRow(stringResource(R.string.custom_info), s.customInfo != null, { on -> upd { it.copy(customInfo = if (on) g.customInfo else null) } }, "$useGlobal: ${g.customInfo}") {
                SettingRow(stringResource(R.string.custom_info), s.customInfo.orEmpty().ifBlank { "—" }, onClick = { editing = TextEdit(R.string.custom_info, s.customInfo.orEmpty()) { v -> upd { it.copy(customInfo = v) } } })
            }
        }

        SectionTitle(stringResource(R.string.section_advanced))
        Card {
            val on = stringResource(R.string.on); val off = stringResource(R.string.off)
            ChoiceRow(stringResource(R.string.isolation), s.versionIsolation, listOf(null to "$useGlobal (${if (g.versionIsolation) on else off})", true to on, false to off),
                { v -> upd { it.copy(versionIsolation = v) } }, summary = stringResource(R.string.isolation_summary))
            ChoiceRow(stringResource(R.string.skip_integrity), s.skipIntegrityCheck, listOf(null to "$useGlobal (${if (g.skipIntegrityCheck) on else off})", true to on, false to off),
                { v -> upd { it.copy(skipIntegrityCheck = v) } }, summary = stringResource(R.string.skip_integrity_summary))
            ChoiceRow(stringResource(R.string.touch_controller), s.touchController == true, listOf(false to off, true to on),
                { v -> upd { it.copy(touchController = v.takeIf { it }) } }, summary = stringResource(R.string.touch_controller_summary))
        }
        Text(stringResource(R.string.folder_path, vm.folderPath()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 16.dp))
    }

    editing?.let { e ->
        var text by remember(e) { mutableStateOf(e.value) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(e.title)) },
            text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { e.save(text); editing = null }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

private class TextEdit(val title: Int, val value: String, val save: (String) -> Unit)

@Composable
private fun Card(content: @Composable () -> Unit) = VerdantCard(Modifier.fillMaxWidth()) { Column { content() } }

/** Older settings files hold "default_opengl" or "default"; both now mean Auto. */
internal fun apiKey(v: String) = if (v == "vulkan" || v == "opengl") v else "auto"
