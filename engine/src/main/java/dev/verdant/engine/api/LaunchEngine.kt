package dev.verdant.engine.api

import android.view.Surface
import dev.verdant.core.model.Account
import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.model.Instance
import kotlinx.serialization.Serializable

/**
 * The only surface the app layer sees. Implementations live in this module and wrap the
 * Zalith Launcher 2 engine; nothing outside :engine touches com.movtery.* or org.lwjgl.*.
 */
interface LaunchEngine {
    /** Unpacks/verifies runtimes and components, resolves Java and renderer. Runs in the launcher process. */
    suspend fun prepare(request: LaunchRequest, onStatus: (String) -> Unit = {}): PrepareResult

    /** Starts the JVM on [surface]. Must be called from the game process; returns immediately. */
    fun launch(request: LaunchRequest, surface: Surface, width: Int, height: Int, callbacks: GameCallbacks)

    fun sendInput(event: InputEvent)

    fun resize(width: Int, height: Int)

    fun stop()
}

@Serializable
data class LaunchRequest(
    val instance: Instance,
    val account: Account,
    val global: GlobalGameSettings,
    /** Shared .minecraft (versions/libraries/assets). */
    val gameHome: String,
    /** Instance game directory (saves, mods, options.txt). */
    val gameDir: String,
    /** The instance's own folder (holds instance.json), for play-time bookkeeping. */
    val instanceDir: String? = null,
    /** The launcher's `controls` folder (settings and layouts), shared with the game process. */
    val controlsDir: String? = null,
    /** Filled by prepare(). */
    val resolvedRuntime: String? = null,
    val resolvedRenderer: String? = null,
    /** compat/overrides.json rules that match this launch, merged (filled by prepare()). */
    val compat: dev.verdant.core.compat.ResolvedCompat? = null,
    /** "opengl", "vulkan" or "default", decided by prepare() from the Graphics API setting. */
    val resolvedGraphicsApi: String? = null,
    /** The Vulkan driver the game gets and why, decided by prepare(). */
    val vulkanDriver: dev.verdant.engine.compat.VulkanDriverChoice? = null,
    /** This launch only: join this server ("host[:port]") instead of the instance's own server setting. */
    val joinServer: String? = null,
    /** This launch only: open this singleplayer world (folder name in saves/) with Quick Play. */
    val joinWorld: String? = null,
    /**
     * Extra JVM arguments from optional launcher features (e.g. quick settings' options bridge).
     * A -javaagent whose jar isn't a readable file is dropped: it would stop the JVM starting.
     */
    val extraJvmArgs: List<String> = emptyList(),
)

sealed interface PrepareResult {
    data class Ready(val request: LaunchRequest, val notes: List<String>) : PrepareResult
    data class Failed(val reason: String, val fix: String?) : PrepareResult
}

interface GameCallbacks {
    fun onLog(line: String) {}
    fun onGraphicOutput() {}
    fun onGrabChanged(grabbing: Boolean) {}
    fun onExit(code: Int, isSignal: Boolean) {}
}

sealed interface InputEvent {
    /** GLFW key code (see [Keys]) with GLFW action 1=press 0=release. */
    data class Key(val glfwKey: Int, val pressed: Boolean, val mods: Int = 0, val char: Char = '\u0000') : InputEvent
    data class Text(val codepoint: Char) : InputEvent
    /** Absolute cursor position in game pixels. */
    data class CursorPos(val x: Float, val y: Float) : InputEvent
    /** Relative movement (used while the cursor is grabbed). */
    data class CursorDelta(val dx: Float, val dy: Float) : InputEvent
    /** GLFW mouse button: 0 left, 1 right, 2 middle. */
    data class MouseButton(val button: Int, val pressed: Boolean) : InputEvent
    data class Scroll(val dx: Double, val dy: Double) : InputEvent
}

/** A few GLFW key codes the app needs without depending on LWJGL. */
object Keys {
    const val SPACE = 32; const val ESCAPE = 256; const val ENTER = 257; const val TAB = 258; const val BACKSPACE = 259
    const val LEFT_SHIFT = 340; const val LEFT_CONTROL = 341; const val E = 69; const val Q = 81; const val W = 87
    const val A = 65; const val S = 83; const val D = 68; const val T = 84; const val F3 = 292; const val F5 = 294; const val SLASH = 47
}

data class RendererInfo(val id: String, val name: String, val summary: String?, val minMc: String?, val maxMc: String?)
