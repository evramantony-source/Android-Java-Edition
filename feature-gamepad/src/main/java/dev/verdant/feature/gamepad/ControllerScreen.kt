package dev.verdant.feature.gamepad

import android.content.Context
import android.hardware.input.InputManager
import android.view.InputDevice
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.ui.components.ChoiceRow
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.SettingRow
import dev.verdant.ui.components.SliderRow
import dev.verdant.ui.components.SwitchRow
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.graphics.Color

@HiltViewModel
class ControllerViewModel @Inject constructor(paths: LauncherPaths) : ViewModel() {
    private val store = PadProfileStore.inControls(paths.controls)
    private val _settings = MutableStateFlow(store.load())
    val settings = _settings.asStateFlow()

    fun update(f: (PadSettings) -> PadSettings) {
        val n = f(_settings.value)
        _settings.value = n
        runCatching { store.save(n) }
    }
}

/** A controller the launcher can see right now. */
private data class Connected(val name: String, val family: PadFamily)

private fun connected(context: Context): List<Connected> = runCatching {
    InputDevice.getDeviceIds().toList().mapNotNull { id ->
        InputDevice.getDevice(id)?.takeIf { PadSession.isController(it) }?.let { Connected(it.name ?: "Controller", PadDetect.family(it.vendorId, it.name)) }
    }
}.getOrDefault(emptyList())

/** Settings → Controller: presets, profiles, remapping and stick settings. */
@Composable
fun ControllerScreen(onBack: () -> Unit, vm: ControllerViewModel = hiltViewModel()) {
    val s by vm.settings.collectAsState()
    var editing by remember { mutableStateOf<String?>(null) }
    val edit = s.byId(editing)
    if (edit != null) {
        BackHandler { editing = null }
        ProfileEditor(edit, { p -> vm.update { it.withProfile(p) } }, onBack = { editing = null })
        return
    }
    val context = LocalContext.current
    var pads by remember { mutableStateOf(connected(context)) }
    DisposableEffect(Unit) {
        val im = context.getSystemService(InputManager::class.java)
        val l = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) { pads = connected(context) }
            override fun onInputDeviceRemoved(id: Int) { pads = connected(context) }
            override fun onInputDeviceChanged(id: Int) { pads = connected(context) }
        }
        runCatching { im?.registerInputDeviceListener(l, null) }
        onDispose { runCatching { im?.unregisterInputDeviceListener(l) } }
    }
    var copying by remember { mutableStateOf<PadProfile?>(null) }
    val copyName = stringResource(R.string.gp_copy_name)

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.gp_back)) }
            Text(stringResource(R.string.gp_title), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        Card {
            if (pads.isEmpty()) SettingRow(stringResource(R.string.gp_none_connected), stringResource(R.string.gp_none_connected_sum), leading = Icons.Gamepad)
            pads.forEach { p ->
                val profile = s.resolve(null, p.family)
                SettingRow(p.name, stringResource(R.string.gp_detected, familyName(p.family), profile.name), leading = Icons.Gamepad)
            }
        }
        Card {
            SwitchRow(stringResource(R.string.gp_hide_touch), s.hideTouchControls, { on -> vm.update { it.copy(hideTouchControls = on) } }, stringResource(R.string.gp_hide_touch_sum))
            SwitchRow(stringResource(R.string.gp_prompts), s.showPrompts, { on -> vm.update { it.copy(showPrompts = on) } }, stringResource(R.string.gp_prompts_sum))
        }
        SectionTitle(stringResource(R.string.gp_defaults))
        Card {
            PadFamily.entries.forEach { f ->
                ChoiceRow(familyName(f), s.familyDefaults[f] ?: PadPresets.forFamily(f).id, s.all.map { it.id to it.name }, { id ->
                    vm.update { it.copy(familyDefaults = it.familyDefaults + (f to id)) }
                })
            }
        }
        Text(stringResource(R.string.gp_per_instance), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        SectionTitle(stringResource(R.string.gp_profiles))
        Card {
            s.all.forEach { p ->
                SettingRow(
                    p.name,
                    if (p.builtIn) stringResource(R.string.gp_builtin, familyName(p.family)) else familyName(p.family),
                    onClick = { editing = p.id },
                    leading = Icons.Gamepad,
                ) {
                    Row {
                        IconButton(onClick = { copying = p }) { Icon(Icons.Copy, stringResource(R.string.gp_duplicate)) }
                        if (!p.builtIn) IconButton(onClick = { vm.update { it.without(p.id) } }) { Icon(Icons.Delete, stringResource(R.string.gp_delete)) }
                    }
                }
            }
        }
    }
    copying?.let { p ->
        NameDialog(copyName.format(p.name), onDone = { name ->
            val n = PadSettings.copyOf(p, name)
            vm.update { it.withProfile(n) }
            copying = null
            editing = n.id
        }, onDismiss = { copying = null })
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) = VerdantCard(Modifier.fillMaxWidth().padding(vertical = 6.dp)) { Column { content() } }

@Composable
private fun NameDialog(initial: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.gp_name)) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onDone(name.trim().ifBlank { initial }) }) { Text(stringResource(R.string.gp_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.gp_cancel)) } },
    )
}

/**
 * One profile: what each button does in game and in menus, and the stick settings. Built-in
 * presets are shown read-only. Pressing a button on a connected controller selects its row.
 */
@Composable
private fun ProfileEditor(p: PadProfile, save: (PadProfile) -> Unit, onBack: () -> Unit) {
    var tab by remember { mutableIntStateOf(0) }
    var picking by remember { mutableStateOf<PadButton?>(null) }
    var pressed by remember { mutableStateOf<PadButton?>(null) }
    var renaming by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val inGame = tab == 0
    val map = if (inGame) p.game else p.menu
    Column(
        Modifier.fillMaxSize().focusRequester(focus).focusable().onPreviewKeyEvent { e ->
            val b = PadButton.of(p.swapped(e.nativeKeyEvent.keyCode)) ?: return@onPreviewKeyEvent false
            if (e.type == KeyEventType.KeyDown) pressed = b
            true
        }.verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.gp_back)) }
            Text(p.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (!p.builtIn) IconButton(onClick = { renaming = true }) { Icon(Icons.Edit, stringResource(R.string.gp_rename)) }
        }
        if (p.builtIn) Text(stringResource(R.string.gp_builtin_readonly), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(stringResource(R.string.gp_press_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(vertical = 4.dp))
        if (!p.builtIn) Card {
            ChoiceRow(stringResource(R.string.gp_icons), p.family, PadFamily.entries.map { it to familyName(it) }, { f -> save(p.copy(family = f)) })
        }
        SecondaryTabRow(selectedTabIndex = tab) {
            Tab(tab == 0, { tab = 0 }, text = { Text(stringResource(R.string.gp_in_game)) })
            Tab(tab == 1, { tab = 1 }, text = { Text(stringResource(R.string.gp_in_menus)) })
        }
        Card {
            PadButton.entries.forEach { b ->
                val c = map[b] ?: PadCommand.NONE
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (pressed == b) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else Color.Transparent)
                        .clickable(enabled = !p.builtIn) { picking = b }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PadGlyph(b, p.family)
                    Spacer(Modifier.width(14.dp))
                    Text(commandName(c), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f),
                        color = if (c == PadCommand.NONE) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
                }
            }
        }
        SectionTitle(stringResource(R.string.gp_sticks))
        Card {
            SliderRow(stringResource(R.string.gp_dead_zone), p.deadZone, 0..300, { v -> if (!p.builtIn) save(p.copy(deadZone = v)) }, step = 10, format = { "${it / 10}%" }, summary = stringResource(R.string.gp_dead_zone_sum))
            SliderRow(stringResource(R.string.gp_camera), p.cameraSensitivity, 10..300, { v -> if (!p.builtIn) save(p.copy(cameraSensitivity = v)) }, step = 10, format = { "$it%" })
            SliderRow(stringResource(R.string.gp_cursor), p.cursorSensitivity, 10..300, { v -> if (!p.builtIn) save(p.copy(cursorSensitivity = v)) }, step = 10, format = { "$it%" })
            SwitchRow(stringResource(R.string.gp_invert_y), p.invertY, { on -> save(p.copy(invertY = on)) }, enabled = !p.builtIn)
            SwitchRow(stringResource(R.string.gp_swap), p.swapFaceButtons, { on -> save(p.copy(swapFaceButtons = on)) }, stringResource(R.string.gp_swap_sum), enabled = !p.builtIn)
        }
    }
    picking?.let { b ->
        val options = if (inGame) PadCommand.forGame else PadCommand.forMenu
        AlertDialog(
            onDismissRequest = { picking = null },
            title = { Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) { PadGlyph(b, p.family); Text(stringResource(if (inGame) R.string.gp_in_game else R.string.gp_in_menus)) } },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(options) { c ->
                        Text(commandName(c), Modifier.fillMaxWidth().clickable {
                            save(if (inGame) p.copy(game = p.game + (b to c)) else p.copy(menu = p.menu + (b to c)))
                            picking = null
                        }.padding(vertical = 12.dp), fontWeight = if (map[b] == c) FontWeight.Bold else FontWeight.Normal)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picking = null }) { Text(stringResource(R.string.gp_cancel)) } },
        )
    }
    if (renaming) NameDialog(p.name, onDone = { n -> save(p.copy(name = n)); renaming = false }, onDismiss = { renaming = false })
}
