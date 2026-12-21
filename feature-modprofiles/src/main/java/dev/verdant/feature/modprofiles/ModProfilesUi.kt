package dev.verdant.feature.modprofiles

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** One instance's profiles for the UI; every file operation runs on Dispatchers.IO. */
class ModProfilesState(private val gameDir: File, private val scope: CoroutineScope) {
    private val store = ModProfiles(gameDir)
    var file by mutableStateOf(ProfileFile())
        private set
    var busy by mutableStateOf(false)
        private set
    var result by mutableStateOf<Pair<String, SwitchResult>?>(null)
    var error by mutableStateOf<String?>(null)

    val active get() = file.profiles.firstOrNull { it.id == file.active }

    /**
     * Loads the profiles. The first time an instance with mods is opened, the starters are made,
     * plus "My setup" holding the folder as it is, which becomes the active profile.
     */
    fun refresh(myName: String) = io {
        var f = store.load()
        if (!f.startersMade && f.profiles.isEmpty()) {
            val starters = Starters.generate(gameDir)
            if (starters.isNotEmpty()) {
                val mine = store.capture(name = myName)
                f = ProfileFile(listOf(mine) + starters, active = mine.id, startersMade = true)
                store.save(f)
            }
        }
        f
    }

    fun switchTo(p: ModProfile, onDone: () -> Unit = {}) = io {
        val r = store.switchTo(p.id)
        withContext(Dispatchers.Main) { result = p.name to r; onDone() }
        store.load()
    }

    fun saveCurrentAs(name: String) = io {
        val p = store.capture(name = name)
        val f = store.load()
        store.save(f.copy(profiles = f.profiles + p, active = p.id))
        store.load()
    }

    fun updateFromCurrent(p: ModProfile) = edit { f -> f.copy(profiles = f.profiles.map { if (it.id == p.id) store.capture(p.id, p.name, p.starter) else it }) }

    fun rename(p: ModProfile, name: String) = edit { f -> f.copy(profiles = f.profiles.map { if (it.id == p.id) it.copy(name = name) else it }) }

    fun delete(p: ModProfile) = edit { f -> f.copy(profiles = f.profiles.filter { it.id != p.id }, active = f.active.takeIf { it != p.id }) }

    /** Makes the starters again from what is installed now, replacing earlier ones. */
    fun recreateStarters() = edit { f -> f.copy(profiles = f.profiles.filter { it.starter == null } + Starters.generate(gameDir), startersMade = true) }

    private fun edit(change: (ProfileFile) -> ProfileFile) = io { val n = change(store.load()); store.save(n); n }

    private fun io(block: suspend () -> ProfileFile) {
        if (busy) return
        busy = true
        scope.launch {
            runCatching { withContext(Dispatchers.IO) { block() } }
                .onSuccess { file = it }
                .onFailure { error = it.message ?: it.toString() }
            busy = false
        }
    }
}

@Composable
fun rememberModProfiles(gameDir: File): ModProfilesState {
    val scope = rememberCoroutineScope()
    val my = stringResource(R.string.mp_my_setup)
    val s = remember(gameDir) { ModProfilesState(gameDir, scope) }
    LaunchedEffect(gameDir) { s.refresh(my) }
    return s
}

/** The starter profiles' names in the app's language; profiles the player named keep their name. */
@Composable
fun profileName(p: ModProfile): String = when {
    p.starter == Starters.PERFORMANCE && p.name == "Performance" -> stringResource(R.string.mp_performance)
    p.starter == Starters.SHADERS && p.name == "Shaders" -> stringResource(R.string.mp_shaders)
    p.starter == Starters.ALL && p.name == "All mods" -> stringResource(R.string.mp_all)
    else -> p.name
}

/** Instance page, Content tab: the active profile and a button to change it. */
@Composable
fun ModProfilesBar(state: ModProfilesState, running: Boolean, onChanged: () -> Unit) {
    if (state.file.profiles.isEmpty() && !state.file.startersMade) return
    var open by remember { mutableStateOf(false) }
    VerdantCard(Modifier.fillMaxWidth(), onClick = { open = true }) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Tune, null, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.mp_title), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(state.active?.let { profileName(it) } ?: stringResource(R.string.mp_none_active), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Text(stringResource(R.string.mp_change), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
        }
    }
    if (open) ModProfilesDialog(state, running, onChanged) { open = false }
    ResultMessage(state)
}

/** The Play button's long-press menu: switch profile in one tap, or open the manager. */
@Composable
fun ModProfileMenu(state: ModProfilesState, expanded: Boolean, running: Boolean, onDismiss: () -> Unit, onChanged: () -> Unit) {
    var manage by remember { mutableStateOf(false) }
    DropdownMenu(expanded, onDismiss) {
        Text(stringResource(R.string.mp_title), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        if (running) Text(stringResource(R.string.mp_close_game), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(horizontal = 16.dp))
        if (state.file.profiles.isEmpty()) Text(stringResource(R.string.mp_empty_short), style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        state.file.profiles.forEach { p ->
            DropdownMenuItem(
                text = { Text(profileName(p)) },
                onClick = { onDismiss(); if (p.id != state.file.active) state.switchTo(p, onChanged) },
                enabled = !running && !state.busy,
                leadingIcon = { RadioButton(p.id == state.file.active, onClick = null) },
            )
        }
        HorizontalDivider()
        DropdownMenuItem({ Text(stringResource(R.string.mp_manage)) }, { onDismiss(); manage = true }, leadingIcon = { Icon(Icons.Tune, null) })
    }
    if (manage) ModProfilesDialog(state, running, onChanged) { manage = false }
    ResultMessage(state)
}

@Composable
private fun ResultMessage(state: ModProfilesState) {
    state.result?.let { (name, r) ->
        AlertDialog(
            onDismissRequest = { state.result = null },
            title = { Text(stringResource(R.string.mp_switched, name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(stringResource(R.string.mp_counts, r.turnedOn, r.turnedOff))
                    if (r.notInProfile.isNotEmpty()) Text(pluralStringResource(R.plurals.mp_new_files, r.notInProfile.size, r.notInProfile.size, r.notInProfile.take(5).joinToString()))
                    if (r.missing.isNotEmpty()) Text(pluralStringResource(R.plurals.mp_missing_files, r.missing.size, r.missing.size, r.missing.take(5).joinToString()))
                    if (r.failed.isNotEmpty()) Text(stringResource(R.string.mp_failed, r.failed.joinToString()), color = MaterialTheme.colorScheme.error)
                }
            },
            confirmButton = { TextButton(onClick = { state.result = null }) { Text(stringResource(R.string.mp_ok)) } },
        )
    }
    state.error?.let { e ->
        AlertDialog(onDismissRequest = { state.error = null }, title = { Text(stringResource(R.string.mp_error)) }, text = { Text(e) },
            confirmButton = { TextButton(onClick = { state.error = null }) { Text(stringResource(R.string.mp_ok)) } })
    }
}

/** All profiles: switch, save the current setup, update, rename, delete, remake the starters. */
@Composable
fun ModProfilesDialog(state: ModProfilesState, running: Boolean, onChanged: () -> Unit, onDismiss: () -> Unit) {
    var naming by remember { mutableStateOf<Pair<String, (String) -> Unit>?>(null) }
    var deleting by remember { mutableStateOf<ModProfile?>(null) }
    val newName = stringResource(R.string.mp_new_name)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.mp_title)) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.mp_explain), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (running) Text(stringResource(R.string.mp_close_game), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 6.dp))
                if (state.file.profiles.isEmpty()) Text(stringResource(R.string.mp_empty), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(vertical = 12.dp))
                if (state.file.profiles.none { it.starter == Starters.SHADERS } && state.file.profiles.any { it.starter != null })
                    Text(stringResource(R.string.mp_no_shaders_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
                state.file.profiles.forEach { p ->
                    var menu by remember { mutableStateOf(false) }
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !running && !state.busy && p.id != state.file.active) { state.switchTo(p, onChanged) }.padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(p.id == state.file.active, onClick = null, enabled = !running)
                        Column(Modifier.weight(1f).padding(start = 8.dp)) {
                            Text(profileName(p), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.mp_summary, p.enabledMods, p.mods.size, p.resourcePacks.count { it.value },
                                if (p.shaders?.enabled == true) p.shaders.pack ?: "✓" else "–"),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(Icons.More, stringResource(R.string.mp_more), Modifier.size(20.dp)) }
                            DropdownMenu(menu, { menu = false }) {
                                DropdownMenuItem({ Text(stringResource(R.string.mp_update)) }, { menu = false; state.updateFromCurrent(p) }, enabled = !running)
                                DropdownMenuItem({ Text(stringResource(R.string.mp_rename)) }, { menu = false; naming = p.name to { n -> state.rename(p, n) } })
                                DropdownMenuItem({ Text(stringResource(R.string.mp_delete)) }, { menu = false; deleting = p })
                            }
                        }
                    }
                }
                Spacer(Modifier.size(8.dp))
                OutlinedButton(onClick = { naming = newName to { n -> state.saveCurrentAs(n) } }, enabled = !running, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.mp_save_current))
                }
                TextButton(onClick = { state.recreateStarters() }, enabled = !running, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.mp_recreate)) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.mp_close)) } },
    )
    naming?.let { (initial, done) ->
        var text by remember(initial) { mutableStateOf(initial) }
        AlertDialog(
            onDismissRequest = { naming = null },
            title = { Text(stringResource(R.string.mp_name)) },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { done(text.trim().ifBlank { initial }); naming = null }) { Text(stringResource(R.string.mp_ok)) } },
            dismissButton = { TextButton(onClick = { naming = null }) { Text(stringResource(R.string.mp_cancel)) } },
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.mp_delete_q, profileName(p))) },
            text = { Text(stringResource(R.string.mp_delete_note)) },
            confirmButton = { TextButton(onClick = { state.delete(p); deleting = null }) { Text(stringResource(R.string.mp_delete)) } },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.mp_cancel)) } },
        )
    }
}
