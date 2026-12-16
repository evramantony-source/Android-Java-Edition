package dev.verdant.engine

import dev.verdant.engine.api.DriverChoice
import dev.verdant.engine.api.InstalledPlugin
import dev.verdant.engine.plugin.Plugins
import dev.verdant.engine.compat.CompatMatcher
import dev.verdant.engine.compat.GraphicsSupport
import dev.verdant.engine.compat.VulkanBackendWatcher
import dev.verdant.engine.compat.VulkanDriverChoice
import dev.verdant.engine.compat.VulkanDriverPolicy
import dev.verdant.engine.compat.VulkanStatusStore
import dev.verdant.engine.runtime.JavaDownloader
import dev.verdant.engine.versions.GameVersions

import android.content.Context
import android.view.Surface
import com.movtery.zalithlauncher.BuildKeys
import com.movtery.zalithlauncher.bridge.LoggerBridge
import com.movtery.zalithlauncher.bridge.ZLBridge
import com.movtery.zalithlauncher.bridge.ZLBridgeStates
import com.movtery.zalithlauncher.bridge.ZLNativeInvoker
import com.movtery.zalithlauncher.bridge.CURSOR_DISABLED
import com.movtery.zalithlauncher.context.GlobalContext
import com.movtery.zalithlauncher.utils.logging.Logger
import dev.verdant.engine.api.GameCallbacks
import dev.verdant.engine.api.InputEvent
import dev.verdant.engine.api.LaunchEngine
import dev.verdant.engine.api.LaunchRequest
import dev.verdant.engine.api.PrepareResult
import dev.verdant.engine.api.RendererInfo
import dev.verdant.engine.internal.EnginePaths
import dev.verdant.engine.launch.GameLauncher
import dev.verdant.engine.renderer.Renderers
import dev.verdant.engine.runtime.BundledRuntimes
import dev.verdant.engine.runtime.ComponentInstaller
import dev.verdant.engine.runtime.RuntimesManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import org.lwjgl.glfw.CallbackBridge
import java.io.File

/**
 * [LaunchEngine] backed by the Zalith Launcher 2 engine (see docs/ENGINE_DECISION.md).
 */
class ZalithEngine(
    private val context: Context,
    private val launcherName: String,
    private val launcherVersion: String,
) : LaunchEngine, dev.verdant.engine.api.RuntimeManager, dev.verdant.engine.api.RendererCatalog {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    init {
        EnginePaths.init(context)
        GlobalContext = context
        BuildKeys.LAUNCHER_NAME = launcherName
    }

    /** compat/overrides.json as the launcher has it now (set by the app). */
    @Volatile var compatProvider: () -> dev.verdant.core.compat.CompatFile = { dev.verdant.core.compat.CompatFile() }

    override fun renderers(): List<RendererInfo> { Plugins.load(context); return Renderers.available().map { it.info() } }
    override fun drivers(): List<DriverChoice> {
        Plugins.load(context)
        return Plugins.drivers.map { DriverChoice(if (it.bundled) "" else it.id, it.name) }
    }
    override fun graphicsReport(): dev.verdant.engine.api.GraphicsReport {
        Plugins.load(context)
        val driver = Plugins.driver(null)
        val r = GraphicsSupport.check(context, compatProvider().vulkan, null, if (driver.bundled) "System driver" else driver.name)
        val gl = (context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager).deviceConfigurationInfo.reqGlEsVersion
        return dev.verdant.engine.api.GraphicsReport(
            glesVersion = "${gl shr 16}.${gl and 0xffff}", vulkanVersion = r.apiVersion, vulkanDriver = r.driver, minVulkan = r.minApi,
            requirements = r.items.map { Triple(it.name, it.kind, it.present) }, vulkanSupported = r.supported,
            autoChoice = if (r.supported) "vulkan" else "opengl",
            lastVulkanLaunch = VulkanStatusStore.load()?.let { o -> o.text + (o.version?.let { v -> " — Minecraft $v" } ?: "") },
        )
    }

    override fun plugins(rescan: Boolean): List<InstalledPlugin> {
        Plugins.load(context, force = rescan)
        return Plugins.installed.map { InstalledPlugin(it.packageName, it.appName, it.version, it.kind.name, it.description) }
    }
    override fun recommendedRenderers(mcVersion: String): List<RendererInfo> = Renderers.recommend(mcVersion).map { it.info() }
    fun installedRuntimes() = RuntimesManager.getRuntimes()

    override fun runtimes(): List<dev.verdant.engine.api.RuntimeInfo> = RuntimesManager.getRuntimes(forceLoad = true).map { r ->
        dev.verdant.engine.api.RuntimeInfo(
            name = r.name, javaVersion = r.javaVersion, versionString = r.versionString, arch = r.arch,
            bundled = dev.verdant.engine.runtime.Jre.isBundledName(context, r.name), compatible = r.isCompatible(),
        )
    }

    override suspend fun importRuntime(name: String, input: java.io.InputStream) {
        val clean = name.trim().replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifEmpty { "Custom" }
        require(!dev.verdant.engine.runtime.Jre.isBundledName(context, clean)) { "\"$clean\" is reserved for a bundled runtime; choose another name." }
        RuntimesManager.installRuntime(input, clean)
        val r = RuntimesManager.forceReload(clean)
        if (!r.isCompatible()) {
            RuntimesManager.removeRuntime(clean)
            throw IllegalArgumentException(
                if (r.versionString == null) "That archive isn't a Java runtime (no release file found)."
                else "That runtime is built for ${r.arch ?: "another CPU"}; this device needs ${com.movtery.zalithlauncher.utils.device.Architecture.archAsString(com.movtery.zalithlauncher.utils.device.Architecture.getDeviceArchitecture())}."
            )
        }
    }

    override fun deleteRuntime(name: String) = RuntimesManager.removeRuntime(name)

    override suspend fun installBundled(javaMajor: Int, onStatus: (String) -> Unit): String? =
        dev.verdant.engine.runtime.BundledRuntimes.ensureFor(context, javaMajor, onStatus)

    /** Java major version the game JSON asks for (walks inheritsFrom), default 8. */
    private fun requiredJava(gameHome: File, versionId: String): Int {
        var id: String? = versionId
        while (id != null) {
            val f = File(gameHome, "versions/$id/$id.json")
            if (!f.isFile) return 8
            val obj = Json.parseToJsonElement(f.readText()).jsonObject
            obj["javaVersion"]?.jsonObject?.get("majorVersion")?.jsonPrimitive?.int?.let { return it }
            id = obj["inheritsFrom"]?.jsonPrimitive?.content
        }
        return 8
    }

    override suspend fun prepare(request: LaunchRequest, onStatus: (String) -> Unit): PrepareResult = withContext(Dispatchers.IO) {
        try {
            val gameHome = File(request.gameHome)
            val inst = request.instance
            if (!File(gameHome, "versions/${inst.versionId}/${inst.versionId}.json").isFile) {
                return@withContext PrepareResult.Failed("Version ${inst.versionId} is not installed.", "Open the instance and tap Repair / Install.")
            }

            ComponentInstaller.ensureAll(context, onStatus)

            GameVersions.gameHome = gameHome
            val notes = mutableListOf<String>()
            // compat/overrides.json rules for this version and loader.
            val compat = CompatMatcher.resolve(compatProvider(), inst.mcVersion, inst.loader.name.lowercase(), device)
            if (!compat.isEmpty) Logger.info("ZalithEngine", "Compatibility overrides for ${inst.mcVersion}: ${compat.applied.joinToString("; ")}")

            // Java: only what the version's JSON asks for (javaVersion.majorVersion), or an override.
            val need = compat.java ?: requiredJava(gameHome, inst.versionId)
            val explicit = inst.settings.javaRuntime ?: request.global.javaRuntime.takeIf { it.isNotBlank() && !request.global.autoPickJava }
            val runtime = if (explicit != null && RuntimesManager.isRuntimeExists(explicit)) {
                val rt = RuntimesManager.forceReload(explicit)
                if (rt.javaVersion in 1 until need) return@withContext PrepareResult.Failed(
                    "Minecraft ${inst.mcVersion} needs Java $need but the selected runtime is Java ${rt.javaVersion}.",
                    "Set Java to Automatic in the instance settings."
                )
                explicit
            } else {
                BundledRuntimes.ensureFor(context, need, onStatus)
                    ?: RuntimesManager.getNearestJreName(need)
                    ?: try {
                        JavaDownloader(File(EnginePaths.cache, "java-downloads")).ensure(need, compatProvider().javaSources, onStatus)
                    } catch (e: JavaDownloader.NotAvailable) {
                        return@withContext PrepareResult.Failed(e.message ?: "No Java $need runtime is available.",
                            "Import a Java $need runtime for Android in Settings → Java, or add a download source for Java $need to compat/overrides.json (docs/MAINTENANCE.md).")
                    }
            }

            // Libraries swapped by overrides: fetch the replacement jars (SHA-1 checked) before the game starts.
            for (patch in compat.libraries) {
                val coords = patch.replace ?: continue
                val target = File(gameHome, "libraries/" + dev.verdant.core.install.Libraries.pathOf(coords))
                if (target.isFile) continue
                val url = patch.url ?: return@withContext PrepareResult.Failed("Override for ${patch.match} has no download URL.", "Fix compat/overrides.json.")
                val sha1 = patch.sha1 ?: return@withContext PrepareResult.Failed("Override for ${patch.match} has no SHA-1.", "Fix compat/overrides.json: every replacement needs its SHA-1.")
                onStatus("Downloading $coords…")
                dev.verdant.core.net.Http.download(listOf(url), target, sha1)
            }

            // Renderer (explicit choice if compatible, else an override's preference, else the recommended chain head)
            val wanted = Renderers.byId(inst.settings.renderer ?: request.global.renderer.takeIf { it.isNotBlank() })
            val preferred = compat.renderer?.let { pref -> Renderers.available().firstOrNull { it.uniqueId == pref || it.id == pref || it.name.equals(pref, true) } }
            val renderer = when {
                wanted != null && Renderers.isInstalled(wanted) && Renderers.supports(wanted, inst.mcVersion) -> wanted
                wanted == null && preferred != null && Renderers.supports(preferred, inst.mcVersion) -> preferred
                else -> Renderers.recommend(inst.mcVersion).firstOrNull()?.also {
                    if (wanted != null) notes += "${wanted.name} does not support ${inst.mcVersion}; using ${it.name}."
                } ?: return@withContext PrepareResult.Failed("No renderer is available.", null)
            }
            // Graphics API: Auto picks Vulkan only when the device has everything Minecraft's Vulkan renderer needs.
            val setting = inst.settings.graphicsApi ?: request.global.graphicsApi
            val auto = setting == "auto" || setting == "default_opengl"
            val api = GraphicsSupport.resolveApi(if (auto && compat.graphicsApi != null) compat.graphicsApi!! else setting) {
                Plugins.load(context)
                val driver = Plugins.driver(inst.settings.driver ?: request.global.vulkanDriver.ifBlank { null })
                GraphicsSupport.check(context, compatProvider().vulkan, driver.path.takeIf { !driver.bundled }, driver.name)
            }
            if (auto) Logger.info("ZalithEngine", "Graphics API Auto -> $api")
            val vulkanDriver = chooseVulkanDriver(request, api, renderer, compat.vulkanDriver)
            Logger.info("ZalithEngine", "Vulkan driver: ${vulkanDriver.driver} (${vulkanDriver.reason})")
            PrepareResult.Ready(request.copy(resolvedRuntime = runtime, resolvedRenderer = renderer.uniqueId, compat = compat.takeIf { !it.isEmpty },
                resolvedGraphicsApi = api, vulkanDriver = vulkanDriver), notes)
        } catch (e: Exception) {
            Logger.error("ZalithEngine", "prepare failed", e)
            PrepareResult.Failed(e.message ?: e.toString(), null)
        }
    }

    /** This phone, for compat rules that match "devices" or "gpus" (the GPU name needs an EGL context, so once). */
    private val device by lazy { CompatMatcher.Device(android.os.Build.MODEL, dev.verdant.core.device.DeviceProbe.glRenderer()) }

    /** Which Vulkan driver the game gets ([VulkanDriverPolicy]). */
    private fun chooseVulkanDriver(request: LaunchRequest, api: String, renderer: dev.verdant.engine.renderer.Renderer, rule: String?): VulkanDriverChoice {
        Plugins.load(context)
        val driver = Plugins.driver(request.instance.settings.driver ?: request.global.vulkanDriver.ifBlank { null })
        val zink = renderer.needsZinkDriverOverride || renderer.id.contains("zink") || renderer.id == "custom_gallium"
        return VulkanDriverPolicy.choose(
            api = api, zinkRenderer = zink, zinkPreferSystem = request.global.zinkPreferSystemDriver, rule = rule,
            turnipName = driver.name,
            turnipCanRun = VulkanDriverPolicy.turnipCanRun(device.gpu, android.os.Build.VERSION.SDK_INT, File(driver.path, "libvulkan_freedreno.so").isFile),
        ) { GraphicsSupport.check(context, compatProvider().vulkan, null, "System driver") }.copy(gpu = device.gpu)
    }

    override fun launch(request: LaunchRequest, surface: Surface, width: Int, height: Int, callbacks: GameCallbacks) {
        // The native logger opens the file without O_CREAT, so it has to exist already.
        val logFile = File(request.gameDir, "logs/launcher_latest.log").apply { parentFile?.mkdirs(); if (!exists()) createNewFile() }
        LoggerBridge.start(logFile.absolutePath)
        val watcher = VulkanBackendWatcher(request.instance.mcVersion) { outcome ->
            // Not from inside the native log callback: appending would re-enter the logger.
            Thread({
                LoggerBridge.appendInfo("Graphics backend: ${outcome.text}")
                VulkanStatusStore.save(outcome)
            }, "vulkan-status").start()
        }
        LoggerBridge.setListener { line -> watcher.feed(line); callbacks.onLog(line) }
        CallbackBridge.setGraphicOutputListener { callbacks.onGraphicOutput() }
        ZLNativeInvoker.onExitCallback = { code, sig -> callbacks.onExit(code, sig) }
        scope.launch {
            ZLBridgeStates.cursorMode.map { it == CURSOR_DISABLED }.distinctUntilChanged().collect { callbacks.onGrabChanged(it) }
        }
        ZLBridge.setupBridgeWindow(surface)
        CallbackBridge.sendUpdateWindowSize(width, height)
        lastSize = width to height
        Thread({
            val code = try {
                GameLauncher(context, request, width, height, launcherName, launcherVersion).launch()
            } catch (t: Throwable) {
                Logger.error("ZalithEngine", "Launch failed", t)
                LoggerBridge.append("Launch failed: ${t.stackTraceToString()}")
                -1
            }
            callbacks.onExit(code, false)
        }, "Minecraft-JVM").apply { isDaemon = false }.start()
    }

    /** Mirrors upstream VMActivity: register the surface with the SDL bridge before launching. */
    fun attachSurface(activity: android.app.Activity, surface: Surface, parent: android.view.ViewGroup?, source: Any?) {
        GlobalContext = activity
        com.movtery.zalithlauncher.game.sdl.SdlBridge.prepareSurface(activity, surface, parent, source)
    }

    fun onSurfaceRecreated(surface: Surface) = ZLBridge.setupBridgeWindow(surface)

    fun onSurfaceDestroyed(source: Any?) {
        val sdl = com.movtery.zalithlauncher.game.sdl.SdlBridge
        val native = org.libsdl.app.SDLSurface.getNativeSurface()
        if (sdl.beginSurfaceDestroy(source, native)) {
            if (sdl.sdlEnabled) org.libsdl.app.SDLActivity.getSDLSurface()?.surfaceDestroyed()
            sdl.unregisterSurface(native)
        }
    }

    /**
     * Tells the game its window and framebuffer are now [width]×[height] (as upstream VMActivity's
     * refreshWindowSize). The GLFW path fires the window and framebuffer size callbacks on the render
     * thread; Minecraft 26.x opens its window with SDL, which only learns a new size from the SDL
     * surface, so that is resized too. Both make the game set its viewport to the new size.
     * Main thread only.
     */
    override fun resize(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        com.movtery.zalithlauncher.bridge.ZLBridgeStates.onWindowChange()
        CallbackBridge.sendUpdateWindowSize(width, height)
        if (com.movtery.zalithlauncher.game.sdl.SdlBridge.sdlEnabled) {
            org.libsdl.app.SDLActivity.getSDLSurface()?.let { surface ->
                surface.surfaceChanged()
                surface.nativeResize(width, height)
            }
        }
        lastSize = width to height
    }

    /** The size last sent with [resize] or [launch], for diagnostics. */
    @Volatile var lastSize: Pair<Int, Int> = 0 to 0
        private set

    /** Is the game window an SDL window (Minecraft 26.x) rather than GLFW? */
    val usesSdl: Boolean get() = com.movtery.zalithlauncher.game.sdl.SdlBridge.sdlEnabled

    override fun sendInput(event: InputEvent) {
        when (event) {
            is InputEvent.Key -> CallbackBridge.sendKeycode(event.glfwKey, event.char, 0, event.mods, event.pressed)
            is InputEvent.Text -> CallbackBridge.sendChar(event.codepoint, 0)
            is InputEvent.CursorPos -> CallbackBridge.sendCursorPos(event.x, event.y)
            is InputEvent.CursorDelta -> CallbackBridge.sendCursorDelta(event.dx, event.dy)
            is InputEvent.MouseButton -> CallbackBridge.sendMouseButton(event.button, event.pressed)
            is InputEvent.Scroll -> CallbackBridge.sendScroll(event.dx, event.dy)
        }
    }

    fun isGrabbing() = CallbackBridge.isGrabbing()
    fun fps(): Int = runCatching { CallbackBridge.getCurrentFps() }.getOrDefault(0)

    override fun stop() {
        // The JVM cannot be unloaded; ending the game process is the only clean stop (upstream does the same).
        android.os.Process.killProcess(android.os.Process.myPid())
    }
}
