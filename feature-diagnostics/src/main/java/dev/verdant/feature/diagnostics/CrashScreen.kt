package dev.verdant.feature.diagnostics

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.verdant.core.repo.InstanceFiles
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import dev.verdant.ui.util.Share
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Shown when the game exits with an error (S10). Phase 6 adds the crash-signature card
 * that names the likely cause and offers a one-tap fix.
 */
@Composable
fun CrashScreen(exitCode: Int, signal: Boolean, gameDir: String?, onRestart: (() -> Unit)?, onClose: () -> Unit) {
    val context = LocalContext.current
    val noLogs = stringResource(R.string.no_logs)
    var tail by remember { mutableStateOf<List<String>>(emptyList()) }
    val dir = gameDir?.let(::File)
    LaunchedEffect(gameDir) {
        tail = withContext(Dispatchers.IO) {
            val latestCrash = dir?.let { File(it, "crash-reports").listFiles()?.maxByOrNull { f -> f.lastModified() } }
            val source = listOfNotNull(latestCrash?.takeIf { it.lastModified() > System.currentTimeMillis() - 10 * 60_000 }, dir?.let { File(it, "logs/latest.log") }, dir?.let { File(it, "logs/launcher_latest.log") })
                .firstOrNull { it.isFile && it.length() > 0 }
            source?.let { runCatching { InstanceFiles.readLog(it, 64 * 1024).lines().takeLast(120) }.getOrNull() }.orEmpty()
        }
    }
    Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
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
        VerdantCard(Modifier.fillMaxWidth()) {
            Text(stringResource(if (signal) R.string.crash_hint_signal else R.string.crash_hint), Modifier.padding(12.dp), style = MaterialTheme.typography.bodyMedium)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                dir?.let { d ->
                    val crash = File(d, "crash-reports").listFiles()?.maxByOrNull { it.lastModified() }
                    Share.files(context, Share.gameLogs(d) + listOfNotNull(crash), "Minecraft crash (exit $exitCode)", noLogs)
                }
            }) { Icon(Icons.Share, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.share_log)) }
            if (onRestart != null) OutlinedButton(onClick = onRestart) { Icon(Icons.Refresh, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.restart)) }
            TextButton(onClick = onClose) { Text(stringResource(R.string.close)) }
        }
        Text(stringResource(R.string.log_tail), style = MaterialTheme.typography.titleSmall)
        VerdantCard(Modifier.fillMaxWidth().weight(1f)) {
            SelectionContainer {
                LazyColumn(Modifier.fillMaxSize().padding(8.dp)) {
                    if (tail.isEmpty()) item { Text(stringResource(R.string.no_logs), style = MaterialTheme.typography.bodySmall) }
                    items(tail) { line -> Text(line, fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 14.sp) }
                }
            }
        }
    }
}
