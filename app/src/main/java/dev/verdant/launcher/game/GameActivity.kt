package dev.verdant.launcher.game

import dev.verdant.controls.TouchControllerProxy
import top.fifthlight.touchcontroller.proxy.client.LauncherProxyClient
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.IntSize
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.movtery.layer_controller.data.HideLayerWhen
import dev.verdant.controls.AndroidKeys
import dev.verdant.controls.ControlSession
import dev.verdant.controls.GameInput
import dev.verdant.controls.GamepadInput
import dev.verdant.controls.GyroAim
import dev.verdant.controls.ImeInputView
import dev.verdant.controls.LayoutStore
import dev.verdant.controls.McOptions
import dev.verdant.controls.Modifiers
import dev.verdant.core.settings.ControlSettingsStore
import dev.verdant.engine.ZalithEngine
import com.movtery.zalithlauncher.bridge.ZLNativeInvoker
import dev.verdant.ui.util.Folders
import dev.verdant.feature.controls.EditingLayout
import dev.verdant.core.model.ControlSettings
import com.movtery.layer_controller.observable.ObservableControlLayout
import android.widget.Toast
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import dev.verdant.engine.api.GameCallbacks
import dev.verdant.engine.api.InputEvent
import dev.verdant.engine.api.Keys
import dev.verdant.engine.api.LaunchRequest
import dev.verdant.launcher.BuildConfig
import dev.verdant.launcher.R
import dev.verdant.ui.theme.VerdantTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Hosts the game surface in the :game process, with the control layer on top: layout buttons,
 * touch mouse, hotbar, physical mouse and keyboard, controllers, gyroscope and the soft keyboard.
 */
class GameActivity : ComponentActivity(), TextureView.SurfaceTextureListener {
    private lateinit var engine: ZalithEngine
    private lateinit var request: LaunchRequest
    private lateinit var textureView: TextureView
    private lateinit var root: FrameLayout
    private var started = false
    private var scaleX = 1f
    private var scaleY = 1f

    internal val logLines = mutableStateListOf<String>()
    internal val showLog = mutableStateOf(true)
    internal val grabbing = mutableStateOf(false)
    internal val exited = mutableStateOf<Int?>(null)
    internal val gameSize = mutableStateOf(IntSize.Zero)
    internal val pointer = mutableStateOf(Offset.Zero)
    internal val menuOpen = mutableStateOf(false)
    internal val imeShowing = mutableStateOf(false)
    internal val fps = mutableIntStateOf(0)
    /** The layout open in the in-game editor, or null. */
    internal val editing = mutableStateOf<EditingLayout?>(null)

    internal lateinit var controls: ControlSettingsStore
    internal lateinit var layouts: LayoutStore
    internal lateinit var options: McOptions
    internal lateinit var session: ControlSession
    private lateinit var gamepad: GamepadInput
    private lateinit var gyro: GyroAim
    private lateinit var ime: ImeInputView
    private val mods = Modifiers()
    private var mouseSeen = false

    /** Input from every source goes through here; screen pixels are scaled to the game's resolution. */
    internal val input = object : GameInput {
        override fun key(glfw: Int, pressed: Boolean) {
            val m = mods.onKey(glfw, pressed)
            engine.sendInput(InputEvent.Key(glfw, pressed, m))
        }
        override fun char(c: Char) = engine.sendInput(InputEvent.Text(c))
        override fun mouseButton(button: Int, pressed: Boolean) = engine.sendInput(InputEvent.MouseButton(button, pressed))
        override fun cursor(x: Float, y: Float) = engine.sendInput(InputEvent.CursorPos(x * scaleX, y * scaleY))
        override fun cursorDelta(dx: Float, dy: Float) = engine.sendInput(InputEvent.CursorDelta(dx * scaleX, dy * scaleY))
        override fun scroll(dx: Double, dy: Double) = engine.sendInput(InputEvent.Scroll(dx, dy))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request = Json.decodeFromString(LaunchRequest.serializer(), intent.getStringExtra(EXTRA_REQUEST) ?: run { finish(); return })
        engine = ZalithEngine(applicationContext, BuildConfig.APP_NAME, BuildConfig.VERSION_NAME)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        if (request.global.sustainedPerformance) runCatching { window.setSustainedPerformanceMode(true) }
        requestMaxRefreshRate()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        runCatching { startForegroundService(Intent(this, GameService::class.java)) }

        val controlsDir = File(request.controlsDir ?: File(filesDir, "controls").path)
        controls = ControlSettingsStore(controlsDir)
        layouts = LayoutStore(File(controlsDir, "layouts")) { assets.open(LayoutStore.ASSET) }
        options = McOptions(File(request.gameDir))
        session = ControlSession(layouts, input, options, lifecycleScope) { grabbing.value }
        session.onToggleIme = ::toggleIme
        session.onToggleMenu = { menuOpen.value = !menuOpen.value }
        session.onButton = { pressed -> if (pressed) vibrate() }
        gamepad = GamepadInput(input, { controls.current }, { grabbing.value }, options, ::movePointerBy) {
            if (session.hideWhen != HideLayerWhen.WhenGamepad) session.hideWhen = HideLayerWhen.WhenGamepad
            startPadLoop()
        }
        gyro = GyroAim(this, { controls.current }, { display?.rotation ?: Surface.ROTATION_90 }) { dx, dy -> if (grabbing.value) input.cursorDelta(dx, dy) }
        if (request.instance.settings.touchController == true) {
            if (TouchControllerProxy.start(packageName) { vibrate() }) touchProxy = TouchControllerProxy.client
        }
        lifecycleScope.launch { session.load(request.instance.settings.controlLayout?.takeIf { it.isNotBlank() } ?: controls.current.layout) }

        root = FrameLayout(this).apply { isFocusable = true; isFocusableInTouchMode = true }
        textureView = TextureView(this).apply {
            isOpaque = true
            surfaceTextureListener = this@GameActivity
        }
        root.addView(textureView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(ComposeView(this).apply {
            setContent { VerdantTheme { GameOverlay(this@GameActivity) } }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        ime = ImeInputView(this, input) { e -> handleKey(e) }
        root.addView(ime, FrameLayout.LayoutParams(1, 1))
        root.setOnCapturedPointerListener { _, e -> onCapturedPointer(e) }
        setContentView(root)

        // As in Zalith: Back closes the keyboard or menu first; with the menu button hidden it
        // opens the menu, otherwise it is Esc. The editor handles Back itself.
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    imeShowing.value -> toggleIme()
                    menuOpen.value -> menuOpen.value = false
                    !controls.current.showMenuBall -> menuOpen.value = true
                    else -> input.tap(Keys.ESCAPE)
                }
            }
        })
        if (!controls.current.showMenuBall) Toast.makeText(this, R.string.g_menu_hidden, Toast.LENGTH_LONG).show()

        // "Open folder" buttons in the game (resource packs, screenshots) send a file path; it is
        // shown in the system Files app through the launcher's documents provider. Web links open
        // in the browser as upstream does.
        ZLNativeInvoker.onOpenLink = { link -> runOnUiThread { openFromGame(link) } }

        // Menu, editor and settings changes decide pointer capture and the gyroscope.
        lifecycleScope.launch {
            snapshotFlow { Triple(menuOpen.value, editing.value, grabbing.value) }.collect { updateCapture(); updateGyro() }
        }
        lifecycleScope.launch { controls.state.collect { updateCapture(); updateGyro() } }

        lifecycleScope.launch {
            while (true) {
                fps.intValue = engine.fps()
                updateCapture()
                delay(1000)
            }
        }
    }

    private fun requestMaxRefreshRate() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !request.global.maxRefreshRate) return
        val modes = display?.supportedModes ?: return
        val current = display?.mode ?: return
        val best = modes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }.maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    private fun computeSize(w: Int, h: Int): IntSize {
        val size = gameResolution(request, w, h)
        scaleX = size.width / w.coerceAtLeast(1).toFloat()
        scaleY = size.height / h.coerceAtLeast(1).toFloat()
        gameSize.value = size
        return size
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        val size = computeSize(width, height)
        st.setDefaultBufferSize(size.width, size.height)
        val surface = Surface(st)
        engine.attachSurface(this, surface, textureView.parent as? ViewGroup, st)
        if (started) { engine.onSurfaceRecreated(surface); engine.resize(size.width, size.height); return }
        started = true
        engine.launch(request, surface, size.width, size.height, object : GameCallbacks {
            override fun onLog(line: String) { runOnUiThread { logLines += line; if (logLines.size > 400) logLines.removeRange(0, 100) } }
            override fun onGraphicOutput() { runOnUiThread { showLog.value = false } }
            override fun onGrabChanged(grabbing: Boolean) { runOnUiThread { onGrab(grabbing) } }
            override fun onExit(code: Int, isSignal: Boolean) = onGameExit(code, isSignal)
        })
    }

    private fun onGrab(now: Boolean) {
        if (grabbing.value == now) return
        grabbing.value = now
        gamepad.reset()
        updateCapture()
        updateGyro()
    }

    internal fun updateGyro() {
        if (grabbing.value && controls.current.gyroscope && !menuOpen.value && editing.value == null) gyro.start() else gyro.stop()
    }

    val gyroAvailable: Boolean get() = gyro.available

    /** A physical mouse is captured while the game hides the cursor (Zalith's physicalMouseMode). */
    private fun updateCapture() {
        val want = grabbing.value && mouseSeen && controls.current.physicalMouse && !menuOpen.value && editing.value == null && hasWindowFocus()
        if (want && !root.hasPointerCapture()) root.requestPointerCapture()
        else if (!want && root.hasPointerCapture()) root.releasePointerCapture()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) gamepad.reset()
        updateCapture()
    }

    override fun onResume() { super.onResume(); updateGyro() }
    override fun onPause() { gyro.stop(); super.onPause() }

    private val startedAt = android.os.SystemClock.elapsedRealtime()
    @Volatile private var exitHandled = false

    /**
     * Runs on the JVM's exit path, just before the game process ends (as upstream does), so it must
     * be synchronous: save play time, then hand the result to the launcher process.
     */
    private fun onGameExit(code: Int, isSignal: Boolean) {
        if (exitHandled) return
        exitHandled = true
        request.instanceDir?.let { dir ->
            runCatching { dev.verdant.core.repo.InstanceRepository.addPlayTime(File(dir), android.os.SystemClock.elapsedRealtime() - startedAt) }
        }
        runCatching {
            startActivity(
                Intent(this, dev.verdant.launcher.MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra(EXTRA_EXIT_CODE, code)
                    .putExtra(EXTRA_EXIT_SIGNAL, isSignal)
                    .putExtra(EXTRA_GAME_DIR, request.gameDir)
                    .putExtra(EXTRA_INSTANCE_ID, request.instance.id)
            )
        }
    }

    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, width: Int, height: Int) {
        val size = computeSize(width, height)
        st.setDefaultBufferSize(size.width, size.height)
        engine.resize(size.width, size.height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { engine.onSurfaceDestroyed(st); return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    val gameDir: String get() = request.gameDir
    val instanceName: String get() = request.instance.name
    val rendererName: String get() = request.resolvedRenderer ?: request.instance.settings.renderer ?: request.global.renderer

    /** Force-quit from the overlay: same bookkeeping as a normal exit, then end the game process. */
    fun quit() { onGameExit(0, false); engine.stop() }

    private fun openFromGame(link: String) {
        val path = when {
            link.startsWith("file:") -> runCatching { java.net.URI(link).path }.getOrNull()
            link.startsWith("/") -> link
            else -> null
        }
        val file = path?.let(::File)
        if (file != null) {
            Folders.open(this, if (file.isDirectory) file else file.parentFile ?: file, getString(R.string.g_path_copied))
            return
        }
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { Toast.makeText(this, link, Toast.LENGTH_LONG).show() }
    }

    /** Saves a control settings change; the file is shared with the launcher process. */
    fun updateControls(change: (ControlSettings) -> ControlSettings) {
        lifecycleScope.launch(Dispatchers.IO) { controls.update(change) }
    }

    /** Opens the current layout in the in-game editor. */
    fun startEditing() {
        lifecycleScope.launch {
            val (file, layout) = withContext(Dispatchers.IO) { layouts.load(session.layoutName) }
            menuOpen.value = false
            editing.value = EditingLayout(file, ObservableControlLayout(layout))
        }
    }

    fun toggleIme() {
        ime.toggle()
        imeShowing.value = ime.showing
    }

    internal fun movePointerBy(dx: Float, dy: Float) {
        val p = pointer.value + Offset(dx, dy)
        pointer.value = Offset(p.x.coerceIn(0f, root.width.toFloat()), p.y.coerceIn(0f, root.height.toFloat()))
        input.cursor(pointer.value.x, pointer.value.y)
    }

    /** Copies the current game frame into [into], scaled to its size; false before the game draws. */
    internal fun captureFrame(into: android.graphics.Bitmap): Boolean =
        ::textureView.isInitialized && textureView.isAvailable && runCatching { textureView.getBitmap(into) }.isSuccess

    /** The TouchController mod's proxy, when this instance uses it. */
    var touchProxy: LauncherProxyClient? = null
        private set

    fun vibrate() {
        val s = controls.current
        if (!s.vibrate) return
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
        runCatching { v?.vibrate(VibrationEffect.createOneShot(s.vibrateMs.coerceIn(10, 100).toLong(), VibrationEffect.DEFAULT_AMPLITUDE)) }
    }

    /** Device memory in use and total, in MB. */
    fun memoryMb(): Pair<Long, Long> {
        val mi = ActivityManager.MemoryInfo()
        (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return (mi.totalMem - mi.availMem) / 1_048_576 to mi.totalMem / 1_048_576
    }

    // Controllers ---------------------------------------------------------------------------

    private var padLoop = false
    private var padLast = 0L

    private fun startPadLoop() {
        if (padLoop) return
        padLoop = true; padLast = 0L
        Choreographer.getInstance().postFrameCallback(object : Choreographer.FrameCallback {
            override fun doFrame(now: Long) {
                val dt = if (padLast == 0L) 16f else ((now - padLast) / 1_000_000f).coerceIn(1f, 50f)
                padLast = now
                gamepad.tick(dt)
                if (gamepad.moving && !isFinishing) Choreographer.getInstance().postFrameCallback(this) else padLoop = false
            }
        })
    }

    // Keyboard, mouse and controller events ------------------------------------------------

    // Overriding Activity.dispatchKeyEvent is public API; lint flags androidx's restricted override.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (gamepad.onKey(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(event)
        if (handleKey(event)) return true
        return super.dispatchKeyEvent(event)
    }

    /** A hardware or soft-keyboard key; true when the game took it. */
    private fun handleKey(event: KeyEvent): Boolean {
        val glfw = AndroidKeys.toGlfw(event.keyCode) ?: return false
        if (event.action != KeyEvent.ACTION_DOWN && event.action != KeyEvent.ACTION_UP) return true
        val down = event.action == KeyEvent.ACTION_DOWN
        val m = mods.onKey(glfw, down)
        val c = if (down && event.unicodeChar != 0) event.unicodeChar.toChar() else '\u0000'
        engine.sendInput(InputEvent.Key(glfw, down, m, c))
        return true
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (gamepad.onMotion(ev)) return true
        if (ev.isFromSource(InputDevice.SOURCE_MOUSE)) return onMouse(ev)
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        // A mouse's clicks also arrive as touches; they're handled as mouse input, not by the touch layer.
        if (ev.isFromSource(InputDevice.SOURCE_MOUSE) && !menuOpen.value && controls.current.physicalMouse) return onMouse(ev)
        return super.dispatchTouchEvent(ev)
    }

    private fun onMouse(ev: MotionEvent): Boolean {
        if (!mouseSeen) { mouseSeen = true; updateCapture() }
        if (session.hideWhen != HideLayerWhen.WhenMouse) session.hideWhen = HideLayerWhen.WhenMouse
        when (ev.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE, MotionEvent.ACTION_DOWN -> if (!grabbing.value) {
                pointer.value = Offset(ev.x, ev.y)
                input.cursor(ev.x, ev.y)
            }
            MotionEvent.ACTION_SCROLL -> input.scroll(ev.getAxisValue(MotionEvent.AXIS_HSCROLL).toDouble(), ev.getAxisValue(MotionEvent.AXIS_VSCROLL).toDouble())
            MotionEvent.ACTION_BUTTON_PRESS -> mouseButtonOf(ev.actionButton)?.let { input.mouseButton(it, true) }
            MotionEvent.ACTION_BUTTON_RELEASE -> mouseButtonOf(ev.actionButton)?.let { input.mouseButton(it, false) }
        }
        return true
    }

    private fun onCapturedPointer(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE, MotionEvent.ACTION_HOVER_MOVE -> {
                val k = controls.current.captureSensitivity / 100f
                var dx = 0f
                var dy = 0f
                for (i in 0 until ev.historySize) { dx += ev.getHistoricalX(i); dy += ev.getHistoricalY(i) }
                dx += ev.x; dy += ev.y
                input.cursorDelta(dx * k, dy * k)
            }
            MotionEvent.ACTION_SCROLL -> input.scroll(ev.getAxisValue(MotionEvent.AXIS_HSCROLL).toDouble(), ev.getAxisValue(MotionEvent.AXIS_VSCROLL).toDouble())
            MotionEvent.ACTION_BUTTON_PRESS -> mouseButtonOf(ev.actionButton)?.let { input.mouseButton(it, true) }
            MotionEvent.ACTION_BUTTON_RELEASE -> mouseButtonOf(ev.actionButton)?.let { input.mouseButton(it, false) }
        }
        return true
    }

    private fun mouseButtonOf(b: Int): Int? = when (b) {
        MotionEvent.BUTTON_PRIMARY -> 0
        MotionEvent.BUTTON_SECONDARY -> 1
        MotionEvent.BUTTON_TERTIARY -> 2
        MotionEvent.BUTTON_BACK -> 3
        MotionEvent.BUTTON_FORWARD -> 4
        else -> null
    }

    companion object {
        const val EXTRA_REQUEST = "request"
        const val EXTRA_EXIT_CODE = "exit_code"
        const val EXTRA_EXIT_SIGNAL = "exit_signal"
        const val EXTRA_GAME_DIR = "game_dir"
        const val EXTRA_INSTANCE_ID = "instance_id"
    }
}

/**
 * The game's render size for a [w]×[h] view: the custom width and height when set (Zalith's
 * resolution rule), else the instance's or global percentage. Even numbers, at least 2. Pure, for tests.
 */
internal fun gameResolution(request: LaunchRequest, w: Int, h: Int): IntSize {
    val g = request.global
    if (g.customResolution && g.customWidth > 0 && g.customHeight > 0) {
        return IntSize(g.customWidth.coerceIn(2, 8192) and 1.inv(), g.customHeight.coerceIn(2, 8192) and 1.inv())
    }
    val scale = (request.instance.settings.resolutionScale ?: g.resolutionScale).coerceIn(25, 300) / 100f
    return IntSize((w * scale).toInt().coerceAtLeast(2) and 1.inv(), (h * scale).toInt().coerceAtLeast(2) and 1.inv())
}
