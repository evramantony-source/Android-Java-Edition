package dev.verdant.launcher.game

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.SurfaceTexture
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.TextureView
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dev.verdant.engine.ZalithEngine
import dev.verdant.engine.api.GameCallbacks
import dev.verdant.engine.api.InputEvent
import dev.verdant.engine.api.Keys
import dev.verdant.engine.api.LaunchRequest
import dev.verdant.launcher.BuildConfig
import dev.verdant.ui.theme.VerdantTheme
import kotlinx.serialization.json.Json
import kotlin.math.abs

/**
 * Hosts the game surface in the :game process. Phase 1 input: touch-as-mouse, a movement
 * pad and a few keys. The full control layer (layouts, gamepad, gestures) arrives in Phase 5.
 */
class GameActivity : ComponentActivity(), TextureView.SurfaceTextureListener {
    private lateinit var engine: ZalithEngine
    private lateinit var request: LaunchRequest
    private lateinit var textureView: TextureView
    private var started = false
    private var gameW = 0
    private var gameH = 0
    private var scale = 1f

    internal val logLines = mutableStateListOf<String>()
    internal val showLog = mutableStateOf(true)
    internal val grabbing = mutableStateOf(false)
    internal val exited = mutableStateOf<Int?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        request = Json.decodeFromString(LaunchRequest.serializer(), intent.getStringExtra(EXTRA_REQUEST) ?: run { finish(); return })
        engine = ZalithEngine(applicationContext, BuildConfig.APP_NAME, BuildConfig.VERSION_NAME)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (request.global.sustainedPerformance) runCatching { window.setSustainedPerformanceMode(true) }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        runCatching { startForegroundService(Intent(this, GameService::class.java)) }

        val root = FrameLayout(this)
        textureView = TextureView(this).apply {
            isOpaque = true
            surfaceTextureListener = this@GameActivity
            setOnTouchListener(TouchMouse())
        }
        root.addView(textureView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(ComposeView(this).apply {
            setContent { VerdantTheme { GameOverlay(this@GameActivity) } }
        }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { tapKey(Keys.ESCAPE) }
        })
    }

    private fun computeSize(w: Int, h: Int) {
        val pct = (request.instance.settings.resolutionScale ?: request.global.resolutionScale).coerceIn(25, 300)
        scale = pct / 100f
        gameW = (w * scale).toInt().coerceAtLeast(1) and 1.inv()
        gameH = (h * scale).toInt().coerceAtLeast(1) and 1.inv()
    }

    override fun onSurfaceTextureAvailable(st: SurfaceTexture, width: Int, height: Int) {
        computeSize(width, height)
        st.setDefaultBufferSize(gameW, gameH)
        val surface = Surface(st)
        engine.attachSurface(this, surface, textureView.parent as? ViewGroup, st)
        if (started) { engine.onSurfaceRecreated(surface); engine.resize(gameW, gameH); return }
        started = true
        engine.launch(request, surface, gameW, gameH, object : GameCallbacks {
            override fun onLog(line: String) { runOnUiThread { logLines += line; if (logLines.size > 400) logLines.removeRange(0, 100) } }
            override fun onGraphicOutput() { runOnUiThread { showLog.value = false } }
            override fun onGrabChanged(grabbing: Boolean) { runOnUiThread { this@GameActivity.grabbing.value = grabbing } }
            override fun onExit(code: Int, isSignal: Boolean) = onGameExit(code, isSignal)
        })
    }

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
            runCatching { dev.verdant.core.repo.InstanceRepository.addPlayTime(java.io.File(dir), android.os.SystemClock.elapsedRealtime() - startedAt) }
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
        computeSize(width, height)
        st.setDefaultBufferSize(gameW, gameH)
        engine.resize(gameW, gameH)
    }

    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { engine.onSurfaceDestroyed(st); return true }
    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}

    val gameDir: String get() = request.gameDir

    fun send(e: InputEvent) = engine.sendInput(e)
    fun tapKey(key: Int) { send(InputEvent.Key(key, true)); send(InputEvent.Key(key, false)) }
    /** Force-quit from the overlay: same bookkeeping as a normal exit, then end the game process. */
    fun quit() { onGameExit(0, false); engine.stop() }

    // Overriding Activity.dispatchKeyEvent is public API; lint flags androidx's restricted override.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val glfw = AndroidKeys.toGlfw(event.keyCode)
        if (glfw != null && event.keyCode != KeyEvent.KEYCODE_BACK) {
            val down = event.action == KeyEvent.ACTION_DOWN
            if (event.action == KeyEvent.ACTION_DOWN || event.action == KeyEvent.ACTION_UP) {
                send(InputEvent.Key(glfw, down, 0, if (down && event.unicodeChar != 0) event.unicodeChar.toChar() else '\u0000'))
            }
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Finger = mouse. Free cursor: drag moves it, tap clicks. Grabbed: drag looks, tap uses, hold attacks. */
    private inner class TouchMouse : android.view.View.OnTouchListener {
        private var lastX = 0f; private var lastY = 0f; private var downX = 0f; private var downY = 0f
        private var downTime = 0L; private var moved = false; private var holding = false
        private val handler = android.os.Handler(android.os.Looper.getMainLooper())
        private val hold = Runnable { if (!moved) { holding = true; send(InputEvent.MouseButton(0, true)) } }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: android.view.View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastX = e.x; lastY = e.y; downX = e.x; downY = e.y; downTime = e.eventTime; moved = false; holding = false
                    if (!engine.isGrabbing()) send(InputEvent.CursorPos(e.x * scale, e.y * scale))
                    handler.postDelayed(hold, 350)
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.x - downX) > 12 || abs(e.y - downY) > 12) moved = true
                    if (engine.isGrabbing()) send(InputEvent.CursorDelta((e.x - lastX) * scale, (e.y - lastY) * scale))
                    else send(InputEvent.CursorPos(e.x * scale, e.y * scale))
                    lastX = e.x; lastY = e.y
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    handler.removeCallbacks(hold)
                    if (holding) send(InputEvent.MouseButton(0, false))
                    else if (!moved && e.actionMasked == MotionEvent.ACTION_UP) {
                        val button = if (engine.isGrabbing()) 1 else 0
                        send(InputEvent.MouseButton(button, true)); send(InputEvent.MouseButton(button, false))
                    }
                    holding = false
                }
            }
            return true
        }
    }

    companion object {
        const val EXTRA_REQUEST = "request"
        const val EXTRA_EXIT_CODE = "exit_code"
        const val EXTRA_EXIT_SIGNAL = "exit_signal"
        const val EXTRA_GAME_DIR = "game_dir"
        const val EXTRA_INSTANCE_ID = "instance_id"
    }
}
