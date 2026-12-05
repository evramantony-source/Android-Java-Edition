package dev.verdant.controls

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.PointerId
import com.movtery.inputmap.keycodes.ControlEventKeycode
import com.movtery.layer_controller.data.HideLayerWhen
import com.movtery.layer_controller.event.ClickEvent
import com.movtery.layer_controller.event.EventHandler
import com.movtery.layer_controller.observable.ObservableControlLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Launcher events a layout button can send (Zalith's LAUNCHER_EVENT_* keys, kept identical for layout compatibility). */
object LauncherEvents {
    const val SWITCH_IME = "launcher.event.switch_ime"
    const val SWITCH_MENU = "launcher.event.switch_menu"
    const val SCROLL_UP = "launcher.event.scroll_up"
    const val SCROLL_UP_SINGLE = "launcher.event.scroll_up.single"
    const val SCROLL_DOWN = "launcher.event.scroll_down"
    const val SCROLL_DOWN_SINGLE = "launcher.event.scroll_down.single"
}

/**
 * The control layer of one game session: the loaded layout, which fingers belong to buttons,
 * and what each button event does.
 */
class ControlSession(
    private val store: LayoutStore,
    private val input: GameInput,
    private val options: McOptions,
    private val scope: CoroutineScope,
    /** Is the game cursor hidden (in game rather than in a menu)? */
    private val grabbing: () -> Boolean,
) {
    var layout by mutableStateOf<ObservableControlLayout?>(null)
        private set
    var layoutName by mutableStateOf("")
        private set
    var hideWhen by mutableStateOf(HideLayerWhen.None)

    /** Fingers owned by a button or by the touch-mouse layer. */
    val occupied: MutableSet<PointerId> = HashSet()
    /** Fingers that started on a button which also turns the camera when dragged. */
    val moveOnly: MutableSet<PointerId> = HashSet()

    var onToggleIme: () -> Unit = {}
    var onToggleMenu: () -> Unit = {}
    var onButton: (pressed: Boolean) -> Unit = {}

    private var scrollJob: Job? = null

    val eventHandler = EventHandler { event, pressed -> onEvent(event, pressed) }

    suspend fun load(name: String) {
        val (file, l) = withContext(Dispatchers.IO) { store.load(name) }
        layout = ObservableControlLayout(l)
        layoutName = file
    }

    fun release(id: PointerId) { occupied -= id; moveOnly -= id }

    fun onEvent(event: ClickEvent, pressed: Boolean) {
        onButton(pressed)
        val key = event.key
        when (event.type) {
            ClickEvent.Type.Key -> sendKey(key, pressed)
            ClickEvent.Type.LauncherEvent -> {
                if (key.startsWith("GLFW_MOUSE_")) return sendKey(key, pressed)
                when (key) {
                    LauncherEvents.SWITCH_IME -> if (pressed) onToggleIme()
                    LauncherEvents.SWITCH_MENU -> if (pressed) onToggleMenu()
                    LauncherEvents.SCROLL_UP_SINGLE -> if (pressed) input.scroll(0.0, 1.0)
                    LauncherEvents.SCROLL_DOWN_SINGLE -> if (pressed) input.scroll(0.0, -1.0)
                    LauncherEvents.SCROLL_UP -> repeatScroll(1.0, pressed)
                    LauncherEvents.SCROLL_DOWN -> repeatScroll(-1.0, pressed)
                }
            }
            ClickEvent.Type.SendText -> if (pressed) sendText(key)
            else -> {} // layer switching is handled inside the layout
        }
    }

    private fun sendKey(name: String, pressed: Boolean) {
        val code = ControlEventKeycode.getKeycodeFromEvent(name)?.toInt() ?: return
        if (name.startsWith("GLFW_MOUSE_")) input.mouseButton(code, pressed) else input.key(code, pressed)
    }

    private fun repeatScroll(dy: Double, pressed: Boolean) {
        scrollJob?.cancel()
        if (!pressed) return
        scrollJob = scope.launch {
            while (true) { input.scroll(0.0, dy); delay(100) }
        }
    }

    /** Types [text] into chat: opens chat first when in game, then presses Enter (Zalith's GameTextSender). */
    fun sendText(text: String) {
        scope.launch {
            if (grabbing()) { input.tap(options.key(McOptions.CHAT, Glfw.KEY_T)); delay(200) }
            text.forEach { c -> input.char(c); delay(8) }
            delay(50)
            input.tap(Glfw.KEY_ENTER)
        }
    }
}
