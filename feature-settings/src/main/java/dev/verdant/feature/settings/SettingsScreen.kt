package dev.verdant.feature.settings

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.net.DownloadSource
import dev.verdant.core.settings.ThemeSetting
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.SettingRow
import dev.verdant.ui.components.SliderRow
import dev.verdant.ui.components.SwitchRow
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.components.fileSize
import dev.verdant.ui.theme.Accent
import dev.verdant.ui.util.AppLocale
import dev.verdant.ui.util.Folders
import dev.verdant.ui.util.Share
import dev.verdant.core.settings.Feature
import dev.verdant.ui.util.DeviceInfo
import dev.verdant.ui.util.findActivity

private enum class Section(val title: Int, val summary: Int, val icon: ImageVector) {
    APPEARANCE(R.string.s_appearance, R.string.s_appearance_sum, Icons.Palette),
    GAME(R.string.s_game, R.string.s_game_sum, Icons.Game),
    CONTROLS(R.string.s_controls, R.string.s_controls_sum, Icons.Touch),
    CONTROLLER(R.string.s_controller, R.string.s_controller_sum, Icons.Gamepad),
    SYNC(R.string.s_sync, R.string.s_sync_sum, Icons.Backup),
    JAVA(R.string.s_java, R.string.s_java_sum, Icons.Memory),
    DOWNLOADS(R.string.s_downloads, R.string.s_downloads_sum, Icons.Download),
    CURSEFORGE(R.string.s_curseforge, R.string.s_curseforge_sum, Icons.Browse),
    DIAGNOSTICS(R.string.s_diagnostics, R.string.s_diagnostics_sum, Icons.Bug),
    FEATURES(R.string.s_features, R.string.s_features_sum, Icons.Tune),
    ABOUT(R.string.s_about, R.string.s_about_sum, Icons.Info),
}

/**
 * Global settings (Modrinth's settings modal as pages). [about] renders the About page and
 * [controls] the Controls page (both live in other modules);
 * [onEngineTest] opens the Phase 1 engine test screen (developer option).
 */
@Composable
fun SettingsScreen(
    about: @Composable (onBack: () -> Unit) -> Unit,
    controls: @Composable (onBack: () -> Unit) -> Unit,
    controller: @Composable (onBack: () -> Unit) -> Unit,
    sync: @Composable (onBack: () -> Unit) -> Unit = { },
    onEngineTest: () -> Unit,
    vm: SettingsViewModel = hiltViewModel(),
) {
    var section by rememberSaveable { mutableStateOf<Section?>(null) }
    BackHandler(section != null) { section = null }
    val s = section
    if (s == Section.ABOUT) { about { section = null }; return }
    if (s == Section.CONTROLS) { controls { section = null }; return }
    if (s == Section.CONTROLLER) { controller { section = null }; return }
    if (s == Section.SYNC) { sync { section = null }; return }
    if (s == Section.CURSEFORGE) { CurseForgeScreen(onBack = { section = null }); return }
    val launcher by vm.settings.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        if (s == null) {
            SectionTitle(stringResource(R.string.settings))
            VerdantCard(Modifier.fillMaxWidth()) {
                Column { Section.entries.filter { (it != Section.CONTROLLER || Feature.enabled(launcher, Feature.CONTROLLER_PRESETS)) && (it != Section.SYNC || Feature.enabled(launcher, Feature.BACKUP_SYNC)) }.forEach { e -> SettingRow(stringResource(e.title), stringResource(e.summary), onClick = { section = e }, leading = e.icon) } }
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { section = null }) { Icon(Icons.Back, stringResource(R.string.back)) }
                Text(stringResource(s.title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            }
            when (s) {
                Section.APPEARANCE -> Appearance(vm)
                Section.GAME -> GameDefaults(vm)
                Section.JAVA -> JavaRuntimes(vm)
                Section.DOWNLOADS -> Downloads(vm)
                Section.DIAGNOSTICS -> Diagnostics(vm, onEngineTest)
                Section.FEATURES -> Features(vm)
                Section.ABOUT, Section.CONTROLS, Section.CONTROLLER, Section.SYNC, Section.CURSEFORGE -> Unit
            }
        }
    }
}

/** One switch per optional feature; none of them is needed to launch the game. */
@Composable
private fun Features(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    Text(stringResource(R.string.features_intro), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 8.dp))
    Card {
        FEATURE_LABELS.forEach { (f, title, summary) ->
            SwitchRow(stringResource(title), Feature.enabled(s, f), { on ->
                vm.update { it.copy(disabledFeatures = if (on) it.disabledFeatures - f.id else it.disabledFeatures + f.id) }
            }, summary = stringResource(summary))
        }
    }
}

private val FEATURE_LABELS = listOf(
    Triple(Feature.SKINS, R.string.f_skins, R.string.f_skins_sum),
    Triple(Feature.CONTROLLER_PRESETS, R.string.f_controller, R.string.f_controller_sum),
    Triple(Feature.MOD_PROFILES, R.string.f_mod_profiles, R.string.f_mod_profiles_sum),
    Triple(Feature.MOD_ADVICE, R.string.f_mod_advice, R.string.f_mod_advice_sum),
    Triple(Feature.BACKUP_SYNC, R.string.f_sync, R.string.f_sync_sum),
    Triple(Feature.LOCAL_SERVER, R.string.f_server, R.string.f_server_sum),
    Triple(Feature.SKIN_SEARCH, R.string.f_skin_search, R.string.f_skin_search_sum),
    Triple(Feature.CAPES, R.string.f_capes, R.string.f_capes_sum),
    Triple(Feature.RESOURCE_PACKS, R.string.f_packs, R.string.f_packs_sum),
    Triple(Feature.WORLDS, R.string.f_worlds, R.string.f_worlds_sum),
    Triple(Feature.SERVERS, R.string.f_servers, R.string.f_servers_sum),
    Triple(Feature.SCREENSHOTS, R.string.f_screenshots, R.string.f_screenshots_sum),
    Triple(Feature.STATS, R.string.f_stats, R.string.f_stats_sum),
    Triple(Feature.NEWS, R.string.f_news, R.string.f_news_sum),
    Triple(Feature.WIDGETS, R.string.f_widgets, R.string.f_widgets_sum),
    Triple(Feature.SEEDS, R.string.f_seeds, R.string.f_seeds_sum),
    Triple(Feature.QUICK_SETTINGS, R.string.f_quick_settings, R.string.f_quick_settings_sum),
)

@Composable
private fun Card(content: @Composable () -> Unit) = VerdantCard(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { Column { content() } }

@Composable
private fun Appearance(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Card {
        ChoiceRow(stringResource(R.string.theme), s.theme, listOf(
            ThemeSetting.DARK to stringResource(R.string.theme_dark), ThemeSetting.LIGHT to stringResource(R.string.theme_light), ThemeSetting.SYSTEM to stringResource(R.string.theme_system),
        ), { v -> vm.update { it.copy(theme = v) } })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            SwitchRow(stringResource(R.string.dynamic_color), s.dynamicColor, { v -> vm.update { it.copy(dynamicColor = v) } }, summary = stringResource(R.string.dynamic_color_sum))
        if (!s.dynamicColor) AccentRow(s.accent) { v -> vm.update { it.copy(accent = v) } }
        val system = stringResource(R.string.follow_system)
        ChoiceRow(stringResource(R.string.language), AppLocale.get(context), AppLocale.supported.map { (tag, name) -> tag to (name ?: system) }, { tag ->
            vm.setLanguage(tag); context.findActivity()?.recreate()
        })
        SwitchRow(stringResource(R.string.launcher_fullscreen), s.launcherFullscreen, { v -> vm.update { it.copy(launcherFullscreen = v) } }, summary = stringResource(R.string.launcher_fullscreen_sum))
    }
    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let(vm::setBackground) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    ui.message?.let { ErrorCard(it, null, onDismiss = vm::clearMessage) }
    SectionTitle(stringResource(R.string.background))
    Card {
        SettingRow(stringResource(R.string.background_image), stringResource(if (s.backgroundImage != null) R.string.background_set else R.string.background_none),
            onClick = { pickImage.launch("image/*") }, leading = Icons.Palette) {
            if (s.backgroundImage != null) TextButton(onClick = vm::clearBackground) { Text(stringResource(R.string.remove)) }
        }
        if (s.backgroundImage != null) {
            SliderRow(stringResource(R.string.background_opacity), s.backgroundOpacity, 5..100, { v -> vm.update { it.copy(backgroundOpacity = v) } }, step = 5, format = { "$it%" })
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
                SliderRow(stringResource(R.string.background_blur), s.backgroundBlur, 0..25, { v -> vm.update { it.copy(backgroundBlur = v) } }, format = { "$it dp" })
        }
    }
}

@Composable
private fun AccentRow(selected: String, onSelect: (String) -> Unit) {
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(stringResource(R.string.accent_colour), style = MaterialTheme.typography.bodyLarge)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Accent.entries.forEach { a ->
                val on = a == Accent.of(selected)
                Box(
                    Modifier.size(36.dp).clip(CircleShape).background(if (dark) a.dark else a.light)
                        .border(if (on) 3.dp else 0.dp, MaterialTheme.colorScheme.onSurface, CircleShape)
                        .clickable(onClickLabel = a.key) { onSelect(a.key) },
                    contentAlignment = Alignment.Center,
                ) { if (on) Icon(Icons.Check, null, tint = if (dark) Color.Black else Color.White, modifier = Modifier.size(18.dp)) }
            }
        }
    }
}

@Composable
private fun GameDefaults(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    val g = s.game
    val context = LocalContext.current
    val maxRam = remember { DeviceInfo.maxGameRamMb(context) }
    var editing by remember { mutableStateOf<Pair<Int, String>?>(null) }
    val auto = stringResource(R.string.automatic)
    Text(stringResource(R.string.game_defaults_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Card {
        SliderRow(stringResource(R.string.memory), g.ramMb.coerceIn(512, maxRam), 512..maxRam, { v -> vm.game { it.copy(ramMb = v) } }, step = 128, format = { "$it MB" },
            summary = stringResource(R.string.memory_sum, DeviceInfo.totalRamMb(context)))
        SwitchRow(stringResource(R.string.auto_java), g.autoPickJava, { v -> vm.game { it.copy(autoPickJava = v) } }, summary = stringResource(R.string.auto_java_sum))
        if (!g.autoPickJava) ChoiceRow(stringResource(R.string.java_runtime), g.javaRuntime, ui.runtimes.filter { it.compatible }.map { it.name to "${it.name} (Java ${it.javaVersion})" },
            { v -> vm.game { it.copy(javaRuntime = v) } })
        SettingRow(stringResource(R.string.jvm_args), g.jvmArgs.ifBlank { "—" }, onClick = { editing = R.string.jvm_args to g.jvmArgs })
    }
    Card {
        ChoiceRow(stringResource(R.string.renderer), g.renderer, listOf("" to auto) + ui.renderers.map { it.id to it.name }, { v -> vm.game { it.copy(renderer = v) } },
            summary = (ui.renderers.firstOrNull { it.id == g.renderer }?.name ?: auto) + " · " + stringResource(R.string.renderer_sum))
        ChoiceRow(stringResource(R.string.graphics_api), if (g.graphicsApi == "vulkan" || g.graphicsApi == "opengl") g.graphicsApi else "auto", listOf(
            "auto" to stringResource(R.string.api_auto), "vulkan" to stringResource(R.string.api_vulkan), "opengl" to stringResource(R.string.api_opengl),
        ), { v -> vm.game { it.copy(graphicsApi = v) } }, summary = stringResource(R.string.graphics_api_sum))
        SettingRow(stringResource(R.string.graphics_compat), stringResource(R.string.graphics_compat_sum), onClick = vm::checkGraphics)
        SwitchRow(stringResource(R.string.custom_resolution), g.customResolution, { v ->
            val m = context.resources.displayMetrics
            vm.game {
                if (!v || it.customWidth > 0) it.copy(customResolution = v)
                else it.copy(customResolution = true, customWidth = maxOf(m.widthPixels, m.heightPixels), customHeight = minOf(m.widthPixels, m.heightPixels))
            }
        }, summary = stringResource(R.string.custom_resolution_sum))
        if (g.customResolution) SettingRow(stringResource(R.string.custom_resolution_size), "${g.customWidth} × ${g.customHeight}",
            onClick = { editing = R.string.custom_resolution_size to "${g.customWidth}x${g.customHeight}" })
        else SliderRow(stringResource(R.string.resolution), g.resolutionScale, 25..100, { v -> vm.game { it.copy(resolutionScale = v) } }, step = 5, format = { "$it%" })
        SwitchRow(stringResource(R.string.max_refresh_rate), g.maxRefreshRate, { v -> vm.game { it.copy(maxRefreshRate = v) } }, summary = stringResource(R.string.max_refresh_rate_sum))
        SettingRow(stringResource(R.string.auto_tune), stringResource(R.string.auto_tune_sum), onClick = vm::probeTuning)
    }
    val graphics by vm.graphics.collectAsStateWithLifecycle()
    graphics?.let { r -> GraphicsCompatDialog(r, onDismiss = vm::closeGraphics) }
    val tuning by vm.tuning.collectAsStateWithLifecycle()
    tuning?.let { t ->
        AlertDialog(
            onDismissRequest = vm::closeTuning,
            title = { Text(stringResource(R.string.auto_tune_title, stringResource(when (t.tier) {
                dev.verdant.core.device.Tuning.Tier.HIGH -> R.string.tier_high
                dev.verdant.core.device.Tuning.Tier.MID -> R.string.tier_mid
                dev.verdant.core.device.Tuning.Tier.LOW -> R.string.tier_low
            }))) },
            text = {
                Column(verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.auto_tune_values, t.ramMb, t.resolutionScale), fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold)
                    t.reasons.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = vm::applyTuning) { Text(stringResource(R.string.apply)) } },
            dismissButton = { TextButton(onClick = vm::closeTuning) { Text(stringResource(R.string.cancel)) } },
        )
    }
    SectionTitle(stringResource(R.string.renderer_advanced))
    Card {
        if (ui.drivers.size > 1) ChoiceRow(stringResource(R.string.vulkan_driver), g.vulkanDriver, ui.drivers.map { it.id to it.name },
            { v -> vm.game { it.copy(vulkanDriver = v) } }, summary = stringResource(R.string.vulkan_driver_sum))
        SwitchRow(stringResource(R.string.zink_system_driver), g.zinkPreferSystemDriver, { v -> vm.game { it.copy(zinkPreferSystemDriver = v) } }, summary = stringResource(R.string.zink_system_driver_sum))
        ChoiceRow(stringResource(R.string.sfpew), when (g.sfpewLayer) { null -> "auto"; true -> "on"; false -> "off" }, listOf(
            "auto" to auto, "on" to stringResource(R.string.on), "off" to stringResource(R.string.off),
        ), { v -> vm.game { it.copy(sfpewLayer = when (v) { "on" -> true; "off" -> false; else -> null }) } }, summary = stringResource(R.string.sfpew_sum))
        SwitchRow(stringResource(R.string.dump_shaders), g.dumpShaders, { v -> vm.game { it.copy(dumpShaders = v) } }, summary = stringResource(R.string.dump_shaders_sum))
        SwitchRow(stringResource(R.string.sustained_performance), g.sustainedPerformance, { v -> vm.game { it.copy(sustainedPerformance = v) } }, summary = stringResource(R.string.sustained_performance_sum))
    }
    SectionTitle(stringResource(R.string.plugins))
    Card {
        if (ui.plugins.isEmpty()) SettingRow(stringResource(R.string.plugins_none), stringResource(R.string.plugins_sum))
        ui.plugins.forEach { p ->
            val kind = stringResource(when (p.kind) {
                "RENDERER" -> R.string.plugin_renderer; "DRIVER" -> R.string.plugin_driver
                "NATIVE_LIBRARY" -> R.string.plugin_native; else -> R.string.plugin_ffmpeg
            })
            val summary = listOf(kind, p.description, p.version).filter { it.isNotBlank() }.joinToString(" · ")
            if (p.kind == "NATIVE_LIBRARY") SwitchRow(p.appName, p.packageName !in g.disabledNativePlugins, { v -> vm.setNativePluginEnabled(p.packageName, v) }, summary = summary)
            else SettingRow(p.appName, summary)
        }
        SettingRow(stringResource(R.string.plugins_rescan), onClick = { vm.refresh(rescanPlugins = true) })
    }
    Card {
        SwitchRow(stringResource(R.string.isolation), g.versionIsolation, { v -> vm.game { it.copy(versionIsolation = v) } }, summary = stringResource(R.string.isolation_sum))
        SwitchRow(stringResource(R.string.skip_integrity), g.skipIntegrityCheck, { v -> vm.game { it.copy(skipIntegrityCheck = v) } }, summary = stringResource(R.string.skip_integrity_sum))
        SettingRow(stringResource(R.string.custom_info), g.customInfo.ifBlank { "—" } + "\n" + stringResource(R.string.custom_info_sum), onClick = { editing = R.string.custom_info to g.customInfo })
    }
    editing?.let { (title, value) ->
        var text by remember(title) { mutableStateOf(value) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(title)) },
            text = { OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = {
                when (title) {
                    R.string.jvm_args -> vm.game { it.copy(jvmArgs = text) }
                    R.string.custom_resolution_size -> parseResolution(text)?.let { (w, h) -> vm.game { it.copy(customWidth = w, customHeight = h) } }
                    else -> vm.game { it.copy(customInfo = text) }
                }
                editing = null
            }) { Text(stringResource(R.string.save)) } },
            dismissButton = { TextButton(onClick = { editing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun JavaRuntimes(vm: SettingsViewModel) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    var deleting by remember { mutableStateOf<String?>(null) }
    val importing = stringResource(R.string.importing_runtime)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let { vm.importRuntime(it, importing) } }
    Text(stringResource(R.string.java_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    ui.message?.let { ErrorCard(it, null, onDismiss = vm::clearMessage) }
    ui.busy?.let { Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp)); Text(it) } }
    Card {
        if (ui.runtimes.isEmpty()) SettingRow(stringResource(R.string.no_runtimes), stringResource(R.string.no_runtimes_sum))
        ui.runtimes.forEach { r ->
            SettingRow(
                r.name, listOfNotNull("Java ${r.javaVersion}", r.versionString, r.arch, if (r.bundled) stringResource(R.string.bundled) else null,
                    if (!r.compatible) stringResource(R.string.incompatible) else null).joinToString(" · "),
                leading = Icons.Memory,
            ) { IconButton(onClick = { deleting = r.name }) { Icon(Icons.Delete, stringResource(R.string.delete)) } }
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = 8.dp)) {
        OutlinedButton(onClick = { pick.launch(arrayOf("*/*")) }, enabled = ui.busy == null) { Icon(Icons.Upload, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.import_runtime)) }
    }
    SectionTitle(stringResource(R.string.bundled_runtimes))
    Card {
        listOf(8, 17, 21, 25).forEach { major ->
            val installed = ui.runtimes.any { it.bundled && it.javaVersion == major }
            val title = stringResource(R.string.installing_java, major)
            SettingRow("Java $major", stringResource(if (installed) R.string.installed else R.string.not_unpacked)) {
                TextButton(onClick = { vm.installBundled(major, title) }) { Text(stringResource(if (installed) R.string.reinstall else R.string.unpack)) }
            }
        }
    }
    deleting?.let { name ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.delete_runtime, name)) },
            text = { Text(stringResource(R.string.delete_runtime_sum)) },
            confirmButton = { TextButton(onClick = { vm.deleteRuntime(name); deleting = null }) { Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun Downloads(vm: SettingsViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    var restartNote by remember { mutableStateOf(false) }
    Card {
        ChoiceRow(stringResource(R.string.download_source), s.downloadSource, listOf(
            DownloadSource.OFFICIAL to stringResource(R.string.source_official),
            DownloadSource.OFFICIAL_THEN_BMCLAPI to stringResource(R.string.source_official_mirror),
            DownloadSource.BMCLAPI_THEN_OFFICIAL to stringResource(R.string.source_mirror_official),
        ), { v -> vm.update { it.copy(downloadSource = v) } }, summary = stringResource(R.string.download_source_sum))
        SliderRow(stringResource(R.string.concurrency), s.concurrentDownloads, 1..64, { v -> vm.update { it.copy(concurrentDownloads = v) } })
    }
    SectionTitle(stringResource(R.string.storage))
    Card {
        ui.storage.forEach { o ->
            val selected = (s.storageRoot ?: ui.currentRoot) == o.path || (s.storageRoot == null && ui.currentRoot == o.path)
            SettingRow(
                stringResource(if (o.internalOnly) R.string.storage_private else if (o.removable) R.string.storage_sd else R.string.storage_internal),
                "${o.path}\n${stringResource(R.string.free_space, fileSize(o.freeBytes))}",
                onClick = { if (!selected) { vm.setStorage(o.path); restartNote = true } },
                leading = Icons.Storage,
            ) { if (selected) Icon(Icons.Check, null, tint = MaterialTheme.colorScheme.primary) }
        }
    }
    val context = LocalContext.current
    val copied = stringResource(R.string.path_copied)
    Card { SettingRow(stringResource(R.string.open_folder), ui.currentRoot, onClick = { Folders.open(context, java.io.File(ui.currentRoot), copied) }, leading = Icons.Folder) }
    var cleaning by remember { mutableStateOf(false) }
    Card { SettingRow(stringResource(R.string.clean_assets), stringResource(R.string.clean_assets_sum), onClick = { cleaning = true }, leading = Icons.Delete) }
    if (cleaning) AlertDialog(
        onDismissRequest = { cleaning = false },
        title = { Text(stringResource(R.string.clean_assets)) },
        text = { Text(stringResource(R.string.clean_assets_body)) },
        confirmButton = { TextButton(onClick = { cleaning = false; vm.cleanAssets() }) { Text(stringResource(R.string.clean_assets_go)) } },
        dismissButton = { TextButton(onClick = { cleaning = false }) { Text(stringResource(android.R.string.cancel)) } },
    )
    Text(stringResource(R.string.storage_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (restartNote) AlertDialog(
        onDismissRequest = { restartNote = false },
        title = { Text(stringResource(R.string.restart_needed)) },
        text = { Text(stringResource(R.string.restart_needed_sum)) },
        confirmButton = { TextButton(onClick = { restartNote = false }) { Text(stringResource(android.R.string.ok)) } },
    )
}

@Composable
private fun Diagnostics(vm: SettingsViewModel, onEngineTest: () -> Unit) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val resources = LocalResources.current
    val subject = stringResource(R.string.launcher_logs)
    val empty = stringResource(R.string.no_logs)
    Card {
        SettingRow(stringResource(R.string.launcher_logs), stringResource(R.string.launcher_logs_sum), leading = Icons.Logs,
            onClick = { Share.files(context, vm.launcherLogs().take(3), subject, empty) }) { Icon(Icons.Share, null) }
        SliderRow(stringResource(R.string.log_retention), s.launcherLogRetentionDays, 1..30, { v -> vm.update { it.copy(launcherLogRetentionDays = v) } },
            format = { resources.getQuantityString(R.plurals.days, it, it) })
    }
    Card { SettingRow(stringResource(R.string.engine_test), stringResource(R.string.engine_test_sum), onClick = onEngineTest, leading = Icons.Code) }
}

/** "1920x1080" (or with ×, * or spaces) as a width and height between 2 and 8192; null if it isn't one. */
internal fun parseResolution(text: String): Pair<Int, Int>? {
    val m = Regex("""^\s*(\d{1,5})\s*[x×X*]\s*(\d{1,5})\s*$""").find(text) ?: return null
    val w = m.groupValues[1].toInt(); val h = m.groupValues[2].toInt()
    return if (w in 2..8192 && h in 2..8192) w to h else null
}
