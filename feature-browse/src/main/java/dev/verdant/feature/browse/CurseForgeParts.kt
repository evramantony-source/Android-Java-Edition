package dev.verdant.feature.browse

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.verdant.ui.components.VerdantCard

/** Shown in place of results while no CurseForge key is saved. */
@Composable
fun CurseForgeGuide(onSettings: () -> Unit) = VerdantCard(Modifier.fillMaxWidth()) {
    val uri = LocalUriHandler.current
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.cf_guide_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.cf_guide_why), style = MaterialTheme.typography.bodyMedium)
        listOf(R.string.cf_guide_1, R.string.cf_guide_2, R.string.cf_guide_3).forEachIndexed { i, s -> Text("${i + 1}. " + stringResource(s), style = MaterialTheme.typography.bodyMedium) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { runCatching { uri.openUri("https://console.curseforge.com/#/api-keys") } }) { Text(stringResource(R.string.cf_get_key)) }
            Button(onClick = onSettings) { Text(stringResource(R.string.cf_enter_key)) }
        }
    }
}

/** Files whose authors don't allow other apps to download them: open the page, then import the download. */
@Composable
fun BlockedDialog(state: BlockedDownload, onImport: (List<Uri>) -> Unit, onDismiss: () -> Unit) {
    val uri = LocalUriHandler.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { if (it.isNotEmpty()) onImport(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(pluralStringResource(R.plurals.blocked_title, state.files.size, state.files.size)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Text(stringResource(R.string.blocked_body), style = MaterialTheme.typography.bodyMedium) }
                state.message?.let { m -> item { Text(m, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) } }
                items(state.files) { f ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(f.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(f.fileName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        TextButton(onClick = { runCatching { uri.openUri(f.pageUrl) } }) { Text(stringResource(R.string.blocked_open)) }
                    }
                }
                if (state.pack == null) item { Text(stringResource(R.string.blocked_later), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        },
        confirmButton = { TextButton(onClick = { pick.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.blocked_import)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.blocked_close)) } },
    )
}
