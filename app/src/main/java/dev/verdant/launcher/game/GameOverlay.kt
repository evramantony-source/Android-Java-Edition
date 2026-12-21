package dev.verdant.launcher.game

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.movtery.inputmap.keycodes.ControlEventKeycode
import com.movtery.layer_controller.event.ClickEvent
import dev.verdant.controls.ControlOverlay
import dev.verdant.controls.LayoutEntry
import dev.verdant.core.model.ControlSettings
import dev.verdant.feature.controls.ControlSection
import dev.verdant.feature.controls.ControlSectionContent
import dev.verdant.feature.controls.KeyPickerDialog
import dev.verdant.feature.controls.LayoutEditor
import dev.verdant.feature.controls.title
import dev.verdant.launcher.R
import dev.verdant.launcher.util.LogShare
import dev.verdant.ui.components.Icons
import dev.verdant.ui.components.Pill
import dev.verdant.ui.components.SettingRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Everything drawn over the game: the control layout, the menu button and game menu, the
 * FPS and memory readout, the log while the game starts, and the in-game layout editor.
 */
@Composable
internal fun GameOverlay(host: GameActivity) {
    val settings by host.controls.state.collectAsState()
    val editing = host.editing.value
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenW = constraints.maxWidth
        val screenH = constraints.maxHeight
        val game = host.gameSize.value
        val gameScale = if (screenW > 0 && game.width > 0) game.width / screenW.toFloat() else 1f
        val gameScaleY = if (screenH > 0 && game.height > 0) game.height / screenH.toFloat() else gameScale

        if (editing == null) ControlOverlay(
            session = host.session, settings = settings, grabbing = host.grabbing.value, input = host.input,
            options = host.options, gameScale = gameScale, gameScaleY = gameScaleY, gameSize = game, pointer = host.pointer,
            onVibrate = host::vibrate, touchProxy = host.touchProxy,
        )
        if (host.showLog.value) LogPanel(host, settings.logTextSize)
        if (editing == null) InputMagnifier(host, settings.imeMagnifier)
        if (editing == null) Stats(host, settings)
        if (editing == null && settings.perfOverlay) PerformanceOverlay(host)
        if (editing == null && settings.touchDebug) TouchDebug(host, settings)
        if (editing == null && settings.showMenuBall) MenuBall(host, settings, screenW, screenH)
        if (editing == null) PadOverlay(host)
        if (host.menuOpen.value && editing == null) GameMenu(host, settings)

        if (editing != null) {
            val scope = rememberCoroutineScope()
            LayoutEditor(
                layout = editing.layout,
                onSave = { packed ->
                    withContext(Dispatchers.IO) { host.layouts.save(editing.fileName, packed) }
                    scope.launch { host.session.load(editing.fileName) }
                },
                onExit = { host.editing.value = null },
                background = Color(0x55000000),
            )
        }

        host.exited.value?.let { code -> ExitBox(host, code) }
    }
}

/** Controller presets: the "connected" banner at the top and the button prompts at the bottom. */
@Composable
private fun PadOverlay(host: GameActivity) {
    val ps = host.padSession ?: return
    Box(Modifier.fillMaxSize().padding(12.dp)) {
        host.padBanner.value?.let { text ->
            Text(
                text, color = Color.White, style = MaterialTheme.typography.labelLarge,
                modifier = Modifier.align(Alignment.TopCenter).background(Color(0xC0101014), RoundedCornerShape(12.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
        val pad = ps.active
        if (host.padPrompts.value && pad != null && !host.menuOpen.value) {
            dev.verdant.feature.gamepad.PadPrompts(pad.profile, pad.family, host.grabbing.value, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/**
 * Touch debug (Controls settings): a cross where the last touch landed and, top left, that touch
 * in screen pixels and in the game's framebuffer pixels, the last cursor position and event sent
 * to the game, and the surface and framebuffer sizes. Draws only; touches go through it.
 */
@Composable
private fun TouchDebug(host: GameActivity, s: ControlSettings) {
    val touch = host.lastTouch.value
    val density = LocalDensity.current
    if (touch != null) {
        val arm = with(density) { 14.dp.toPx() }
        androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) {
            val c = Color(0xFFFF4081)
            drawLine(c, Offset(touch.x - arm, touch.y), Offset(touch.x + arm, touch.y), strokeWidth = 3f)
            drawLine(c, Offset(touch.x, touch.y - arm), Offset(touch.x, touch.y + arm), strokeWidth = 3f)
        }
    }
    val surface = host.surfaceSize.value
    val game = host.gameSize.value
    val g = touch?.let { host.gamePoint(it.x, it.y) }
    val cursor = host.lastGameCursor.value
    val lines = buildList {
        add("touch " + (touch?.let { "${it.x.toInt()},${it.y.toInt()} px → game ${g!!.x.toInt()},${g.y.toInt()}" } ?: "-"))
        add("cursor sent " + (cursor?.let { "${it.x.toInt()},${it.y.toInt()}" } ?: "-") + " · pointer ${host.pointer.value.x.toInt()},${host.pointer.value.y.toInt()} px")
        add("last event: ${host.lastGameEvent.value.ifBlank { "-" }}")
        add("surface ${surface.width}x${surface.height} → framebuffer ${game.width}x${game.height} · ${s.mouseMode.name.lowercase()} mouse")
    }
    Box(Modifier.fillMaxSize()) {
        Text(
            lines.joinToString("\n"),
            Modifier.align(Alignment.TopCenter).padding(top = 24.dp)
                .background(Color(0x99000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
            color = Color.White, fontSize = 10.sp, fontFamily = FontFamily.Monospace, lineHeight = 12.sp,
        )
    }
}

@Composable
private fun Stats(host: GameActivity, s: ControlSettings) {
    if (!s.showFps && !s.showMemory) return
    var mem by remember { mutableStateOf(0L to 0L) }
    if (s.showMemory) LaunchedEffect(Unit) {
        while (true) { mem = withContext(Dispatchers.Default) { host.memoryMb() }; delay(1000) }
    }
    val parts = buildList {
        if (s.showFps) add(stringResource(R.string.g_fps, host.fps.intValue))
        if (s.showMemory) add(stringResource(R.string.g_memory, mem.first.toInt(), mem.second.toInt()))
    }
    Box(Modifier.fillMaxSize()) {
        Text(
            parts.joinToString("  ·  "),
            Modifier.align(Alignment.TopCenter).padding(top = 4.dp)
                .background(Color(0x66000000), RoundedCornerShape(6.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
            color = Color.White, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
        )
    }
}

/** The draggable round menu button (Zalith's game ball). Its spot is kept as a fraction of the screen. */
@Composable
private fun MenuBall(host: GameActivity, s: ControlSettings, screenW: Int, screenH: Int) {
    val density = LocalDensity.current
    val sizePx = with(density) { 44.dp.toPx() }
    var pos by remember(s.menuBallX, s.menuBallY, screenW, screenH) {
        mutableStateOf(Offset(s.menuBallX * screenW, s.menuBallY * screenH))
    }
    fun clamp(p: Offset) = Offset(p.x.coerceIn(0f, (screenW - sizePx).coerceAtLeast(0f)), p.y.coerceIn(0f, (screenH - sizePx).coerceAtLeast(0f)))
    Box(
        Modifier.offset { IntOffset(clamp(pos).x.roundToInt(), clamp(pos).y.roundToInt()) }
            .size(44.dp)
            .alpha(s.menuBallOpacity.coerceIn(20, 100) / 100f)
            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), CircleShape)
            .pointerInput(screenW, screenH) {
                detectDragGestures(
                    onDragEnd = {
                        val p = clamp(pos)
                        host.updateControls { it.copy(menuBallX = p.x / screenW, menuBallY = p.y / screenH) }
                    },
                ) { change, drag -> change.consume(); pos = clamp(pos + drag) }
            }
            .pointerInput(Unit) { detectTapGestures { host.menuOpen.value = !host.menuOpen.value } },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Menu, stringResource(R.string.g_menu), tint = MaterialTheme.colorScheme.onPrimary) }
}

private enum class MenuPage { GAME, QUICK, SETTINGS }

@Composable
private fun GameMenu(host: GameActivity, s: ControlSettings) {
    var section by rememberSaveable { mutableStateOf<ControlSection?>(null) }
    var quick by rememberSaveable { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    val page = if (quick) MenuPage.QUICK else if (section == null) MenuPage.GAME else MenuPage.SETTINGS
    Box(
        Modifier.fillMaxSize().background(Color(0x66000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { host.menuOpen.value = false },
    ) {
        Surface(
            Modifier.fillMaxHeight().width(380.dp).padding(8.dp)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {},
            shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.surfaceContainer, tonalElevation = 4.dp,
        ) {
            Column {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp)) {
                    Text(host.instanceName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
                    Text(
                        "${host.rendererName} · ${stringResource(R.string.g_fps, host.fps.intValue)}",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Pill(stringResource(R.string.g_section_game), page == MenuPage.GAME, { section = null; quick = false })
                    if (host.quickSettings) Pill(stringResource(dev.verdant.feature.quicksettings.R.string.qs_title), page == MenuPage.QUICK, { quick = true; section = null })
                    ControlSection.entries.forEach { c -> Pill(c.title(), page == MenuPage.SETTINGS && section == c, { section = c; quick = false }) }
                }
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                    val sec = section
                    if (page == MenuPage.QUICK) {
                        dev.verdant.feature.quicksettings.QuickSettingsPanel(host.quickHost)
                    } else if (sec == null) {
                        SettingRow(stringResource(R.string.keyboard), onClick = { host.menuOpen.value = false; host.toggleIme() }, leading = Icons.Keyboard)
                        SettingRow(stringResource(R.string.g_send_text), onClick = { dialog = "text" }, leading = Icons.Text)
                        SettingRow(stringResource(R.string.g_send_key), onClick = { dialog = "key" }, leading = Icons.Keyboard)
                        SettingRow(stringResource(R.string.g_change_layout), host.session.layoutName, onClick = { dialog = "layout" }, leading = Icons.Layers)
                        SettingRow(stringResource(R.string.g_edit_layout), onClick = { host.startEditing() }, leading = Icons.Edit)
                        SettingRow(
                            stringResource(if (host.showLog.value) R.string.g_hide_log else R.string.g_show_log),
                            onClick = { host.showLog.value = !host.showLog.value }, leading = Icons.Logs,
                        )
                        SettingRow(stringResource(R.string.share_log), onClick = { LogShare.share(host, java.io.File(host.gameDir)) }, leading = Icons.Share)
                        SettingRow(stringResource(R.string.g_force_close), onClick = { dialog = "quit" }, leading = Icons.Stop)
                    } else ControlSectionContent(sec, s, host::updateControls, host.gyroAvailable)
                }
            }
        }
    }

    when (dialog) {
        "key" -> KeyPickerDialog(onDismiss = { dialog = null }, launcherEvents = false) { e ->
            val code = ControlEventKeycode.getKeycodeFromEvent(e.key)?.toInt()
            if (code != null) {
                if (e.type == ClickEvent.Type.Key) host.input.tap(code) else host.input.click(code)
            }
        }
        "text" -> SendTextDialog(onDismiss = { dialog = null }) { text -> text.forEach { host.input.char(it) } }
        "layout" -> LayoutChoiceDialog(host, onDismiss = { dialog = null })
        "quit" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.g_force_close)) },
            text = { Text(stringResource(R.string.g_force_close_text)) },
            confirmButton = { TextButton(onClick = { dialog = null; host.quit() }) { Text(stringResource(R.string.g_force_close), color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun LayoutChoiceDialog(host: GameActivity, onDismiss: () -> Unit) {
    var entries by remember { mutableStateOf<List<LayoutEntry>?>(null) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(Unit) { entries = withContext(Dispatchers.IO) { host.layouts.list() } }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.g_change_layout)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                val list = entries.orEmpty().filter { it.problem == null }
                if (entries != null && list.isEmpty()) Text(stringResource(R.string.g_layouts_empty))
                list.forEach { e ->
                    SettingRow(
                        e.name, e.author.ifBlank { null },
                        onClick = { scope.launch { host.session.load(e.fileName); onDismiss() } },
                        leading = if (e.fileName == host.session.layoutName) Icons.Check else Icons.Layers,
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun SendTextDialog(onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.g_send_text)) },
        text = { OutlinedTextField(text, { text = it }, singleLine = true, placeholder = { Text(stringResource(R.string.g_send_text_hint)) }) },
        confirmButton = { TextButton(onClick = { onSend(text); onDismiss() }) { Text(stringResource(R.string.g_send)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun LogPanel(host: GameActivity, textSize: Int) {
    val state = rememberLazyListState()
    LaunchedEffect(host.logLines.size) { if (host.logLines.isNotEmpty()) state.scrollToItem(host.logLines.size - 1) }
    val size = textSize.coerceIn(8, 20)
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxWidth(0.65f).fillMaxSize().padding(8.dp)
            .background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(8.dp),
    ) {
        items(host.logLines) { Text(it, color = Color(0xFFDDDDDD), fontSize = size.sp, fontFamily = FontFamily.Monospace, lineHeight = (size + 2).sp) }
    }
}

@Composable
private fun ExitBox(host: GameActivity, code: Int) {
    Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
        Column(
            Modifier.background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(R.string.g_exited, code), style = MaterialTheme.typography.titleMedium)
            Row {
                TextButton(onClick = { LogShare.share(host, java.io.File(host.gameDir)) }) { Text(stringResource(R.string.share_log)) }
                TextButton(onClick = { host.finish(); host.quit() }) { Text(stringResource(R.string.close)) }
            }
        }
    }
}
