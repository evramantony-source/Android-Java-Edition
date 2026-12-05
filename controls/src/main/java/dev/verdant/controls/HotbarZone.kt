package dev.verdant.controls

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import dev.verdant.core.model.ControlSettings
import dev.verdant.core.model.HotbarRule
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Hotbar size in screen pixels, or null when there's no touch zone. Pure, for tests. */
fun hotbarSize(
    rule: HotbarRule, screen: IntSize, gameScale: Float, guiScale: Int, widthPermille: Int, heightPermille: Int,
    gameScaleY: Float = gameScale,
): IntSize? = when (rule) {
    HotbarRule.OFF -> null
    // The game draws 9 slots of 20 GUI pixels; one GUI pixel is guiScale game pixels.
    HotbarRule.AUTO -> {
        // A custom game resolution can scale x and y differently.
        IntSize((guiScale * 20 * 9 / gameScale).toInt(), (guiScale * 20 / gameScaleY).toInt())
    }
    HotbarRule.CUSTOM -> IntSize(screen.width * widthPermille / 1000, screen.height * heightPermille / 1000)
}

/** Slot 0–8 under [x] in a hotbar [width] pixels wide. */
fun hotbarSlot(x: Float, width: Int): Int = (x / (width / 9f)).toInt().coerceIn(0, 8)

/**
 * Touch zone over the game's hotbar while the cursor is hidden (Zalith's MinecraftHotbar):
 * tap or slide selects a slot, double tap swaps hands, long press drops the item. Keys follow
 * the player's own bindings in options.txt.
 */
@Composable
fun BoxScope.HotbarZone(
    settings: ControlSettings,
    screen: IntSize,
    gameScale: Float,
    gameScaleY: Float,
    options: McOptions,
    gameWidth: Int,
    gameHeight: Int,
    input: GameInput,
    onOccupiedPointer: (PointerId) -> Unit,
    onReleasePointer: (PointerId) -> Unit,
    onLongPress: () -> Unit,
) {
    val size = hotbarSize(settings.hotbar, screen, gameScale, options.guiScale(gameWidth, gameHeight), settings.hotbarWidth, settings.hotbarHeight, gameScaleY) ?: return
    if (size.width <= 0 || size.height <= 0) return
    val s by rememberUpdatedState(settings)
    val currentInput by rememberUpdatedState(input)
    val buzz by rememberUpdatedState(onLongPress)
    val occupy by rememberUpdatedState(onOccupiedPointer)
    val release by rememberUpdatedState(onReleasePointer)
    val density = LocalDensity.current
    Box(
        Modifier.align(Alignment.BottomCenter)
            .size(with(density) { size.width.toDp() }, with(density) { size.height.toDp() })
            .pointerInput(size) {
                coroutineScope {
                    var lastTapSlot = -1
                    var lastTapTime = 0L
                    val slots = HashMap<PointerId, Int>()
                    val timers = HashMap<PointerId, Job>()
                    fun slotKey(i: Int) = options.key(McOptions.HOTBAR[i].first, McOptions.HOTBAR[i].second)
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent()
                            for (c in event.changes) {
                                val id = c.id
                                when {
                                    c.changedToDownIgnoreConsumed() -> {
                                        val slot = hotbarSlot(c.position.x, size.width)
                                        slots[id] = slot; occupy(id)
                                        currentInput.tap(slotKey(slot))
                                        if (s.hotbarDoubleTap && slot == lastTapSlot && c.uptimeMillis - lastTapTime < 300) {
                                            currentInput.tap(options.key(McOptions.SWAP_HANDS, Glfw.KEY_F))
                                            lastTapSlot = -1
                                        } else { lastTapSlot = slot; lastTapTime = c.uptimeMillis }
                                        if (s.hotbarLongPress) timers[id] = launch {
                                            delay(s.hotbarLongPressMs.toLong())
                                            if (slots[id] == slot) { currentInput.tap(options.key(McOptions.DROP, Glfw.KEY_Q)); buzz() }
                                        }
                                    }
                                    c.changedToUpIgnoreConsumed() -> {
                                        timers.remove(id)?.cancel(); slots.remove(id); release(id)
                                    }
                                    else -> {
                                        val old = slots[id] ?: continue
                                        val now = hotbarSlot(c.position.x, size.width)
                                        if (now != old) { slots[id] = now; timers.remove(id)?.cancel(); currentInput.tap(slotKey(now)) }
                                    }
                                }
                                c.consume()
                            }
                        }
                    }
                }
            },
    )
}
