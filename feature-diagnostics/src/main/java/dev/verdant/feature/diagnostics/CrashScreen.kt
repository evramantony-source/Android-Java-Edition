package dev.verdant.feature.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.util.Share
import java.io.File

/**
 * Shown when the game exits with an error (S10), with the crash-signature mapper's likely causes
 * and their one-tap fixes above the log.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CrashScreen(
    exitCode: Int, signal: Boolean, gameDir: String?, onRestart: (() -> Unit)?, onClose: () -> Unit,
    onFindMod: (instanceId: String, query: String) -> Unit = { _, _ -> },
    onFixed: () -> Unit = {},
    vm: CrashViewModel = androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel(),
) {
    val context = LocalContext.current
    val noLogs = stringResource(R.string.no_logs)
    val ui by vm.ui.collectAsStateWithLifecycle()
    val dir = gameDir?.let(::File)
    // One scrolling page: with large fonts or a small screen every part stays reachable.
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp)) {
        item { Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Bug, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.error)
            Spacer(Modifier.width(12.dp))
            Column {
                Text(stringResource(R.string.crash_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    if (signal) stringResource(R.string.crash_signal, exitCode) else stringResource(R.string.crash_code, exitCode),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        val causes = ui.causes
        if (causes == null || causes.isEmpty()) VerdantCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(if (signal) R.string.crash_hint_signal else R.string.crash_hint), style = MaterialTheme.typography.bodyMedium)
                if (causes != null) Text(stringResource(R.string.crash_no_cause), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        } else {
            Text(stringResource(R.string.crash_causes), style = MaterialTheme.typography.titleSmall)
            val fixed = stringResource(R.string.crash_fix_applied)
            causes.take(3).forEach { c ->
                VerdantCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(c.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text(c.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        c.fix?.let { fix ->
                            Button(onClick = {
                                when {
                                    openSettingsFix(context, fix) -> Unit
                                    fix is dev.verdant.core.launch.LaunchFix.FindMod -> vm.instance?.let { onFindMod(it, fix.query) }
                                    vm.apply(fix) -> { android.widget.Toast.makeText(context, fixed, android.widget.Toast.LENGTH_SHORT).show(); onFixed() }
                                }
                            }) { Text(fixLabel(fix)) }
                        }
                    }
                }
            }
        }
        // Wraps to a second row instead of squeezing the last button (narrow screens, large fonts).
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Button(onClick = {
                dir?.let { d ->
                    val crash = File(d, "crash-reports").listFiles()?.maxByOrNull { it.lastModified() }
                    Share.files(context, Share.gameLogs(d) + listOfNotNull(crash), "Minecraft crash (exit $exitCode)", noLogs)
                }
            }) { Icon(Icons.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.share_log), maxLines = 1, softWrap = false) }
            if (onRestart != null) OutlinedButton(onClick = onRestart) { Icon(Icons.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.restart), maxLines = 1, softWrap = false) }
            TextButton(onClick = onClose) { Text(stringResource(R.string.close), maxLines = 1, softWrap = false) }
        }
        if (ui.error.isNotEmpty()) {
            Text(stringResource(R.string.crash_error), style = MaterialTheme.typography.titleSmall)
            VerdantCard(Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Column(Modifier.padding(12.dp)) {
                        ui.error.forEachIndexed { i, line ->
                            LogLine(line, if (i == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
        Text(stringResource(R.string.log_tail), style = MaterialTheme.typography.titleSmall)
        if (ui.logs.isEmpty()) Text(stringResource(R.string.no_logs), style = MaterialTheme.typography.bodySmall)
        } }
        ui.logs.forEach { part ->
            item { Text(part.name, Modifier.padding(top = 8.dp, bottom = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
            // One item per block of lines, so a log can be selected and still scrolls smoothly.
            items(part.lines.chunked(20)) { block ->
                SelectionContainer { Column(Modifier.fillMaxWidth()) { block.forEach { LogLine(it, MaterialTheme.colorScheme.onSurface) } } }
            }
        }
    }
}

@Composable
private fun LogLine(line: String, color: Color) =
    Text(line, color = color, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp)
