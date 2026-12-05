package dev.verdant.controls

import android.system.Os
import android.util.Log
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import top.fifthlight.touchcontroller.proxy.client.LauncherProxyClient
import top.fifthlight.touchcontroller.proxy.client.android.transport.UnixSocketTransport
import top.fifthlight.touchcontroller.proxy.message.VibrateMessage

/**
 * Support for the TouchController mod, as in Zalith's ControllerProxy: the mod draws its own
 * touch controls in game and reads the fingers from the launcher over a local socket, whose
 * name the game finds in `TOUCH_CONTROLLER_PROXY_SOCKET`. Only touches and vibration are
 * offered; text input stays with the launcher's keyboard.
 */
object TouchControllerProxy {
    @Volatile
    var client: LauncherProxyClient? = null
        private set

    /** Opens the socket and tells the game where it is. Call before the game starts. */
    fun start(socketName: String, vibrate: () -> Unit): Boolean {
        if (client != null) return true
        return try {
            val transport = UnixSocketTransport(socketName)
            Os.setenv(SOCKET_ENV, socketName, true)
            val c = LauncherProxyClient(transport, emptySet())
            c.vibrationHandler = object : LauncherProxyClient.VibrationHandler {
                override fun vibrate(kind: VibrateMessage.Kind) = vibrate()
            }
            c.run()
            client = c
            true
        } catch (e: Throwable) {
            Log.w("TouchController", "Couldn't start the TouchController proxy", e)
            false
        }
    }

    const val SOCKET_ENV = "TOUCH_CONTROLLER_PROXY_SOCKET"
}

/**
 * Passes fingers that no layout button took to the TouchController mod, as positions from 0 to 1.
 * Upstream's touchControllerTouchModifier.
 */
fun Modifier.touchControllerPointers(client: LauncherProxyClient?): Modifier = if (client == null) this else pointerInput(client) {
    awaitPointerEventScope {
        val active = HashMap<PointerId, Int>()
        var next = 1
        try {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val w = size.width.coerceAtLeast(1).toFloat()
                val h = size.height.coerceAtLeast(1).toFloat()
                for (c in event.changes) {
                    if (c.changedToUpIgnoreConsumed()) {
                        // Always release, even when someone else consumed the lift, or the mod keeps the finger.
                        active.remove(c.id)?.let { client.removePointer(it) }
                        continue
                    }
                    if (c.isConsumed) continue
                    if (c.changedToDownIgnoreConsumed()) {
                        if (c.id !in active) {
                            val id = next++
                            active[c.id] = id
                            client.addPointer(id, c.position.x / w, c.position.y / h)
                        }
                    } else if (c.pressed && event.type == PointerEventType.Move) {
                        active[c.id]?.let { client.addPointer(it, c.position.x / w, c.position.y / h) }
                    }
                }
            }
        } finally {
            if (active.isNotEmpty()) client.clearPointer()
        }
    }
}
