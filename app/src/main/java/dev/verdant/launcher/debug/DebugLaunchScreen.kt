package dev.verdant.launcher.debug

import androidx.compose.foundation.layout.Arrangement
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
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.safeDrawingPadding().padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("${BuildConfig.APP_NAME} · ${stringResource(R.string.debug_title)}", style = MaterialTheme.typography.headlineSmall)
            Text("v${BuildConfig.VERSION_NAME} (${BuildConfig.GIT_SHA})", color = MaterialTheme.colorScheme.onSurfaceVariant)
            val valid = OfflineAccounts.isValidName(s.username)
            OutlinedTextField(
                s.username, vm::setUsername, label = { Text(stringResource(R.string.username)) }, singleLine = true,
                isError = !valid, supportingText = { if (!valid) Text(stringResource(R.string.username_invalid)) },
                modifier = Modifier.fillMaxWidth()
            )
            Picker(stringResource(R.string.version), s.version, s.versions.map { it to it }, vm::setVersion)
            Picker(
                stringResource(R.string.renderer),
                s.renderers.firstOrNull { it.id == s.renderer }?.name ?: "Automatic (recommended)",
                listOf<Pair<String?, String>>(null to "Automatic (recommended)") + s.renderers.map { it.id to it.name },
                vm::setRenderer
            )
            Text("${stringResource(R.string.memory)}: ${s.ramMb}")
            Slider(s.ramMb.toFloat(), { vm.setRam((it / 128).toInt() * 128) }, valueRange = 512f..s.maxRamMb.toFloat())
            Button(onClick = vm::launch, enabled = valid && !s.busy && s.version.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.install_and_launch))
            }
            if (s.busy) LinearProgressIndicator(progress = { s.progress }, modifier = Modifier.fillMaxWidth())
            if (s.status.isNotBlank()) Text(s.status, style = MaterialTheme.typography.bodyMedium)
            s.error?.let {
                Card { Text(it, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.error) }
            }
            val context = LocalContext.current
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

