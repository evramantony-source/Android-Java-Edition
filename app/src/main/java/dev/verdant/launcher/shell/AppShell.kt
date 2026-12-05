package dev.verdant.launcher.shell

import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.verdant.core.launch.LaunchState
import dev.verdant.core.tasks.TaskItem
import dev.verdant.launcher.BuildConfig
import dev.verdant.launcher.R
import dev.verdant.ui.components.AccountBadge
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.InstanceIcon
import dev.verdant.ui.components.PlayerHead
import dev.verdant.ui.theme.VerdantColors

/** A top-level destination in the rail / bottom bar. */
data class TopDestination(val route: Any, val label: Int, val icon: ImageVector)

/**
 * Navigation shell (UI_SPEC "Navigation shell"): a rail on wide screens, a bottom bar on phones,
 * and a top bar with the running-game chip, the task button and the account switcher.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    vm: MainViewModel,
    destinations: List<TopDestination>,
    selected: Any?,
    onNavigate: (Any) -> Unit,
    onOpenInstance: (String) -> Unit,
    onManageAccounts: () -> Unit,
    showChrome: Boolean,
    content: @Composable (Modifier) -> Unit,
) {
    val wide = LocalConfiguration.current.screenWidthDp >= 600
    var tasksOpen by remember { mutableStateOf(false) }
    val launch by vm.launcher.state.collectAsStateWithLifecycle()

    if (!showChrome) { Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { content(Modifier.fillMaxSize()) }; LaunchErrorDialog(launch, vm); LaunchIssuesDialog(launch, vm); return }

    Row(Modifier.fillMaxSize()) {
        if (wide) NavigationRail(Modifier.statusBarsPadding()) {
            Spacer(Modifier.size(8.dp))
            destinations.forEachIndexed { i, d ->
                if (i == destinations.lastIndex) Spacer(Modifier.weight(1f))
                NavigationRailItem(selected = selected == d.route, onClick = { onNavigate(d.route) }, icon = { Icon(d.icon, null) }, label = { Text(stringResource(d.label)) })
            }
            Spacer(Modifier.size(12.dp))
        }
        Scaffold(
            modifier = Modifier.weight(1f),
            // Transparent so the optional background image (drawn by MainActivity) shows through.
            containerColor = Color.Transparent,
            contentColor = MaterialTheme.colorScheme.onBackground,
            topBar = { TopBar(vm, onOpenInstance, onManageAccounts) { tasksOpen = true } },
            bottomBar = {
                if (!wide) NavigationBar {
                    destinations.forEach { d ->
                        NavigationBarItem(selected = selected == d.route, onClick = { onNavigate(d.route) }, icon = { Icon(d.icon, null) }, label = { Text(stringResource(d.label), maxLines = 1) })
                    }
                }
            },
        ) { padding -> content(Modifier.fillMaxSize().padding(padding)) }
    }
    if (tasksOpen) ModalBottomSheet(onDismissRequest = { tasksOpen = false }, sheetState = rememberModalBottomSheetState()) { TaskPanel(vm) }
    LaunchErrorDialog(launch, vm)
    LaunchIssuesDialog(launch, vm)
}

@Composable
private fun TopBar(vm: MainViewModel, onOpenInstance: (String) -> Unit, onManageAccounts: () -> Unit, onTasks: () -> Unit) {
    val running by vm.runningInstance.collectAsStateWithLifecycle()
    val tasks by vm.tasks.tasks.collectAsStateWithLifecycle()
    val active = tasks.filter { it.active }
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(BuildConfig.APP_NAME, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary, maxLines = 1,
            modifier = Modifier.weight(1f), overflow = TextOverflow.Ellipsis)
        running?.let { r ->
            Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.padding(end = 4.dp)) {
                Row(Modifier.clickable { onOpenInstance(r.id) }.padding(start = 6.dp, end = 2.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    InstanceIcon(r.name, r.iconPath, r.loader, 24.dp)
                    Spacer(Modifier.width(6.dp))
                    Column {
                        Text(stringResource(R.string.playing), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                        Text(r.name, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(90.dp))
                    }
                    IconButton(onClick = vm.launcher::stopGame) { Icon(Icons.Stop, stringResource(dev.verdant.ui.R.string.stop), tint = VerdantColors.Error) }
                }
            }
        }
        IconButton(onClick = onTasks) {
            BadgedBox(badge = { if (active.isNotEmpty()) androidx.compose.material3.Badge { Text("${active.size}") } }) {
                if (active.isNotEmpty()) {
                    val p = active.firstNotNullOfOrNull { it.progress }
                    if (p != null) CircularProgressIndicator(progress = { p }, Modifier.size(24.dp), strokeWidth = 2.5.dp)
                    else CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp)
                } else Icon(Icons.Download, stringResource(R.string.tasks))
            }
        }
        AccountSwitcher(vm, onManageAccounts)
    }
}

@Composable
private fun AccountSwitcher(vm: MainViewModel, onManage: () -> Unit) {
    val accounts by vm.accounts.collectAsStateWithLifecycle()
    val current by vm.defaultAccount.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            val a = current
            if (a != null) PlayerHead(a.username, a.skinPath, a.type, 30.dp) else Icon(Icons.Account, stringResource(R.string.accounts))
        }
        DropdownMenu(open, { open = false }) {
            accounts.forEach { a ->
                DropdownMenuItem(
                    text = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(a.username, fontWeight = if (a.id == current?.id) FontWeight.Bold else null); Spacer(Modifier.width(8.dp)); AccountBadge(a.type)
                        }
                    },
                    leadingIcon = { PlayerHead(a.username, a.skinPath, a.type, 28.dp) },
                    trailingIcon = if (a.id == current?.id) ({ Icon(Icons.Check, null, tint = MaterialTheme.colorScheme.primary) }) else null,
                    onClick = { open = false; vm.setDefault(a.id) },
                )
            }
            if (accounts.isNotEmpty()) HorizontalDivider()
            DropdownMenuItem({ Text(stringResource(R.string.manage_accounts)) }, { open = false; onManage() }, leadingIcon = { Icon(Icons.Settings, null) })
        }
    }
}

@Composable
private fun TaskPanel(vm: MainViewModel) {
    val tasks by vm.tasks.tasks.collectAsStateWithLifecycle()
    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.tasks), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            if (tasks.any { !it.active }) TextButton(onClick = vm.tasks::clearFinished) { Text(stringResource(R.string.clear_finished)) }
        }
        if (tasks.isEmpty()) Text(stringResource(R.string.no_tasks), Modifier.padding(vertical = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 16.dp)) {
            items(tasks.reversed(), key = { it.id }) { t -> TaskRow(t, vm) }
        }
    }
}

@Composable
private fun TaskRow(t: TaskItem, vm: MainViewModel) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val icon = when (t.status) {
                    TaskItem.Status.DONE -> Icons.Check
                    TaskItem.Status.FAILED -> Icons.Warning
                    TaskItem.Status.CANCELLED -> Icons.Close
                    TaskItem.Status.RUNNING -> Icons.Download
                }
                Icon(icon, null, Modifier.size(18.dp), tint = if (t.status == TaskItem.Status.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(8.dp))
                Text(t.title, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                if (t.active && vm.tasks.canCancel(t.id)) TextButton(onClick = { vm.tasks.cancel(t.id) }) { Text(stringResource(R.string.cancel)) }
            }
            if (t.active) {
                val p = t.progress
                if (p != null) LinearProgressIndicator(progress = { p }, Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
                else LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp)))
            }
            val detail = t.error ?: t.detail
            if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall, color = if (t.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LaunchErrorDialog(launch: LaunchState, vm: MainViewModel) {
    val f = launch as? LaunchState.Failed ?: return
    AlertDialog(
        onDismissRequest = vm.launcher::dismiss,
        icon = { Icon(Icons.Warning, null, tint = MaterialTheme.colorScheme.error) },
        title = { Text(stringResource(R.string.launch_failed)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(8.dp)) { Text(f.reason); f.fix?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) } } },
        confirmButton = { TextButton(onClick = vm.launcher::dismiss) { Text(stringResource(R.string.close)) } },
    )
}

/** The pre-launch checker's findings, each with its one-tap fix, plus Play anyway. */
@Composable
private fun LaunchIssuesDialog(launch: LaunchState, vm: MainViewModel) {
    val a = launch as? LaunchState.NeedsAttention ?: return
    val context = androidx.compose.ui.platform.LocalContext.current
    val blockers = a.issues.any { it.level == dev.verdant.core.launch.IssueLevel.BLOCKER }
    AlertDialog(
        onDismissRequest = vm.launcher::dismiss,
        icon = { Icon(Icons.Warning, null, tint = if (blockers) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary) },
        title = { Text(stringResource(if (blockers) R.string.check_title_blocker else R.string.check_title)) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                a.issues.forEach { issue ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            issue.title, style = MaterialTheme.typography.titleSmall,
                            color = if (issue.level == dev.verdant.core.launch.IssueLevel.BLOCKER) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                        )
                        Text(issue.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        issue.fix?.let { fix ->
                            androidx.compose.material3.FilledTonalButton(onClick = {
                                if (!dev.verdant.feature.diagnostics.openSettingsFix(context, fix)) vm.launcher.applyFix(a.instanceId, a.accountId, fix)
                            }) { Text(dev.verdant.feature.diagnostics.fixLabel(fix)) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { vm.launcher.dismiss(); vm.launcher.launch(a.instanceId, a.accountId, skipChecks = true) }) { Text(stringResource(R.string.check_play_anyway)) } },
        dismissButton = { TextButton(onClick = vm.launcher::dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

