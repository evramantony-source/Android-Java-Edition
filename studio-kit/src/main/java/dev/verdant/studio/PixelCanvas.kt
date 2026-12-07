package dev.verdant.studio

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.min

/**
 * The flat texture editor: one finger paints, two fingers pan and zoom. [area] limits the view to
 * part of the image (one animation frame). Pixels the active layer can't change are dimmed, and
 * the faces of [TextureEditor.layout] are outlined.
 */
@Composable
fun PixelCanvas(
    editor: TextureEditor,
    revision: Int,
    modifier: Modifier = Modifier,
    onPaint: (x: Int, y: Int, start: Boolean) -> Unit,
    onStrokeEnd: () -> Unit,
    description: String = "Texture editor",
) {
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val paint by rememberUpdatedState(onPaint)
    val end by rememberUpdatedState(onStrokeEnd)
    // Mapping of the last frame: origin and pixel size, for touches.
    val map = remember { FloatArray(3) }

    Canvas(
        modifier.semantics { contentDescription = description }.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var painting = true
                var started = false
                var lastSpan = 0f
                var lastC = down.position
                fun at(o: Offset) {
                    val x = floor((o.x - map[0]) / map[2]).toInt(); val y = floor((o.y - map[1]) / map[2]).toInt()
                    val a = editor.frame
                    val gx = x + (a?.x ?: 0); val gy = y + (a?.y ?: 0)
                    if (editor.image.inside(gx, gy) && (a == null || (gx to gy) in a)) { paint(gx, gy, !started); started = true }
                }
                at(down.position)
                while (true) {
                    val e = awaitPointerEvent()
                    val pressed = e.changes.filter { it.pressed }
                    if (pressed.isEmpty()) break
                    if (pressed.size >= 2) {
                        if (painting && started) { end(); started = false }
                        painting = false
                        val c = Offset(pressed.map { it.position.x }.average().toFloat(), pressed.map { it.position.y }.average().toFloat())
                        val span = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y)
                        if (lastSpan > 0f) { zoom = (zoom * span / lastSpan).coerceIn(1f, 12f); pan += c - lastC }
                        lastSpan = span; lastC = c
                    } else if (painting) at(pressed[0].position)
                    e.changes.forEach { it.consume() }
                }
                if (started) end()
            }
        },
    ) {
        @Suppress("UNUSED_EXPRESSION") revision
        val img = editor.image
        val area = editor.frame ?: TexRect(0, 0, img.width, img.height)
        val px = min(size.width / area.w, size.height / area.h) * zoom
        val ox = (size.width - area.w * px) / 2 + pan.x
        val oy = (size.height - area.h * px) / 2 + pan.y
        map[0] = ox; map[1] = oy; map[2] = px
        // Checkerboard under transparent pixels.
        val cell = (px / 2).coerceAtLeast(4f)
        drawRect(Color(0xFF2A2A2A), Offset(ox, oy), Size(area.w * px, area.h * px))
        var cy = 0
        var y = oy
        while (y < oy + area.h * px) {
            var x = ox + if (cy % 2 == 0) 0f else cell
            while (x < ox + area.w * px) { drawRect(Color(0xFF3A3A3A), Offset(x, y), Size(min(cell, ox + area.w * px - x), min(cell, oy + area.h * px - y))); x += cell * 2 }
            y += cell; cy++
        }
        val bmp = Png.toBitmap(img)
        drawImage(bmp.asImageBitmap(), srcOffset = IntOffset(area.x, area.y), srcSize = IntSize(area.w, area.h),
            dstOffset = IntOffset(ox.toInt(), oy.toInt()), dstSize = IntSize((area.w * px).toInt(), (area.h * px).toInt()), filterQuality = FilterQuality.None)
        bmp.recycle()
        // Dim what the active layer can't change; outline faces.
        editor.layout?.let { l ->
            for (yy in 0 until area.h) for (xx in 0 until area.w) {
                val gx = area.x + xx; val gy = area.y + yy
                if (!editor.editable(gx, gy)) drawRect(Color(0x99000000), Offset(ox + xx * px, oy + yy * px), Size(px, px))
            }
            for (b in l.boxes) for (f in Face.entries) {
                val r = b.rect(f)
                if (b.overlay != (editor.layer == Layer.OVERLAY)) continue
                drawRect(Color(0x66FFFFFF), Offset(ox + (r.x - area.x) * px, oy + (r.y - area.y) * px), Size(r.w * px, r.h * px), style = Stroke(1f))
            }
        }
        if (px >= 10f) { // pixel grid when zoomed in
            for (i in 0..area.w) drawLine(Color(0x22FFFFFF), Offset(ox + i * px, oy), Offset(ox + i * px, oy + area.h * px))
            for (i in 0..area.h) drawLine(Color(0x22FFFFFF), Offset(ox, oy + i * px), Offset(ox + area.w * px, oy + i * px))
        }
    }
}
