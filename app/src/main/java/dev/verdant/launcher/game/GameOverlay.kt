package dev.verdant.launcher.game

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.verdant.engine.api.InputEvent
import dev.verdant.engine.api.Keys
import dev.verdant.launcher.R
import dev.verdant.launcher.util.LogShare

/** Minimal Phase-1 on-screen controls. Replaced by the layout-based control system in Phase 5. */
@Composable
internal fun GameOverlay(host: GameActivity) {
    var keyboard by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        if (host.showLog.value) LogPanel(host)

        Row(Modifier.align(Alignment.TopEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyChip("Esc") { host.tapKey(Keys.ESCAPE) }
            KeyChip("T") { host.tapKey(Keys.T) }
            KeyChip("/") { host.tapKey(Keys.SLASH) }
            KeyChip("F3") { host.tapKey(Keys.F3) }
            KeyChip("F5") { host.tapKey(Keys.F5) }
            KeyChip("⌨") { keyboard = true }
            KeyChip(stringResource(R.string.log)) { host.showLog.value = !host.showLog.value }
        }

        if (host.grabbing.value) {
            // Movement pad, bottom-left.
            Column(Modifier.align(Alignment.BottomStart).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                HoldKey("W", Keys.W, host)
                Row { HoldKey("A", Keys.A, host); HoldKey("S", Keys.S, host); HoldKey("D", Keys.D, host) }
            }
            Column(Modifier.align(Alignment.BottomEnd).padding(24.dp), horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { HoldKey("Q", Keys.Q, host); HoldKey("E", Keys.E, host) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { HoldKey("⇧", Keys.LEFT_SHIFT, host); HoldKey("⎵", Keys.SPACE, host, big = true) }
            }
        }

        host.exited.value?.let { code ->
            Box(Modifier.align(Alignment.Center).background(MaterialTheme.colorScheme.surface, RoundedCornerShape(16.dp)).padding(20.dp)) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Game exited (code $code)", style = MaterialTheme.typography.titleMedium)
                    Row {
                        TextButton(onClick = { LogShare.share(host, java.io.File(host.gameDir)) }) { Text(stringResource(R.string.share_log)) }
                        TextButton(onClick = { host.finish(); host.quit() }) { Text("Close") }
                    }
                }
            }
        }
    }
    if (keyboard) TextDialog(onDismiss = { keyboard = false }) { text ->
        text.forEach { host.send(InputEvent.Text(it)) }
    }
}

@Composable
private fun LogPanel(host: GameActivity) {
    val state = rememberLazyListState()
    LaunchedEffect(host.logLines.size) { if (host.logLines.isNotEmpty()) state.scrollToItem(host.logLines.size - 1) }
    LazyColumn(
        state = state,
        modifier = Modifier.fillMaxWidth(0.65f).fillMaxSize().padding(8.dp)
            .background(Color(0xCC000000), RoundedCornerShape(12.dp)).padding(8.dp),
    ) {
        items(host.logLines) { Text(it, color = Color(0xFFDDDDDD), fontSize = 10.sp, fontFamily = FontFamily.Monospace, lineHeight = 12.sp) }
    }
}

@Composable
private fun KeyChip(label: String, onTap: () -> Unit) {
    Box(
        Modifier.background(Color(0x88000000), RoundedCornerShape(10.dp))
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(); onTap(); while (true) { val e = awaitPointerEvent(); if (e.changes.all { !it.pressed }) break } } }
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) { Text(label, color = Color.White, fontSize = 13.sp) }
}

@Composable
private fun HoldKey(label: String, key: Int, host: GameActivity, big: Boolean = false) {
    Box(
        Modifier.padding(3.dp).size(if (big) 96.dp else 56.dp, 56.dp)
            .background(Color(0x66000000), RoundedCornerShape(12.dp))
            .pointerInput(key) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    host.send(InputEvent.Key(key, true))
                    while (true) { val e = awaitPointerEvent(); e.changes.forEach { it.consume() }; if (e.changes.all { !it.pressed }) break }
                    host.send(InputEvent.Key(key, false))
                }
            },
        contentAlignment = Alignment.Center,
    ) { Text(label, color = Color.White, fontSize = 16.sp) }
}

@Composable
private fun TextDialog(onDismiss: () -> Unit, onSend: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.keyboard)) },
        text = { OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSend(text); onDismiss() }) { Text("Send") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
