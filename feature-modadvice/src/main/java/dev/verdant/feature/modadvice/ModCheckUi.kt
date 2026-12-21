package dev.verdant.feature.modadvice

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import dev.verdant.core.compat.AndroidMod
import dev.verdant.core.launch.CheckInput
import dev.verdant.core.launch.IssueLevel
import dev.verdant.core.launch.LaunchFix
import dev.verdant.core.launch.LaunchIssue
import dev.verdant.core.launch.ModJar
import dev.verdant.core.launch.PreLaunchChecker
import dev.verdant.core.model.LoaderType
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Every mod problem in one instance, for the instance page; file work runs on Dispatchers.IO. */
class ModCheckState(
    private val gameDir: File,
    private val mcVersion: String,
    private val loader: LoaderType,
    private val android: () -> List<AndroidMod>,
    private val fixer: ModFixer?,
    private val scope: CoroutineScope,
) {
    var issues by mutableStateOf<List<LaunchIssue>>(emptyList())
        private set
    var ignored by mutableStateOf<Set<String>>(emptySet())
        private set
    var busy by mutableStateOf(false)
        private set
    var checked by mutableStateOf(false)
        private set
    /** The last fix's outcome, and a Browse search to offer when it couldn't install. */
    var message by mutableStateOf<String?>(null)
    var search by mutableStateOf<String?>(null)

    fun refresh() = scope.launch {
        val found = withContext(Dispatchers.IO) {
            runCatching {
                val mods = ModScan.scan(gameDir)
                // The always-on checks (other loader, duplicates) plus the advice, as the launch check sees them.
                val jars = mods.filter { it.enabled }.map { ModJar(it.file, it.meta?.id, it.meta?.loader, it.modified) }
                PreLaunchChecker.mods(CheckInput(mcVersion, loader, allocatedRamMb = 0, mods = jars)) +
                    ModAdvisor.check(mcVersion, loader, mods, android())
            }.getOrDefault(emptyList()) to ModScan.ignored(gameDir)
        }
        issues = found.first
        ignored = found.second
        checked = true
    }

    /** Applies a file fix here; others (renderer, Browse search) go to [other]. */
    fun fix(fix: LaunchFix, other: (LaunchFix) -> Unit, done: () -> Unit) = scope.launch {
        val f = fixer
        if (f == null) { other(fix); return@launch }
        busy = true
        val r = runCatching { f.apply(gameDir, mcVersion, loader, fix) }.getOrElse { ModFixer.Result.Search("", it.message ?: it.javaClass.simpleName) }
        busy = false
        when (r) {
            is ModFixer.Result.Done -> { message = r.message; search = null; done() }
            is ModFixer.Result.Search -> { message = r.why; search = r.query.ifBlank { null } }
            ModFixer.Result.NotMine -> other(fix)
        }
        refresh()
    }

    fun ignore(id: String, on: Boolean) = scope.launch {
        withContext(Dispatchers.IO) { ModScan.setIgnored(gameDir, id, on) }
        ignored = if (on) ignored + id else ignored - id
    }
}

@Composable
fun rememberModCheck(gameDir: File, mcVersion: String, loader: LoaderType, android: () -> List<AndroidMod>, fixer: ModFixer?): ModCheckState {
    val scope = rememberCoroutineScope()
    val state = remember(gameDir, mcVersion, loader) { ModCheckState(gameDir, mcVersion, loader, android, fixer, scope) }
    LaunchedEffect(state) { state.refresh() }
    return state
}

/**
 * "Mod check" on the instance page: a one-line all-clear, or the problems with their fixes. Fixes
 * that aren't about files (a renderer, a Browse search) go to [onFix]; [onFindMod] opens Browse.
 * [onChanged] runs after a fix changed the mods folder so the page can refresh its list.
 */
@Composable
fun ModCheckCard(state: ModCheckState, running: Boolean, onFix: (LaunchFix) -> Unit, onFindMod: (String) -> Unit, onChanged: () -> Unit) {
    if (!state.checked) return
    var open by remember { mutableStateOf(false) }
    val blockers = state.issues.count { it.level == IssueLevel.BLOCKER }
    VerdantCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clickable(enabled = state.issues.isNotEmpty()) { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    if (state.issues.isEmpty()) Icons.Check else Icons.Warning, null,
                    tint = when { state.issues.isEmpty() -> MaterialTheme.colorScheme.primary; blockers > 0 -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.tertiary },
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.ma_title), style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (state.issues.isEmpty()) stringResource(R.string.ma_all_clear)
                        else pluralStringResource(R.plurals.ma_problems, state.issues.size, state.issues.size),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.issues.isNotEmpty()) TextButton(onClick = { open = !open }) { Text(stringResource(if (open) R.string.ma_hide else R.string.ma_show)) }
            }
            state.message?.let { m ->
                Text(m, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                state.search?.let { q -> TextButton(onClick = { onFindMod(q) }) { Text(stringResource(R.string.ma_search, q)) } }
            }
            if (open) state.issues.forEach { issue ->
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(issue.title, style = MaterialTheme.typography.titleSmall,
                        color = if (issue.level == IssueLevel.BLOCKER) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                    Text(issue.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        issue.fix?.let { fix ->
                            FilledTonalButton(enabled = !state.busy && !running, onClick = {
                                if (fix is LaunchFix.FindMod) onFindMod(fix.query) else state.fix(fix, onFix, onChanged)
                            }) { Text(fixText(fix)) }
                        }
                        // Only launch blockers from the advice stop Play, so only they can be waved off.
                        if (issue.level == IssueLevel.BLOCKER && issue.id.startsWith("advice-")) {
                            Spacer(Modifier.weight(1f))
                            Checkbox(issue.id in state.ignored, { state.ignore(issue.id, it) })
                            Text(stringResource(R.string.ma_dont_warn), style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun fixText(fix: LaunchFix): String = when (fix) {
    is LaunchFix.DisableMods -> pluralStringResource(R.plurals.ma_disable, fix.files.size, fix.files.size)
    is LaunchFix.EnableMods -> pluralStringResource(R.plurals.ma_enable, fix.files.size, fix.files.size)
    is LaunchFix.InstallMod -> stringResource(R.string.ma_install, fix.name)
    is LaunchFix.ReplaceMod -> stringResource(R.string.ma_replace, fix.name)
    is LaunchFix.UseRenderer -> stringResource(R.string.ma_renderer, fix.name)
    is LaunchFix.FindMod -> stringResource(R.string.ma_search, fix.query)
    is LaunchFix.DisableModIds -> stringResource(R.string.ma_disable_ids, fix.ids.joinToString(", "))
    else -> stringResource(R.string.ma_fix)
}
