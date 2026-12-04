package dev.verdant.launcher.debug

import androidx.compose.foundation.layout.Arrangement
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenu
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.model.OfflineAccounts
import dev.verdant.launcher.BuildConfig
import dev.verdant.launcher.R
import dev.verdant.launcher.util.LogShare

@Composable
fun DebugLaunchScreen(vm: DebugLaunchViewModel = hiltViewModel()) {
    val s by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var skinFor by remember { mutableStateOf<String?>(null) }
    var slim by remember { mutableStateOf(false) }
    val pickSkin = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val id = skinFor
        if (uri != null && id != null) context.contentResolver.openInputStream(uri)?.let { vm.setSkin(id, it, slim) }
        skinFor = null
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("${BuildConfig.APP_NAME} · ${stringResource(R.string.debug_title)}", style = MaterialTheme.typography.headlineSmall)
            Text("v${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA})", color = MaterialTheme.colorScheme.onSurfaceVariant)

            // ---- Accounts -------------------------------------------------------------------
            Text(stringResource(R.string.accounts), style = MaterialTheme.typography.titleMedium)
            s.accounts.forEach { a ->
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RadioButton(selected = a.id == s.accountId, onClick = { vm.selectAccount(a.id) })
                    Column(Modifier.weight(1f)) {
                        Text(a.username, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            a.type.display + (a.authServerName?.let { " · $it" } ?: "") + (if (a.skinPath != null) " · skin" else "") +
                                (if (a.needsRelogin) " · sign in again" else ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (a.isOffline) TextButton(onClick = { skinFor = a.id; pickSkin.launch("image/png") }) { Text(stringResource(R.string.skin)) }
                    TextButton(onClick = { vm.removeAccount(a.id) }) { Text(stringResource(R.string.remove)) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = slim, onCheckedChange = { slim = it })
                Text(stringResource(R.string.slim_skin), style = MaterialTheme.typography.bodySmall)
            }
            val valid = OfflineAccounts.isValidName(s.username)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    s.username, vm::setUsername, label = { Text(stringResource(R.string.username)) }, singleLine = true,
                    isError = s.username.isNotEmpty() && !valid,
                    supportingText = { if (s.username.isNotEmpty() && !valid) Text(stringResource(R.string.username_invalid)) },
                    modifier = Modifier.weight(1f)
                )
                Button(onClick = vm::addOffline, enabled = valid && !s.busy) { Text(stringResource(R.string.add)) }
            }
            OutlinedButton(onClick = vm::signInMicrosoft, enabled = s.msAvailable && !s.busy, modifier = Modifier.fillMaxWidth()) {
                Text(if (s.msAvailable) stringResource(R.string.ms_sign_in) else stringResource(R.string.ms_not_configured))
            }
            s.msCode?.let { code ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.ms_enter_code), style = MaterialTheme.typography.bodyMedium)
                        Text(code.userCode, style = MaterialTheme.typography.headlineMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                (context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager)
                                    .setPrimaryClip(android.content.ClipData.newPlainText("code", code.userCode))
                                context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(code.verificationUri)))
                            }) { Text(stringResource(R.string.ms_copy_open)) }
                            TextButton(onClick = vm::cancelMicrosoft) { Text(stringResource(R.string.cancel)) }
                        }
                    }
                }
            }

            // ---- Game -----------------------------------------------------------------------
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = s.showAllVersions, onCheckedChange = vm::setShowAll)
                Text(stringResource(R.string.show_all_versions), style = MaterialTheme.typography.bodySmall)
            }
            Picker(stringResource(R.string.version), s.version, s.versions.map { it.id to it.label }, vm::setVersion)
            Picker(
                stringResource(R.string.renderer),
                s.renderers.firstOrNull { it.id == s.renderer }?.name ?: "Automatic (recommended)",
                listOf<Pair<String?, String>>(null to "Automatic (recommended)") + s.renderers.map { it.id to it.name },
                vm::setRenderer
            )
            Text("${stringResource(R.string.memory)}: ${s.ramMb}")
            Slider(s.ramMb.toFloat(), { vm.setRam((it / 128).toInt() * 128) }, valueRange = 512f..s.maxRamMb.toFloat())
            Button(onClick = vm::launch, enabled = s.accountId != null && !s.busy && s.version.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.install_and_launch))
            }
            if (s.busy) {
                val p = s.progress
                if (p != null) LinearProgressIndicator(progress = { p }, modifier = Modifier.fillMaxWidth())
                else LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (s.status.isNotBlank()) Text(s.status, style = MaterialTheme.typography.bodyMedium)
            s.error?.let {
                Card { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
            }
            OutlinedButton(onClick = { LogShare.share(context, vm.instanceDir()) }, enabled = s.version.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.share_log))
            }
            Text(stringResource(R.string.unofficial_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Picker(label: String, current: String, options: List<Pair<T, String>>, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            current, {}, readOnly = true, label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.take(200).forEach { (value, text) ->
                DropdownMenuItem(text = { Text(text) }, onClick = { onPick(value); open = false })
            }
        }
    }
}

