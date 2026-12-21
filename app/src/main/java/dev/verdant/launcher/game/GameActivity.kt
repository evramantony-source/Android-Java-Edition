package dev.verdant.launcher.game

import dev.verdant.controls.TouchControllerProxy
import top.fifthlight.touchcontroller.proxy.client.LauncherProxyClient
import android.annotation.SuppressLint
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.Choreographer
import android.view.InputDevice
import android.view.KeyCharacterMap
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
    /** In-game quick settings was on when this game started (Settings → Features). */
    internal var quickSettings = false
    /** Controller presets (Settings → Features); null when the feature is off or failed to start. */
    internal var padSession: dev.verdant.feature.gamepad.PadSession? = null
    /** "Xbox controller connected · Xbox", shown for a few seconds. */
    internal val padBanner = mutableStateOf<String?>(null)
    /** Button prompts are showing (for a few seconds after a controller connects or the screen changes). */
    internal val padPrompts = mutableStateOf(false)
    private var padHideJob: kotlinx.coroutines.Job? = null
    /** "Vulkan active (…)", "Vulkan failed → OpenGL fallback (…)" for 26.x, from the game's own log lines. */
    internal val backendText = mutableStateOf<String?>(null)
    /** Resolution scale changed from quick settings during this session (percent), else null. */
    private var scaleOverride: Int? = null
    internal val imeShowing = mutableStateOf(false)
    internal val fps = mutableIntStateOf(0)
    /** The game view's size in screen pixels (the surface the game draws into fills it). */
    internal val surfaceSize = mutableStateOf(IntSize.Zero)
    /** Touch debug: the last touch on screen and the game coordinates the last cursor event used. */
    internal val lastTouch = mutableStateOf<Offset?>(null)
    internal val lastGameCursor = mutableStateOf<Offset?>(null)
    internal val lastGameEvent = mutableStateOf("")
    private var framesDrawn = 0L
    /** Recent input sent to the game, newest last, for the CI display test (debug builds). */
    private val sentLog = ArrayDeque<String>()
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

    /**
     * Input from every source goes through here. Overlay positions are screen pixels in the game view;
     * they are scaled by the same factors the surface was sized with ([computeSize]), so a touch maps
     * to the same spot in the game's framebuffer at any resolution scale.
     */
    internal val input = object : GameInput {
        override fun key(glfw: Int, pressed: Boolean) {
            val m = mods.onKey(glfw, pressed)
            noteSent("key $glfw ${if (pressed) "down" else "up"}")
            engine.sendInput(InputEvent.Key(glfw, pressed, m))
        }
        override fun char(c: Char) = engine.sendInput(InputEvent.Text(c))
        override fun mouseButton(button: Int, pressed: Boolean) {
            val at = lastGameCursor.value
            noteSent("button $button ${if (pressed) "down" else "up"} @${at?.let { "${it.x.toInt()},${it.y.toInt()}" } ?: "-"}")
            engine.sendInput(InputEvent.MouseButton(button, pressed))
        }
        override fun cursor(x: Float, y: Float) {
            val g = gamePoint(x, y)
            lastGameCursor.value = g
            noteSent("cursor ${g.x.toInt()},${g.y.toInt()}")
            engine.sendInput(InputEvent.CursorPos(g.x, g.y))
        }
        override fun cursorDelta(dx: Float, dy: Float) {
            noteSent("delta ${"%.1f".format(dx * scaleX)},${"%.1f".format(dy * scaleY)}")
            engine.sendInput(InputEvent.CursorDelta(dx * scaleX, dy * scaleY))
        }
        override fun scroll(dx: Double, dy: Double) {
            noteSent("scroll $dx,$dy")
            engine.sendInput(InputEvent.Scroll(dx, dy))
        }
    }

    /** A point in the game view (screen pixels) in the game's framebuffer pixels. */
    internal fun gamePoint(x: Float, y: Float) = Offset(x * scaleX, y * scaleY)

    private fun noteSent(e: String) {
        lastGameEvent.value = e
        if (!BuildConfig.DEBUG) return
        synchronized(sentLog) { sentLog.addLast(e); while (sentLog.size > 60) sentLog.removeFirst() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Landscape whatever the rotation lock or the launcher's orientation (also in the manifest).
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        request = Json.decodeFromString(LaunchRequest.serializer(), intent.getStringExtra(EXTRA_REQUEST) ?: run { finish(); return })
        quickSettings = intent.getBooleanExtra(EXTRA_QUICK_SETTINGS, false)
        engine = ZalithEngine(applicationContext, BuildConfig.APP_NAME, BuildConfig.VERSION_NAME)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        @Suppress("DEPRECATION")
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING)
        if (request.global.sustainedPerformance) runCatching { window.setSustainedPerformanceMode(true) }
        requestMaxRefreshRate()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            // Draw under a camera cutout on the short edges; the controls keep out of it (ControlOverlay).
            window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES }
        }
        hideSystemBars()
        runCatching { startForegroundService(Intent(this, GameService::class.java)) }

        val controlsDir = File(request.controlsDir ?: File(filesDir, "controls").path)
        controls = ControlSettingsStore(controlsDir)
        layouts = LayoutStore(File(controlsDir, "layouts"), { assets.open(LayoutStore.UPSTREAM_ASSET) }) { assets.open(LayoutStore.ASSET) }
        options = McOptions(File(request.gameDir))
        session = ControlSession(layouts, input, options, lifecycleScope) { grabbing.value }
        session.onToggleIme = ::toggleIme
        session.onToggleMenu = { menuOpen.value = !menuOpen.value }
        session.onButton = { pressed -> if (pressed) vibrate() }
        gamepad = GamepadInput(input, { controls.current }, { grabbing.value }, options, ::movePointerBy, onUsed = {
            if (session.hideWhen != HideLayerWhen.WhenGamepad) session.hideWhen = HideLayerWhen.WhenGamepad
            startPadLoop()
        }, mapping = { padSession?.mapping })
        if (intent.getBooleanExtra(EXTRA_CONTROLLER_PRESETS, false)) startPadPresets(controlsDir)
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
                if (BuildConfig.DEBUG) writeDiagnostics()
                delay(1000)
            }
        }
        if (BuildConfig.DEBUG) registerCiReceiver()
    }

    /**
     * SDL (Minecraft 26.x) asks for an orientation when it creates its window, from the window's
     * size and its own hints, which can turn the game portrait. The game is always landscape, so
     * every request becomes sensorLandscape (as upstream's VMActivity does).
     */
    override fun setRequestedOrientation(requestedOrientation: Int) {
        super.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE)
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation and size changes are handled here (manifest configChanges), so the game keeps
        // running; the view is laid out again and onSurfaceTextureSizeChanged resizes the game.
        hideSystemBars()
        root.post { refreshSize() }
    }

    override fun onPostResume() {
        super.onPostResume()
        if (started) refreshSize()
    }

    /** Sends the game view's current size (times the resolution scale) to the game again. */
    private fun refreshSize() {
        if (!::textureView.isInitialized || !started) return
        val st = textureView.surfaceTexture ?: return
        if (textureView.width <= 0 || textureView.height <= 0) return
        applySize(st, textureView.width, textureView.height)
    }

    private fun applySize(st: SurfaceTexture, width: Int, height: Int): IntSize {
        val size = computeSize(width, height)
        st.setDefaultBufferSize(size.width, size.height)
        if (started) engine.resize(size.width, size.height)
        return size
    }

    private fun requestMaxRefreshRate() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || !request.global.maxRefreshRate) return
        val modes = display?.supportedModes ?: return
        val current = display?.mode ?: return
        val best = modes.filter { it.physicalWidth == current.physicalWidth && it.physicalHeight == current.physicalHeight }.maxByOrNull { it.refreshRate } ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = best.modeId }
    }

    /**
     * The game's framebuffer size for a [w]×[h] view, and the factors that turn view pixels into
     * framebuffer pixels (also used for every touch and cursor position).
     */
    private fun computeSize(w: Int, h: Int): IntSize {
        val size = gameResolution(scaleOverride?.let { pct -> request.copy(instance = request.instance.copy(settings = request.instance.settings.copy(resolutionScale = pct))) } ?: request, w, h)
        scaleX = size.width / w.coerceAtLeast(1).toFloat()
        scaleY = size.height / h.coerceAtLeast(1).toFloat()
        gameSize.value = size
        surfaceSize.value = IntSize(w, h)
        return size
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        val size = computeSize(width, height)
        st.setDefaultBufferSize(size.width, size.height)
        val surface = Surface(st)
        engine.attachSurface(this, surface, textureView.parent as? ViewGroup, st)
        if (started) { engine.onSurfaceRecreated(surface); engine.resize(size.width, size.height); return }
        started = true
        val backendWatcher = dev.verdant.engine.compat.VulkanBackendWatcher(request.instance.mcVersion) { o -> runOnUiThread { backendText.value = o.text } }
        engine.launch(request, surface, size.width, size.height, object : GameCallbacks {
            override fun onLog(line: String) {
                runCatching { backendWatcher.feed(line) }
                runOnUiThread { logLines += line; if (logLines.size > 400) logLines.removeRange(0, 100) }
            }
            override fun onGraphicOutput() { runOnUiThread { showLog.value = false } }
            override fun onGrabChanged(grabbing: Boolean) { runOnUiThread { onGrab(grabbing) } }
            override fun onExit(code: Int, isSignal: Boolean) = onGameExit(code, isSignal)
        })
    }

    /**
     * Controller presets: profiles per controller type and instance, touch controls hidden while a
     * controller is connected, a banner and button prompts. Any failure leaves the built-in mapping.
     */
    private fun startPadPresets(controlsDir: File) {
        padSession = runCatching {
            dev.verdant.feature.gamepad.PadSession(
                this, dev.verdant.feature.gamepad.PadProfileStore.inControls(controlsDir),
                request.instance.settings.controllerProfile, options, ::onPadChange,
            ).also { it.start() }
        }.onFailure { com.movtery.zalithlauncher.bridge.LoggerBridge.appendInfo("Controller presets: not started ($it)") }.getOrNull()
    }

    private fun onPadChange(pad: dev.verdant.feature.gamepad.PadSession.ActivePad?, connected: Boolean) {
        val ps = padSession ?: return
        gamepad.reset()
        if (connected && pad != null) {
            com.movtery.zalithlauncher.bridge.LoggerBridge.appendInfo("Controller: ${pad.name} (${pad.family}) → profile ${pad.profile.name}")
            if (ps.settings.hideTouchControls) session.hideWhen = HideLayerWhen.WhenGamepad
            showPadBanner(getString(dev.verdant.feature.gamepad.R.string.gp_connected, pad.name, pad.profile.name))
            showPadPrompts()
        } else {
            com.movtery.zalithlauncher.bridge.LoggerBridge.appendInfo("Controller: disconnected")
            if (session.hideWhen == HideLayerWhen.WhenGamepad) session.hideWhen = HideLayerWhen.None
            padPrompts.value = false
            showPadBanner(getString(dev.verdant.feature.gamepad.R.string.gp_disconnected))
        }
    }

    private fun showPadBanner(text: String) {
        padBanner.value = text
        lifecycleScope.launch { delay(4000); if (padBanner.value == text) padBanner.value = null }
    }

    private fun showPadPrompts() {
        if (padSession?.settings?.showPrompts != true) return
        padPrompts.value = true
        padHideJob?.cancel()
        padHideJob = lifecycleScope.launch { delay(6000); padPrompts.value = false }
    }

    private fun onGrab(now: Boolean) {
        if (grabbing.value == now) return
        grabbing.value = now
        gamepad.reset()
        if (padSession?.active != null) showPadPrompts()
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

    override fun onResume() { super.onResume(); updateGyro(); runCatching { padSession?.reload() } }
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
        applySize(st, width, height)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { engine.onSurfaceDestroyed(st); return true }

    /**
     * A new frame from the game. The first one hides the start-up log: the engine's own "graphic
     * output" signal only comes from GLFW's buffer swap, so with SDL (Minecraft 26.x) the log stayed
     * over the game and took the touches meant for the virtual mouse.
     */
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {
        if (framesDrawn++ == 0L && showLog.value) showLog.value = false
    }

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
    /** The quick settings panel's view of this game. */
    val quickHost: dev.verdant.feature.quicksettings.QuickSettingsHost by lazy {
        object : dev.verdant.feature.quicksettings.QuickSettingsHost {
            override val gameDir get() = java.io.File(request.gameDir)
            override val rendererText get() = rendererName
            override val backendText get() = this@GameActivity.backendText.value ?: when (request.resolvedGraphicsApi) {
                "vulkan" -> "Vulkan (" + (request.vulkanDriver?.driver ?: "driver unknown") + "), waiting for the game"
                else -> "OpenGL"
            }
            override val bridgeLoaded get() = request.extraJvmArgs.any { it.contains("options-bridge") }
            override val resolutionScale get() = scaleOverride ?: request.instance.settings.resolutionScale ?: request.global.resolutionScale
            override fun setResolutionScale(percent: Int) {
                scaleOverride = percent.coerceIn(25, 300)
                refreshSize()
                // Kept for the next launch too; the launcher writes it into the instance settings then.
                lifecycleScope.launch(Dispatchers.IO) {
                    runCatching { dev.verdant.feature.quicksettings.PendingOptions(gameDir).put(mapOf(dev.verdant.feature.quicksettings.PendingOptions.RESOLUTION to percent.toString())) }
                }
            }
            override val perfOverlay get() = controls.state.value.perfOverlay
            override fun setPerfOverlay(on: Boolean) = updateControls { it.copy(perfOverlay = on) }
            override val maxGuiScale get() = gameSize.value.let { if (it.width > 0) McOptions.guiScale(0, it.width, it.height) else 6 }
        }
    }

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
        if (GamepadInput.isPad(event.source)) padSession?.noteDevice(event.device)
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
        if (GamepadInput.isPad(ev.source)) padSession?.noteDevice(ev.device)
        if (gamepad.onMotion(ev)) return true
        if (ev.isFromSource(InputDevice.SOURCE_MOUSE)) return onMouse(ev)
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked != MotionEvent.ACTION_UP && ev.actionMasked != MotionEvent.ACTION_CANCEL) lastTouch.value = Offset(ev.x, ev.y)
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

    // CI display test (debug builds only) --------------------------------------------------

    /**
     * Writes what the CI display test checks to files/ci/display.txt: the orientation, the view,
     * framebuffer and window sizes the game was given, where the controls are and whether any
     * overlap, and the recent input sent to the game (scripts/ci/display-check.py reads it).
     */
    private fun writeDiagnostics() {
        if (!::textureView.isInitialized) return
        runCatching {
            val density = resources.displayMetrics.density
            val cut = androidx.core.view.ViewCompat.getRootWindowInsets(root)?.getInsets(WindowInsetsCompat.Type.displayCutout())
            val l = cut?.left ?: 0; val t = cut?.top ?: 0; val r = cut?.right ?: 0; val b = cut?.bottom ?: 0
            val layout = session.layout?.pack()
            val boxes = layout?.let { dev.verdant.controls.LayoutGeometry.boxes(it, root.width - l - r, root.height - t - b, density) }.orEmpty()
            val overlaps = dev.verdant.controls.LayoutGeometry.overlaps(boxes)
            val text = buildString {
                appendLine("orientation=${if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) "landscape" else "portrait"}")
                appendLine("requested=$requestedOrientation")
                appendLine("rotation=${display?.rotation}")
                appendLine("view=${textureView.width}x${textureView.height}")
                appendLine("root=${root.width}x${root.height}")
                appendLine("buffer=${gameSize.value.width}x${gameSize.value.height}")
                appendLine("scale=${request.instance.settings.resolutionScale ?: request.global.resolutionScale}")
                appendLine("custom=${request.global.customResolution}")
                appendLine("engine=${engine.lastSize.first}x${engine.lastSize.second}")
                appendLine("glfw=${org.lwjgl.glfw.CallbackBridge.windowWidth}x${org.lwjgl.glfw.CallbackBridge.windowHeight}")
                appendLine("sdl=${engine.usesSdl}")
                appendLine("sdlSize=${org.libsdl.app.SDLSurface.lastResizeWidth}x${org.libsdl.app.SDLSurface.lastResizeHeight}")
                appendLine("sdlAsked=${org.libsdl.app.SDLActivity.lastRequestedOrientation}")
                appendLine("frames=$framesDrawn")
                appendLine("log=${showLog.value}")
                appendLine("grabbing=${grabbing.value}")
                appendLine("pointer=${pointer.value.x.toInt()},${pointer.value.y.toInt()}")
                appendLine("density=$density")
                appendLine("cutout=$l,$t,$r,$b")
                appendLine("overlays=${dev.verdant.controls.activeOverlays.get()}")
                appendLine("layout=${session.layoutName}")
                appendLine("controls=${boxes.size}")
                appendLine("overlaps=${overlaps.size}${overlaps.joinToString("") { " | ${it.first} x ${it.second}" }}")
                boxes.forEach { appendLine("box $it ${it.visibility}") }
                appendLine("mouseMode=${controls.current.mouseMode}")
                appendLine("hideWhen=${session.hideWhen}")
                appendLine("pad=${padSession?.active?.family ?: "none"}")
                appendLine("padProfile=${padSession?.active?.profile?.id ?: "-"}")
                appendLine("padPrompts=${padPrompts.value}")
                synchronized(sentLog) { sentLog.forEach { appendLine("sent $it") } }
            }
            val dir = File(filesDir, "ci").apply { mkdirs() }
            val tmp = File(dir, "display.txt.tmp")
            tmp.writeText(text)
            tmp.renameTo(File(dir, "display.txt"))
        }
    }

    /**
     * Lets the CI display test change the mouse mode and clear the input record while the game runs:
     * `am broadcast -a dev.verdant.launcher.CI_GAME --es mouseMode CLICK --ez clear true`.
     */
    private fun registerCiReceiver() {
        val receiver = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                intent.getStringExtra("mouseMode")?.let { m ->
                    dev.verdant.core.model.MouseMode.entries.firstOrNull { it.name == m }?.let { mode -> updateControls { it.copy(mouseMode = mode) } }
                }
                if (intent.getBooleanExtra("clear", false)) synchronized(sentLog) { sentLog.clear() }
                intent.getStringExtra("gesture")?.let { ciGesture(it) }
                intent.getStringExtra("pad")?.let { ciPad(it) }
                lifecycleScope.launch { delay(300); writeDiagnostics() }
            }
        }
        androidx.core.content.ContextCompat.registerReceiver(this, receiver, android.content.IntentFilter(CI_ACTION), androidx.core.content.ContextCompat.RECEIVER_EXPORTED)
        ciReceiver = receiver
    }

    private var ciReceiver: android.content.BroadcastReceiver? = null

    /**
     * The emulator has no controller, so the CI test simulates one: "connect:XBOX" (a family),
     * "disconnect", or "press:BUTTON_A" (a key code name), sent through dispatchKeyEvent as a
     * gamepad's key press and release.
     */
    private fun ciPad(cmd: String) {
        val (verb, arg) = cmd.split(':', limit = 2).let { it[0] to it.getOrNull(1).orEmpty() }
        when (verb) {
            "connect" -> padSession?.simulate(dev.verdant.feature.gamepad.PadFamily.valueOf(arg))
            "disconnect" -> padSession?.simulate(null)
            "press" -> {
                val code = KeyEvent.keyCodeFromString("KEYCODE_$arg")
                val t = android.os.SystemClock.uptimeMillis()
                for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
                    dispatchKeyEvent(KeyEvent(t, t, action, code, 0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD))
                }
            }
        }
    }

    /**
     * Input that `adb shell input` can't make on Android 14 (it has no scroll command and only one
     * finger), sent through the activity's own handlers as Android would deliver it:
     * "scroll2" two fingers dragged down the middle of the screen (the touch layer's scroll gesture),
     * "wheel" a mouse wheel turn.
     */
    private fun ciGesture(name: String) {
        val w = root.width.toFloat(); val h = root.height.toFloat()
        val d = resources.displayMetrics.density
        when (name) {
            "scroll2" -> lifecycleScope.launch {
                val t0 = android.os.SystemClock.uptimeMillis()
                val props = Array(2) { i -> MotionEvent.PointerProperties().apply { id = i; toolType = MotionEvent.TOOL_TYPE_FINGER } }
                val coords = Array(2) { i -> MotionEvent.PointerCoords().apply { x = w * (0.42f + 0.16f * i); y = h * 0.35f; pressure = 1f; size = 1f } }
                fun send(action: Int, count: Int, time: Long) {
                    val e = MotionEvent.obtain(t0, time, action, count, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
                    dispatchTouchEvent(e); e.recycle()
                }
                send(MotionEvent.ACTION_DOWN, 1, t0)
                send(MotionEvent.ACTION_POINTER_DOWN or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, t0 + 20)
                // 12 steps of 12 dp: 144 dp, three of the touch layer's 40 dp scroll steps.
                for (i in 1..12) {
                    delay(16)
                    coords.forEach { it.y += 12 * d }
                    send(MotionEvent.ACTION_MOVE, 2, t0 + 20 + i * 16L)
                }
                delay(16)
                val tEnd = android.os.SystemClock.uptimeMillis()
                send(MotionEvent.ACTION_POINTER_UP or (1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, tEnd)
                send(MotionEvent.ACTION_UP, 1, tEnd + 10)
            }
            "wheel" -> {
                val props = arrayOf(MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE })
                val coords = arrayOf(MotionEvent.PointerCoords().apply { x = w / 2; y = h / 2; setAxisValue(MotionEvent.AXIS_VSCROLL, -2f) })
                val now = android.os.SystemClock.uptimeMillis()
                val e = MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0)
                dispatchGenericMotionEvent(e); e.recycle()
            }
        }
    }

    override fun onDestroy() {
        ciReceiver?.let { runCatching { unregisterReceiver(it) } }
        padSession?.stop()
        super.onDestroy()
    }

    companion object {
        const val CI_ACTION = "dev.verdant.launcher.CI_GAME"
        const val EXTRA_REQUEST = "request"
        const val EXTRA_EXIT_CODE = "exit_code"
        const val EXTRA_EXIT_SIGNAL = "exit_signal"
        const val EXTRA_GAME_DIR = "game_dir"
        const val EXTRA_INSTANCE_ID = "instance_id"
        const val EXTRA_QUICK_SETTINGS = "quick_settings"
        const val EXTRA_CONTROLLER_PRESETS = "controller_presets"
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
