package dev.verdant.studio

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import kotlin.math.hypot

enum class Motion(val swing: Float, val speed: Float) { STILL(0f, 0f), WALK(30f, 5f), RUN(55f, 10f) }

/**
 * The 3D player (or cape) model. One finger turns it, two fingers zoom. With [onPaint] set, one
 * finger paints instead: it reports the texture and pixel under the finger ([layer] picks which
 * layer can be hit), and two fingers turn and zoom.
 *
 * Drawn as one triangle list per frame into an offscreen bitmap (software canvas: hardware
 * drawVertices needs Android 10, this works from 8.0).
 */
@Composable
fun ModelView(
    parts: List<PlayerModel.Part>,
    textures: List<PixelImage?>,
    revision: Int,
    modifier: Modifier = Modifier,
    motion: Motion = Motion.STILL,
    showOverlay: Boolean = true,
    layer: Layer? = null,
    onPaint: ((texture: Int, x: Int, y: Int, start: Boolean) -> Unit)? = null,
    onStrokeEnd: () -> Unit = {},
    description: String = "3D model",
) {
    var yaw by remember { mutableFloatStateOf(25f) }
    var pitch by remember { mutableFloatStateOf(10f) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var phase by remember { mutableFloatStateOf(0f) }
    // The last frame's quads, for hit-testing touches (not state: written while drawing).
    val quads = remember { arrayOf<List<PlayerModel.Quad>>(emptyList()) }
    val paint by rememberUpdatedState(onPaint)
    val end by rememberUpdatedState(onStrokeEnd)
    val bitmapHolder = remember { arrayOfNulls<Bitmap>(1) }

    LaunchedEffect(motion) {
        if (motion == Motion.STILL) { phase = 0f; return@LaunchedEffect }
        var last = 0L
        while (true) withFrameNanos { t -> if (last != 0L) phase += (t - last) / 1e9f * motion.speed; last = t }
    }

    Box(modifier.semantics { contentDescription = description }) {
        Canvas(
            Modifier.matchParentSize().pointerInput(onPaint != null, layer) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var painting = paint != null
                    var started = false
                    var lastCentroid = down.position
                    var lastSpan = 0f
                    fun paintAt(o: Offset) {
                        val q = PlayerModel.hit(quads[0], o.x, o.y, layer?.let { it == Layer.OVERLAY }) ?: return
                        paint?.invoke(q.texture, q.tx, q.ty, !started); started = true
                    }
                    if (painting) paintAt(down.position)
                    while (true) {
                        val e = awaitPointerEvent()
                        val pressed = e.changes.filter { it.pressed }
                        if (pressed.isEmpty()) break
                        if (pressed.size >= 2) {
                            if (painting && started) { end(); started = false }
                            painting = false
                            val c = Offset(pressed.map { it.position.x }.average().toFloat(), pressed.map { it.position.y }.average().toFloat())
                            val span = hypot(pressed[0].position.x - pressed[1].position.x, pressed[0].position.y - pressed[1].position.y)
                            if (lastSpan > 0f) {
                                zoom = (zoom * span / lastSpan).coerceIn(0.5f, 4f)
                                yaw += (c.x - lastCentroid.x) * 0.5f
                                pitch = (pitch + (c.y - lastCentroid.y) * 0.5f).coerceIn(-89f, 89f)
                            }
                            lastSpan = span; lastCentroid = c
                        } else {
                            val ch = pressed[0]
                            lastSpan = 0f
                            if (painting) paintAt(ch.position)
                            else if (ch.positionChanged()) {
                                val d = ch.position - ch.previousPosition
                                yaw += d.x * 0.6f
                                pitch = (pitch + d.y * 0.6f).coerceIn(-89f, 89f)
                            }
                            lastCentroid = ch.position
                        }
                        e.changes.forEach { it.consume() }
                    }
                    if (started) end()
                }
            },
        ) {
            @Suppress("UNUSED_EXPRESSION") revision // redraw when the texture changes
            val view = PlayerModel.View(yaw, pitch, zoom, phase, motion.swing, showOverlay, hitOverlay = layer == Layer.OVERLAY)
            val q = PlayerModel.project(parts, textures, view, size.width, size.height)
            quads[0] = q
            val w = size.width.toInt().coerceAtLeast(1); val h = size.height.toInt().coerceAtLeast(1)
            val bmp = bitmapHolder[0]?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { bitmapHolder[0]?.recycle(); bitmapHolder[0] = it }
            render(bmp, q)
            drawImage(bmp.asImageBitmap())
        }
    }
}

/** A still picture of the model (library thumbnails, widgets). */
fun renderModel(parts: List<PlayerModel.Part>, textures: List<PixelImage?>, width: Int, height: Int, view: PlayerModel.View = PlayerModel.View()): Bitmap {
    val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    render(bmp, PlayerModel.project(parts, textures, view, width.toFloat(), height.toFloat()))
    return bmp
}

/** Draws [quads] (already back to front) into [bmp] with one drawVertices call. */
internal fun render(bmp: Bitmap, quads: List<PlayerModel.Quad>) {
    bmp.eraseColor(0)
    val visible = quads.filter { !it.hidden }
    if (visible.isEmpty()) return
    val canvas = android.graphics.Canvas(bmp)
    val paint = android.graphics.Paint()
    // drawVertices indexes with shorts: draw in chunks of at most 8000 quads (32000 vertices).
    for (chunk in visible.chunked(8000)) {
        val verts = FloatArray(chunk.size * 8)
        val colors = IntArray(chunk.size * 4)
        val idx = ShortArray(chunk.size * 6)
        chunk.forEachIndexed { i, q ->
            for (k in 0 until 4) { verts[i * 8 + k * 2] = q.xs[k]; verts[i * 8 + k * 2 + 1] = q.ys[k]; colors[i * 4 + k] = q.color }
            val b = (i * 4).toShort()
            idx[i * 6] = b; idx[i * 6 + 1] = (b + 1).toShort(); idx[i * 6 + 2] = (b + 2).toShort()
            idx[i * 6 + 3] = b; idx[i * 6 + 4] = (b + 2).toShort(); idx[i * 6 + 5] = (b + 3).toShort()
        }
        canvas.drawVertices(android.graphics.Canvas.VertexMode.TRIANGLES, verts.size, verts, 0, null, 0, colors, 0, idx, 0, idx.size, paint)
    }
}
