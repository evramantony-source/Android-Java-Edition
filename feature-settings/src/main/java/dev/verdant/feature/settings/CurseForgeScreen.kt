package dev.verdant.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.verdant.core.content.ContentException
import dev.verdant.core.content.CurseForgeKeyProblem
import dev.verdant.core.content.CurseForgeKeyStore
import dev.verdant.core.content.CurseForgeSource
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.VerdantCard
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Where players create their key. */
const val CURSEFORGE_CONSOLE = "https://console.curseforge.com/#/api-keys"

sealed interface KeyCheck {
    data object Running : KeyCheck
    data object Works : KeyCheck
    data object Refused : KeyCheck
    /** Something else went wrong (no internet, text that can't be a key); [text] is shown as it is. */
    data class Problem(val text: String) : KeyCheck
}

@HiltViewModel
class CurseForgeKeyViewModel @Inject constructor(private val keys: CurseForgeKeyStore, private val source: CurseForgeSource) : ViewModel() {
    val hasKey: StateFlow<Boolean> = keys.hasKey
    private val _check = MutableStateFlow<KeyCheck?>(null)
    val check: StateFlow<KeyCheck?> = _check.asStateFlow()

    /** Saves [text] encrypted, then asks CurseForge whether it works. */
    fun save(text: String, saved: () -> Unit) = work { keys.save(text); saved(); source.testKey(null) }

    /** Tests what is typed, or the saved key when nothing is. */
    fun test(text: String) = work { source.testKey(text.ifBlank { null }) }

    fun remove() = viewModelScope.launch { keys.remove(); _check.value = null }

    private fun work(block: suspend () -> Unit) = viewModelScope.launch {
        _check.value = KeyCheck.Running
        _check.value = try {
            block(); KeyCheck.Works
        } catch (e: CancellationException) {
            throw e
        } catch (e: CurseForgeKeyProblem) {
            KeyCheck.Refused
        } catch (e: Exception) {
            KeyCheck.Problem(listOfNotNull(e.message ?: e.toString(), (e as? ContentException)?.fix).joinToString(" "))
        }
    }
}

/** Settings > CurseForge: the player's own API key. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CurseForgeScreen(onBack: () -> Unit, vm: CurseForgeKeyViewModel = hiltViewModel()) {
    val hasKey by vm.hasKey.collectAsStateWithLifecycle()
    val check by vm.check.collectAsStateWithLifecycle()
    val uri = LocalUriHandler.current
    // Plain memory on purpose: rememberSaveable would write the key into the saved screen state.
    var text by remember { mutableStateOf("") }
    var visible by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.Back, stringResource(R.string.back)) }
            Text("CurseForge", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        }
        VerdantCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.cf_guide_title), style = MaterialTheme.typography.titleMedium)
                listOf(R.string.cf_step_1, R.string.cf_step_2, R.string.cf_step_3).forEachIndexed { i, s -> Text("${i + 1}. " + stringResource(s), style = MaterialTheme.typography.bodyMedium) }
                OutlinedButton(onClick = { runCatching { uri.openUri(CURSEFORGE_CONSOLE) } }) { Text(stringResource(R.string.cf_open_console)) }
            }
        }
        VerdantCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(if (hasKey) Icons.Check else Icons.Info, null, tint = if (hasKey) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(if (hasKey) R.string.cf_key_saved else R.string.cf_no_key), style = MaterialTheme.typography.titleSmall)
                }
                OutlinedTextField(
                    value = text, onValueChange = { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(if (hasKey) R.string.cf_new_key else R.string.cf_key)) },
                    visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
                    // A password field: keyboards don't learn from it or suggest it.
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    trailingIcon = { IconButton(onClick = { visible = !visible }) { Icon(if (visible) Icons.Hidden else Icons.Visible, stringResource(if (visible) R.string.cf_hide else R.string.cf_show)) } },
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Button(onClick = { vm.save(text) { text = ""; visible = false } }, enabled = text.isNotBlank() && check != KeyCheck.Running) { Text(stringResource(R.string.cf_save)) }
                    OutlinedButton(onClick = { vm.test(text) }, enabled = (hasKey || text.isNotBlank()) && check != KeyCheck.Running) { Text(stringResource(R.string.cf_test)) }
                    if (hasKey) TextButton(onClick = { removing = true }) { Text(stringResource(R.string.cf_remove), color = MaterialTheme.colorScheme.error) }
                }
                when (val c = check) {
                    null -> Unit
                    KeyCheck.Running -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    KeyCheck.Works -> Text(stringResource(R.string.cf_works), color = MaterialTheme.colorScheme.primary)
                    KeyCheck.Refused -> Text(stringResource(R.string.cf_refused), color = MaterialTheme.colorScheme.error)
                    is KeyCheck.Problem -> Text(c.text, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Text(stringResource(R.string.cf_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (removing) AlertDialog(
        onDismissRequest = { removing = false },
        title = { Text(stringResource(R.string.cf_remove_title)) },
        text = { Text(stringResource(R.string.cf_remove_body)) },
        confirmButton = { TextButton(onClick = { removing = false; vm.remove() }) { Text(stringResource(R.string.cf_remove), color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = { removing = false }) { Text(stringResource(R.string.cf_cancel)) } },
    )
}
