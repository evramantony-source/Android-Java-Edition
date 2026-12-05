package dev.verdant.controls

import top.fifthlight.touchcontroller.proxy.client.LauncherProxyClient
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import com.movtery.layer_controller.ControlBoxLayout
import com.movtery.layer_controller.data.HideLayerWhen
import dev.verdant.core.model.ControlSettings

/**
 * Everything drawn over the game for input: the layout's buttons, the touch-mouse area under
 * them, the hotbar zone and the virtual pointer.
 *
 * [gameScale] is game pixels per screen pixel; [gameSize] the game's resolution.
 */
@Composable
fun ControlOverlay(
    session: ControlSession,
    settings: ControlSettings,
    grabbing: Boolean,
    input: GameInput,
    options: McOptions,
    gameScale: Float,
    gameScaleY: Float = gameScale,
    gameSize: IntSize,
    pointer: MutableState<Offset>,
    onVibrate: () -> Unit,
    modifier: Modifier = Modifier,
    /** The TouchController mod's proxy, when the instance uses it. */
    touchProxy: LauncherProxyClient? = null,
) {
    BoxWithConstraints(modifier.fillMaxSize()) {
        val screen = IntSize(constraints.maxWidth, constraints.maxHeight)
        // The game centres its cursor when it shows a menu; so does the virtual pointer.
        LaunchedEffect(grabbing, screen) {
            if (!grabbing) {
                pointer.value = Offset(screen.width / 2f, screen.height / 2f)
                input.cursor(pointer.value.x, pointer.value.y)
            }
        }
        val mouse: @Composable () -> Unit = {
            TouchMouseLayer(
                settings = settings,
                grabbing = grabbing,
                input = input,
                pointer = pointer,
                isMoveOnlyPointer = { it in session.moveOnly },
                onOccupiedPointer = { session.occupied += it },
                onReleasePointer = { session.release(it) },
                onTouch = { if (session.hideWhen != HideLayerWhen.None) session.hideWhen = HideLayerWhen.None },
                onLongPress = onVibrate,
                modifier = Modifier.fillMaxSize().touchControllerPointers(touchProxy),
            )
        }
        val layout = session.layout
        if (layout == null) mouse()
        else ControlBoxLayout(
            modifier = Modifier.fillMaxSize(),
            observedLayout = layout,
            eventHandler = session.eventHandler,
            isCursorGrabbing = grabbing,
            checkOccupiedPointers = { it in session.occupied },
            opacity = { settings.opacity.coerceIn(0, 100) / 100f },
            markPointerAsMoveOnly = { session.moveOnly += it },
            onOccupiedPointer = { session.occupied += it },
            onReleasePointer = { session.release(it) },
            hideLayerWhen = session.hideWhen,
            isDark = true,
        ) { mouse() }

        if (grabbing && gameSize.width > 0) HotbarZone(
            settings = settings,
            screen = screen,
            gameScale = gameScale,
            gameScaleY = gameScaleY,
            options = options,
            gameWidth = gameSize.width,
            gameHeight = gameSize.height,
            input = input,
            onOccupiedPointer = { session.occupied += it },
            onReleasePointer = { session.release(it) },
            onLongPress = onVibrate,
        )
        if (!grabbing && !settings.hideMouse) MousePointer(pointer.value, settings.mouseSize)
    }
}
