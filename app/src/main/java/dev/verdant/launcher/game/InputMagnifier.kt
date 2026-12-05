package dev.verdant.launcher.game

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.verdant.launcher.R
import dev.verdant.ui.components.Icons
import kotlinx.coroutines.delay

/**
 * When the keyboard covers most of the game, shows a zoomed copy of the game above it so the
 * player sees the chat or sign they're typing into (Zalith's InputMagnifier). Drag to move,
 * pinch to zoom; the close button hides it until the keyboard opens again.
 */
@Composable
internal fun InputMagnifier(host: GameActivity, autoShow: Boolean) {
    val density = LocalDensity.current
    val imeBottom = WindowInsets.ime.getBottom(density)
    val ime = host.imeShowing.value
    var shown by remember { mutableStateOf(false) }
    var dismissed by remember { mutableStateOf(false) }
    LaunchedEffect(ime) { if (!ime) { shown = false; dismissed = false } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val screenW = constraints.maxWidth
        val screenH = constraints.maxHeight
        val covers = ime && screenH > 0 && imeBottom > screenH / 3
        LaunchedEffect(covers, autoShow) { if (covers && autoShow && !dismissed) shown = true }
        if (!covers) return@BoxWithConstraints
        val above = with(density) { (screenH - imeBottom).coerceAtLeast(0).toDp() }
        Box(Modifier.fillMaxWidth().height(above)) {
            if (shown) MagnifierWindow(host, screenW, screenH, Modifier.align(Alignment.Center)) { shown = false; dismissed = true }
            else IconButton(
                onClick = { shown = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp).size(40.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)),
            ) { Icon(Icons.Search, stringResource(R.string.g_magnifier_show), tint = Color.White) }
        }
    }
}

@Composable
private fun MagnifierWindow(host: GameActivity, screenW: Int, screenH: Int, modifier: Modifier, onClose: () -> Unit) {
    var zoom by remember { mutableFloatStateOf(2f) }
    // Centre of the magnified area, 0–1 across the game. The chat line is at the bottom left.
    var centre by remember { mutableStateOf(Offset(0.25f, 0.95f)) }
    var frame by remember { mutableIntStateOf(0) }
    val bitmap = remember(screenW, screenH) {
        Bitmap.createBitmap((screenW / 2).coerceAtLeast(2), (screenH / 2).coerceAtLeast(2), Bitmap.Config.ARGB_8888)
    }
    LaunchedEffect(bitmap) {
        while (true) {
            if (host.captureFrame(bitmap)) frame++
            delay(100)
        }
    }
    val image = remember(bitmap) { bitmap.asImageBitmap() }

    Surface(
        modifier.padding(vertical = 12.dp).fillMaxWidth(0.6f).fillMaxHeight(),
        shape = RoundedCornerShape(12.dp), color = Color.Black, shadowElevation = 6.dp,
    ) {
        Box {
            Canvas(
                Modifier.fillMaxSize().pointerInput(screenW, screenH) {
                    detectTransformGestures { _, pan, gestureZoom, _ ->
                        zoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                        centre = Offset(
                            (centre.x - pan.x / zoom / screenW).coerceIn(0f, 1f),
                            (centre.y - pan.y / zoom / screenH).coerceIn(0f, 1f),
                        )
                    }
                },
            ) {
                @Suppress("UNUSED_EXPRESSION") frame // redraw on every new frame
                val (src, srcSize) = magnifierSource(
                    IntSize(bitmap.width, bitmap.height), IntSize(screenW, screenH),
                    IntSize(size.width.toInt(), size.height.toInt()), zoom, centre,
                )
                drawImage(image, srcOffset = src, srcSize = srcSize, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            }
            IconButton(onClick = onClose, modifier = Modifier.align(Alignment.TopEnd).padding(4.dp).size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f))) {
                Icon(Icons.Close, stringResource(R.string.g_magnifier_hide), tint = Color.White, modifier = Modifier.size(18.dp))
            }
        }
    }
}

/**
 * The part of a [bitmap]-sized copy of a [screen]-sized game that fills a [window] at [zoom],
 * centred on [centre] (0–1) but kept inside the frame. Pure, for tests.
 */
internal fun magnifierSource(bitmap: IntSize, screen: IntSize, window: IntSize, zoom: Float, centre: Offset): Pair<IntOffset, IntSize> {
    val k = bitmap.width / screen.width.coerceAtLeast(1).toFloat()
    val w = (window.width / zoom * k).toInt().coerceIn(1, bitmap.width)
    val h = (window.height / zoom * k).toInt().coerceIn(1, bitmap.height)
    val x = (centre.x * bitmap.width - w / 2f).toInt().coerceIn(0, bitmap.width - w)
    val y = (centre.y * bitmap.height - h / 2f).toInt().coerceIn(0, bitmap.height - h)
    return IntOffset(x, y) to IntSize(w, h)
}
