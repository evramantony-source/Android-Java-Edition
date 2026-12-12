package dev.verdant.controls

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.verdant.core.model.ControlSettings
import dev.verdant.core.model.MouseMode
import dev.verdant.core.model.TouchBlock
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** Two fingers that go down within this many ms of each other start a scroll. */
private const val SCROLL_PAIR_MS = 150L

private class Touch(val start: Offset, val downTime: Long, val moveOnly: Boolean) {
    var dragging = false
    var longPressed = false
    var timer: Job? = null
}

/**
 * The screen area outside the layout's buttons (Zalith's touchpad layer).
 *
 * In game (cursor hidden), dragging turns the camera. With gestures on, a tap presses
 * [ControlSettings.gestureTap] and a long press holds [ControlSettings.gestureLongPress].
 * In menus, a virtual pointer follows [ControlSettings.mouseMode]; two fingers scroll.
 * Fingers that started on a button the layout marks as "move only" just turn the camera.
 */
@Composable
fun TouchMouseLayer(
    settings: ControlSettings,
    grabbing: Boolean,
    input: GameInput,
    pointer: MutableState<Offset>,
    isMoveOnlyPointer: (PointerId) -> Boolean,
    onOccupiedPointer: (PointerId) -> Unit,
    onReleasePointer: (PointerId) -> Unit,
    onTouch: () -> Unit,
    onLongPress: () -> Unit,
    modifier: Modifier = Modifier,
    /** Where this layer's top left is on the overlay (it can sit inside the safe area). */
    origin: Offset = Offset.Zero,
    /** The overlay's size, which the pointer stays inside; this layer's own size when null. */
    area: androidx.compose.ui.unit.IntSize? = null,
) {
    val s by rememberUpdatedState(settings)
    val at by rememberUpdatedState(origin)
    val room by rememberUpdatedState(area)
    val currentInput by rememberUpdatedState(input)
    val moveOnly by rememberUpdatedState(isMoveOnlyPointer)
    val occupy by rememberUpdatedState(onOccupiedPointer)
    val release by rememberUpdatedState(onReleasePointer)
    val touched by rememberUpdatedState(onTouch)
    val buzz by rememberUpdatedState(onLongPress)

    Box(
        modifier.pointerInput(grabbing) {
            val slop = viewConfiguration.touchSlop
            val scrollStep = 40.dp.toPx()
            coroutineScope {
                val touches = HashMap<PointerId, Touch>()
                var active: PointerId? = null
                val scrollPair = HashSet<PointerId>()
                var scrollRest = 0f

                fun bounds(p: Offset): Offset {
                    val w = room?.width ?: size.width
                    val h = room?.height ?: size.height
                    return Offset(p.x.coerceIn(0f, w.toFloat()), p.y.coerceIn(0f, h.toFloat()))
                }

                fun movePointer(to: Offset) {
                    pointer.value = bounds(to)
                    currentInput.cursor(pointer.value.x, pointer.value.y)
                }

                fun endAll() {
                    touches.forEach { (id, t) ->
                        t.timer?.cancel()
                        if (t.longPressed) {
                            val b = if (grabbing) s.gestureLongPress.glfw else Glfw.MOUSE_LEFT
                            currentInput.mouseButton(b, false)
                        }
                        if (!t.moveOnly) release(id)
                    }
                    touches.clear(); active = null; scrollPair.clear(); scrollRest = 0f
                }

                try {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            for (c in event.changes) {
                                if (c.type != PointerType.Touch && c.type != PointerType.Stylus) continue
                                val id = c.id
                                if (c.changedToDownIgnoreConsumed()) {
                                    if (moveOnly(id)) {
                                        touches[id] = Touch(c.position, c.uptimeMillis, moveOnly = true)
                                        continue
                                    }
                                    if (c.isConsumed) continue // a layout button has it
                                    if (blocked(s.mouseTouchBlock, c.position.x, size.width)) continue
                                    touched()
                                    val first = active?.let { touches[it] }
                                    if (active == null) {
                                        val t = Touch(c.position, c.uptimeMillis, moveOnly = false)
                                        touches[id] = t; active = id; occupy(id)
                                        val holdMs = when {
                                            grabbing && s.gestures -> s.gestureLongPressMs.toLong()
                                            !grabbing && s.mouseMode == MouseMode.SLIDE && s.mouseClick -> s.mouseLongPressMs.toLong()
                                            else -> 0L
                                        }
                                        if (holdMs > 0) t.timer = launch {
                                            delay(holdMs)
                                            if (!t.dragging && touches[id] === t) {
                                                t.longPressed = true
                                                currentInput.mouseButton(if (grabbing) s.gestureLongPress.glfw else Glfw.MOUSE_LEFT, true)
                                                buzz()
                                            }
                                        }
                                        if (!grabbing && s.mouseMode == MouseMode.CLICK) movePointer(c.position + at)
                                    } else if (!grabbing && s.scrollGesture && scrollPair.isEmpty() && first != null &&
                                        !first.moveOnly && !first.dragging && !first.longPressed && c.uptimeMillis - first.downTime <= SCROLL_PAIR_MS
                                    ) {
                                        first.timer?.cancel(); first.dragging = true
                                        touches[id] = Touch(c.position, c.uptimeMillis, moveOnly = false); occupy(id)
                                        scrollPair += active!!; scrollPair += id
                                    }
                                    c.consume()
                                    continue
                                }

                                val t = touches[id] ?: continue
                                if (c.changedToUpIgnoreConsumed()) {
                                    t.timer?.cancel()
                                    touches.remove(id)
                                    when {
                                        t.moveOnly -> {}
                                        id in scrollPair -> { scrollPair.clear(); scrollRest = 0f }
                                        id == active -> {
                                            if (grabbing) {
                                                if (t.longPressed) currentInput.mouseButton(s.gestureLongPress.glfw, false)
                                                else if (s.gestures && !t.dragging) currentInput.click(s.gestureTap.glfw)
                                            } else when (s.mouseMode) {
                                                MouseMode.SLIDE -> {
                                                    if (t.longPressed) currentInput.mouseButton(Glfw.MOUSE_LEFT, false)
                                                    else if (s.mouseClick && !t.dragging) { movePointer(pointer.value); currentInput.click(Glfw.MOUSE_LEFT) }
                                                }
                                                MouseMode.CLICK -> {
                                                    if (t.longPressed) currentInput.mouseButton(Glfw.MOUSE_LEFT, false)
                                                    else { movePointer(c.position + at); currentInput.click(Glfw.MOUSE_LEFT) }
                                                }
                                            }
                                        }
                                    }
                                    if (id == active) active = null
                                    if (!t.moveOnly) release(id)
                                    c.consume()
                                    continue
                                }

                                val delta = c.positionChange()
                                if (delta == Offset.Zero || (c.isConsumed && !t.moveOnly)) continue
                                if (!t.dragging && (c.position - t.start).getDistance() > slop) {
                                    t.dragging = true
                                    if (!t.longPressed) t.timer?.cancel()
                                }
                                when {
                                    id in scrollPair -> {
                                        // Average of both fingers; one step per 40 dp.
                                        scrollRest += delta.y / scrollPair.size / scrollStep
                                        val steps = scrollRest.toInt()
                                        if (steps != 0) { currentInput.scroll(0.0, steps.toDouble()); scrollRest -= steps }
                                    }
                                    grabbing -> {
                                        val k = s.captureSensitivity / 100f
                                        currentInput.cursorDelta(delta.x * k, delta.y * k)
                                    }
                                    t.moveOnly -> movePointer(pointer.value + delta * (s.cursorSensitivity / 100f))
                                    s.mouseMode == MouseMode.SLIDE -> {
                                        if (!s.mouseClick || t.dragging || t.longPressed) movePointer(pointer.value + delta * (s.cursorSensitivity / 100f))
                                    }
                                    else -> {
                                        if (!t.longPressed && t.dragging) { t.longPressed = true; currentInput.mouseButton(Glfw.MOUSE_LEFT, true) }
                                        movePointer(c.position + at)
                                    }
                                }
                                c.consume()
                            }
                            if (event.changes.none { it.pressed }) endAll()
                        }
                    }
                } finally {
                    endAll()
                }
            }
        },
    )
}

/** The virtual mouse pointer: a white arrow with a dark outline whose tip is the hotspot. */
@Composable
fun MousePointer(position: Offset, sizeDp: Int, modifier: Modifier = Modifier) {
    Canvas(
        modifier.offset { IntOffset(position.x.roundToInt(), position.y.roundToInt()) }.size(sizeDp.dp),
    ) {
        val w = size.width
        val h = size.height
        val arrow = Path().apply {
            moveTo(0f, 0f)
            lineTo(0f, h * 0.86f)
            lineTo(w * 0.24f, h * 0.66f)
            lineTo(w * 0.40f, h)
            lineTo(w * 0.54f, h * 0.94f)
            lineTo(w * 0.39f, h * 0.61f)
            lineTo(w * 0.68f, h * 0.61f)
            close()
        }
        drawPath(arrow, Color.White)
        drawPath(arrow, Color(0xFF111111), style = Stroke(width = abs(w) * 0.07f, join = StrokeJoin.Round))
    }
}

/** Does [mode] block a mouse touch starting at [x] on a screen [width] wide? Pure, for tests. */
fun blocked(mode: TouchBlock, x: Float, width: Int): Boolean = when (mode) {
    TouchBlock.NONE -> false
    TouchBlock.LEFT -> x < width / 2f
    TouchBlock.RIGHT -> x >= width / 2f
}
