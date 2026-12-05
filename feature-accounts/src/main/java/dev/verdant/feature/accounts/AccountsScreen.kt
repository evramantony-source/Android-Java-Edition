package dev.verdant.feature.accounts

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.auth.YggdrasilAuth
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.model.OfflineAccounts
import dev.verdant.ui.components.AccountBadge
import dev.verdant.ui.components.EmptyState
import dev.verdant.ui.components.ErrorCard
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.PlayerHead
import dev.verdant.ui.components.SectionTitle
import dev.verdant.ui.components.VerdantCard

@Composable
fun AccountsScreen(vm: AccountsViewModel = hiltViewModel()) {
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val default by vm.defaultAccount.collectAsStateWithLifecycle()
    val ui by vm.ui.collectAsStateWithLifecycle()
    var adding by rememberSaveable { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Account?>(null) }
    var skinFor by remember { mutableStateOf<Pair<Account, Boolean>?>(null) }
    val pickSkin = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = skinFor; skinFor = null
        if (uri != null && target != null) vm.setSkin(target.first.id, uri, target.second)
    }
    var msSkinFor by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    val pickMsSkin = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = msSkinFor; msSkinFor = null
        if (uri != null && target != null) vm.uploadMicrosoftSkin(target.first, uri, target.second)
    }
    var capeFor by remember { mutableStateOf<Account?>(null) }
    val pickCape = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        val target = capeFor; capeFor = null
        if (uri != null && target != null) vm.setCape(target.id, uri)
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            SectionTitle(stringResource(R.string.accounts_title)) {
                Button(onClick = { vm.clearError(); adding = true }) {
                    Icon(Icons.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(R.string.add_account))
                }
            }
        }
        if (!adding) ui.error?.let { (msg, fix) -> item { ErrorCard(msg, fix, onDismiss = vm::clearError) } }
        if (accounts.isEmpty()) item {
            EmptyState(Icons.Person, stringResource(R.string.no_accounts), stringResource(R.string.no_accounts_body)) {
                Button(onClick = { adding = true }) { Text(stringResource(R.string.add_account)) }
            }
        }
        items(accounts, key = { it.id }) { a ->
            AccountRow(
                a, isDefault = a.id == default?.id,
                onDefault = { vm.setDefault(a.id) },
                onSkin = { slim -> skinFor = a to slim; pickSkin.launch("image/png") },
                onClearSkin = { vm.clearSkin(a.id) },
                onCape = { capeFor = a; pickCape.launch("image/png") },
                onClearCape = { vm.clearCape(a.id) },
                onRefresh = { vm.refresh(a) },
                onWardrobe = { vm.openWardrobe(a.id) },
                onRemove = { removing = a },
            )
        }
        if (ui.busy && !adding) item { Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
    }

    if (adding) AddAccountSheet(vm, onClose = { vm.cancel(); adding = false })
    LaunchedEffect(ui.added) { if (ui.added > 0) adding = false }

    removing?.let { a ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.remove_account_title, a.username)) },
            text = { Text(stringResource(R.string.remove_account_body)) },
            confirmButton = { TextButton(onClick = { vm.remove(a.id); removing = null }) { Text(stringResource(R.string.remove)) } },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    ui.wardrobe?.let { (id, profile) ->
        WardrobeDialog(
            profile, busy = ui.busy,
            onUpload = { slim -> msSkinFor = id to slim; pickMsSkin.launch("image/png") },
            onCape = { capeId -> vm.setMicrosoftCape(id, capeId) },
            onDismiss = vm::closeWardrobe,
        )
    }
    ui.profileChoice?.let { profiles ->
        AlertDialog(
            onDismissRequest = { vm.chooseProfile(null) },
            title = { Text(stringResource(R.string.choose_character)) },
            text = {
                Column {
                    profiles.forEach { p -> TextButton(onClick = { vm.chooseProfile(p) }, modifier = Modifier.fillMaxWidth()) { Text(p.name) } }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { vm.chooseProfile(null) }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun AccountRow(
    a: Account, isDefault: Boolean, onDefault: () -> Unit, onSkin: (Boolean) -> Unit, onClearSkin: () -> Unit,
    onCape: () -> Unit, onClearCape: () -> Unit, onRefresh: () -> Unit, onWardrobe: () -> Unit, onRemove: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    VerdantCard(Modifier.fillMaxWidth(), onClick = onDefault) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            PlayerHead(a.username, a.skinPath, a.type, 44.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(a.username, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (isDefault) { Spacer(Modifier.width(6.dp)); Icon(Icons.Star, stringResource(R.string.default_account), Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    AccountBadge(a.type)
                    a.authServerName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    if (a.skinPath != null) Text(stringResource(if (a.slimModel) R.string.skin_slim else R.string.skin_classic), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (a.capePath != null) Text(stringResource(R.string.has_cape), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.More, stringResource(R.string.more)) }
                DropdownMenu(menu, { menu = false }) {
                    if (!isDefault) DropdownMenuItem({ Text(stringResource(R.string.set_default)) }, { menu = false; onDefault() }, leadingIcon = { Icon(Icons.Star, null) })
                    if (a.type == AccountType.OFFLINE) {
                        DropdownMenuItem({ Text(stringResource(R.string.change_skin_classic)) }, { menu = false; onSkin(false) }, leadingIcon = { Icon(Icons.Face, null) })
                        DropdownMenuItem({ Text(stringResource(R.string.change_skin_slim)) }, { menu = false; onSkin(true) }, leadingIcon = { Icon(Icons.Face, null) })
                        if (a.skinPath != null) DropdownMenuItem({ Text(stringResource(R.string.remove_skin)) }, { menu = false; onClearSkin() })
                        DropdownMenuItem({ Text(stringResource(if (a.capePath == null) R.string.add_cape else R.string.change_cape)) }, { menu = false; onCape() }, leadingIcon = { Icon(Icons.Person, null) })
                        if (a.capePath != null) DropdownMenuItem({ Text(stringResource(R.string.remove_cape)) }, { menu = false; onClearCape() })
                    } else {
                        if (a.type == AccountType.MICROSOFT) DropdownMenuItem({ Text(stringResource(R.string.wardrobe_title)) }, { menu = false; onWardrobe() }, leadingIcon = { Icon(Icons.Face, null) })
                        DropdownMenuItem({ Text(stringResource(R.string.refresh_sign_in)) }, { menu = false; onRefresh() }, leadingIcon = { Icon(Icons.Refresh, null) })
                    }
                    DropdownMenuItem({ Text(stringResource(R.string.remove)) }, { menu = false; onRemove() }, leadingIcon = { Icon(Icons.Delete, null) })
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddAccountSheet(vm: AccountsViewModel, onClose: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val servers by vm.servers.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableIntStateOf(0) }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.add_account), style = MaterialTheme.typography.titleLarge)
            PrimaryTabRow(selectedTabIndex = tab) {
                listOf(R.string.type_offline, R.string.type_microsoft, R.string.type_authlib).forEachIndexed { i, r ->
                    Tab(selected = tab == i, onClick = { if (!ui.busy) { vm.clearError(); tab = i } }, text = { Text(stringResource(r)) })
                }
            }
            ui.error?.let { (msg, fix) -> ErrorCard(msg, fix, onDismiss = vm::clearError) }
            when (tab) {
                0 -> OfflineForm(vm, ui.busy)
                1 -> MicrosoftForm(vm, ui.busy, ui.msCode)
                else -> AuthlibForm(vm, ui.busy, servers)
            }
            Spacer(Modifier.size(12.dp))
        }
    }
}

@Composable
private fun OfflineForm(vm: AccountsViewModel, busy: Boolean) {
    var name by rememberSaveable { mutableStateOf("") }
    var slim by rememberSaveable { mutableStateOf(false) }
    var skin by remember { mutableStateOf<Uri?>(null) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { skin = it }
    val valid = OfflineAccounts.isValidName(name)
    Text(stringResource(R.string.offline_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    OutlinedTextField(
        name, { name = it.take(16) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.player_name)) }, singleLine = true,
        isError = name.isNotEmpty() && !valid,
        supportingText = { Text(if (name.isNotEmpty() && !valid) stringResource(R.string.name_rules) else "${name.length}/16") },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { pick.launch("image/png") }) { Icon(Icons.Face, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text(stringResource(if (skin == null) R.string.pick_skin_optional else R.string.skin_selected)) }
        if (skin != null) TextButton(onClick = { skin = null }) { Text(stringResource(R.string.clear)) }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.slim_arms), Modifier.weight(1f))
        Switch(slim, { slim = it })
    }
    Button(onClick = { vm.addOffline(name, skin, slim) }, enabled = valid && !busy, modifier = Modifier.fillMaxWidth()) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.add))
    }
}

@Composable
private fun MicrosoftForm(vm: AccountsViewModel, busy: Boolean, code: dev.verdant.core.auth.MicrosoftAuth.DeviceCode?) {
    val context = LocalContext.current
    if (!vm.microsoftAvailable) {
        Text(stringResource(R.string.ms_unavailable), style = MaterialTheme.typography.bodyMedium)
        return
    }
    Text(stringResource(R.string.ms_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (code == null) {
        Button(onClick = vm::signInMicrosoft, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.ms_start))
        }
    } else {
        VerdantCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(stringResource(R.string.ms_enter_code_at, code.verificationUri), style = MaterialTheme.typography.bodyMedium)
                Text(code.userCode, style = MaterialTheme.typography.displaySmall, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                Button(onClick = { copyAndOpen(context, code.userCode, code.verificationUri) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.ms_copy_open)) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp); Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.ms_waiting), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = vm::cancel) { Text(stringResource(R.string.cancel)) }
            }
        }
    }
}

private fun copyAndOpen(context: Context, code: String, uri: String) {
    (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("code", code))
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

@Composable
private fun AuthlibForm(vm: AccountsViewModel, busy: Boolean, servers: List<YggdrasilAuth.Server>) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val server = servers.firstOrNull { it.apiRoot == selected } ?: servers.firstOrNull()
    var address by rememberSaveable { mutableStateOf("") }
    var user by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Text(stringResource(R.string.authlib_explain), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (servers.isNotEmpty()) {
        Text(stringResource(R.string.server), style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            servers.forEach { s -> Pill(s.name, s.apiRoot == server?.apiRoot, onClick = { selected = s.apiRoot }) }
        }
        server?.let { s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(s.apiRoot, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                TextButton(onClick = { vm.removeServer(s) }) { Text(stringResource(R.string.remove)) }
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(address, { address = it }, Modifier.weight(1f), label = { Text(stringResource(R.string.server_address)) }, singleLine = true,
            placeholder = { Text("littleskin.cn/api/yggdrasil") }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
        OutlinedButton(onClick = { vm.addServer(address); address = "" }, enabled = address.isNotBlank() && !busy) { Text(stringResource(R.string.add)) }
    }
    if (server != null) {
        OutlinedTextField(user, { user = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.email_or_username)) }, singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(password, { password = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.password)) }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Button(onClick = { vm.signInAuthlib(server, user, password) }, enabled = user.isNotBlank() && password.isNotEmpty() && !busy, modifier = Modifier.fillMaxWidth()) {
            if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.sign_in))
        }
    } else if (busy) CircularProgressIndicator()
}

/** Skin and cape of a Microsoft account, changed through Mojang's profile API. */
@Composable
private fun WardrobeDialog(
    profile: dev.verdant.core.auth.MinecraftProfileApi.Profile,
    busy: Boolean,
    onUpload: (slim: Boolean) -> Unit,
    onCape: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.wardrobe_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val skin = profile.activeSkin
                Text(
                    stringResource(R.string.wardrobe_skin, stringResource(if (skin?.slim == true) R.string.skin_slim else R.string.skin_classic)),
                    style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = { onUpload(false) }, enabled = !busy) { Text(stringResource(R.string.upload_skin_classic)) }
                TextButton(onClick = { onUpload(true) }, enabled = !busy) { Text(stringResource(R.string.upload_skin_slim)) }
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.wardrobe_capes), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                if (profile.capes.isEmpty()) Text(stringResource(R.string.wardrobe_no_capes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    val active = profile.activeCape
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = active == null, onClick = { if (!busy) onCape(null) }, enabled = !busy)
                        Text(stringResource(R.string.wardrobe_no_cape))
                    }
                    profile.capes.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = c.active, onClick = { if (!busy) onCape(c.id) }, enabled = !busy)
                            Text(c.alias.ifBlank { c.id.take(8) })
                        }
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) } },
    )
}
