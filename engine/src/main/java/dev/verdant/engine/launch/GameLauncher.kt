/*
 * Port of Zalith Launcher 2 game/launch/{Launcher,GameLauncher,LaunchArgs,LibSortFix}.kt
 * (GPL-3.0; parts "Modified from PojavLauncher", LGPL-3.0). The JVM/env/library-path logic is
 * kept line-for-line where possible. Modified for Verdant Launcher: inputs come from a
 * LaunchRequest instead of Zalith's settings singletons and version model.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.launch

import android.content.Context
import android.os.Build
import android.os.LocaleList
import android.system.Os
import android.system.OsConstants
import android.util.ArrayMap
import com.google.gson.Gson
import com.movtery.zalithlauncher.bridge.LoggerBridge
import com.movtery.zalithlauncher.bridge.ZLBridge
import com.movtery.zalithlauncher.game.versioninfo.models.GameManifest
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import com.oracle.dalvik.VMLauncher
import dev.verdant.core.install.Libraries
import dev.verdant.engine.api.LaunchRequest
import dev.verdant.engine.internal.EnginePaths
import dev.verdant.engine.renderer.Renderer
import dev.verdant.engine.renderer.Renderers
import dev.verdant.engine.plugin.PluginRenderer
import dev.verdant.engine.plugin.Plugins
import dev.verdant.engine.versions.GameVersions
import dev.verdant.core.compat.ResolvedCompat
import dev.verdant.engine.runtime.Runtime
import dev.verdant.engine.runtime.RuntimesManager
import org.lwjgl.glfw.CallbackBridge
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.TimeZone
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLContext

private const val TAG = "GameLauncher"

class GameLauncher(
    private val context: Context,
    private val request: LaunchRequest,
    private val width: Int,
    private val height: Int,
    private val launcherName: String,
    private val launcherVersion: String,
) {
    /**
     * Shown after the version on the title screen (upstream "custom info"). Placeholders:
     * [launcher] = launcher name, [launcher_version] = launcher version. Blank = the version's own type.
     */
    private val versionType: String by lazy {
        (request.instance.settings.customInfo ?: request.global.customInfo)
            .replace("[launcher]", launcherName).replace("[launcher_version]", launcherVersion).trim()
            .ifBlank { manifest.type ?: "release" }
    }

    /** Keeps the offline skin server reachable for the game's lifetime. */
    private var skinServer: OfflineSkinServer? = null

    private val gson = Gson()
    private lateinit var runtime: Runtime
    private lateinit var manifest: GameManifest
    private lateinit var lwjglNativesDir: String
    private var lwjglVersion = 0
    private var jnaDir: File? = null
    private val renderer: Renderer by lazy {
        Plugins.load(context)
        Renderers.byId(request.resolvedRenderer) ?: Renderers.all.first()
    }
    private val pluginRenderer get() = renderer as? PluginRenderer
    private val nativePlugins by lazy { Plugins.natives.filter { it.packageName !in request.global.disabledNativePlugins } }
    private val gameHome = File(request.gameHome)
    private val compat = request.compat ?: dev.verdant.core.compat.ResolvedCompat()
    private val gameDir = File(request.gameDir)
    private val versionId = request.instance.versionId
    private val versionDir = File(gameHome, "versions/$versionId")

    private var launchGraphicsApi: String? = null
    private val runtimeHome: String by lazy { RuntimesManager.getRuntimeHome(runtime.name).absolutePath }
    private fun javaHome() = if (runtime.isJDK8) "$runtimeHome/jre" else runtimeHome
    private val is64 get() = Architecture.is64BitsDevice

    /** Blocks until the JVM exits; returns its exit code. */
    fun launch(): Int {
        GameVersions.gameHome = gameHome
        Plugins.load(context)
        manifest = loadMergedManifest(versionId)
        val clientJar = clientJarFor(manifest)

        jnaDir = findJna()
        CallbackBridge.nativeSetUseInputStackQueue(manifest.arguments != null)

        runtime = RuntimesManager.forceReload(request.resolvedRuntime ?: error("Runtime not resolved"))
        lwjglVersion = detectLwjglVersion(manifest)
        lwjglNativesDir = File(
            EnginePaths.components,
            "lwjgl/${lwjglDir()}/natives/${Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())}"
        ).absolutePath

        printLauncherInfo()
        gameDir.mkdirs()
        disableSplash(gameDir)
        val graphicsApi = request.resolvedGraphicsApi ?: request.instance.settings.graphicsApi ?: request.global.graphicsApi
        launchGraphicsApi = graphicsApi
        Options.apply(context, gameDir, width, height, request.instance.mcVersion, graphicsApi)
        LoggerBridge.appendInfo("Graphics API: $graphicsApi; options.txt " +
            (runCatching { File(gameDir, "options.txt").readLines().firstOrNull { it.startsWith("preferredGraphicsBackend:") } }.getOrNull() ?: "has no preferredGraphicsBackend"))
        // NeoForge's early loading window can't hand over to Minecraft's Vulkan renderer (upstream), and on
        // OpenGL its overlay reads the window's texture format back (glGetTexLevelParameteriv), which the GLES
        // translation answers with 0: "Couldn't find a matching vanilla TextureFormat" (NeoForge 1.21.11, D-107).
        // Without it NeoForge uses the vanilla loading overlay; the window is only a loading splash.
        if (request.instance.loader.name == "NEOFORGE") disableFmlEarlyWindow(gameDir)
        compat.applied.forEach { LoggerBridge.appendInfo("Compatibility override: $it") }

        val launchArgs = buildGameArgs(clientJar)
        val customArgs = request.instance.settings.jvmArgs?.takeIf { it.isNotBlank() } ?: request.global.jvmArgs
        return launchJvm(launchArgs, customArgs)
    }

    // ---------------------------------------------------------------- manifest

    /**
     * Reads a version JSON tolerantly: unknown fields are ignored, and a library or argument entry
     * in a format this launcher doesn't know is skipped with a warning instead of stopping the launch.
     */
    private fun readManifest(id: String): GameManifest {
        val text = File(gameHome, "versions/$id/$id.json").readText()
        return runCatching { gson.fromJson(text, GameManifest::class.java) }.getOrElse { first ->
            Logger.warning(TAG, "Version $id: strict read failed (${first.message}); skipping entries it can't read")
            val root = com.google.gson.JsonParser.parseString(text).asJsonObject
            root.getAsJsonArray("libraries")?.let { libs ->
                val kept = com.google.gson.JsonArray()
                libs.forEach { e ->
                    runCatching { gson.fromJson(e, GameManifest.Library::class.java); kept.add(e) }
                        .onFailure { LoggerBridge.appendInfo("WARNING: skipped library entry it can't read: $e") }
                }
                root.add("libraries", kept)
            }
            listOf("arguments", "logging", "javaVersion", "downloads", "assetIndex").forEach { key ->
                val el = root.get(key) ?: return@forEach
                val type = when (key) {
                    "arguments" -> GameManifest.Arguments::class.java; "logging" -> GameManifest.Logging::class.java
                    "javaVersion" -> GameManifest.JavaVersion::class.java; "downloads" -> GameManifest.Downloads::class.java
                    else -> GameManifest.AssetIndex::class.java
                }
                if (runCatching { gson.fromJson(el, type) }.isFailure) {
                    LoggerBridge.appendInfo("WARNING: ignored \"$key\" in version $id: format not understood")
                    root.remove(key)
                }
            }
            gson.fromJson(root, GameManifest::class.java)
        }
    }

    /** Resolves inheritsFrom chains (loader profiles on top of vanilla). */
    private fun loadMergedManifest(id: String): GameManifest {
        val child = readManifest(id)
        val parentId = child.inheritsFrom ?: return child
        val parent = loadMergedManifest(parentId)
        return GameManifest().apply {
            this.id = child.id
            inheritsFrom = parentId
            mainClass = child.mainClass ?: parent.mainClass
            type = child.type ?: parent.type
            assetIndex = child.rawAssetIndex ?: parent.rawAssetIndex
            assets = child.assets ?: parent.assets
            javaVersion = child.javaVersion ?: parent.javaVersion
            downloads = child.downloads ?: parent.downloads
            minecraftArguments = child.minecraftArguments ?: parent.minecraftArguments
            libraries = buildList {
                addAll(child.libraries.orEmpty())
                val names = child.libraries.orEmpty().mapNotNull { it.name?.substringBeforeLast(':') }.toSet()
                parent.libraries.orEmpty().filter { it.name?.substringBeforeLast(':') !in names }.forEach { add(it) }
            }
            if (child.arguments != null || parent.arguments != null) {
                arguments = GameManifest.Arguments().apply {
                    game = parent.arguments?.game.orEmpty() + child.arguments?.game.orEmpty()
                    jvm = parent.arguments?.jvm.orEmpty() + child.arguments?.jvm.orEmpty()
                }
            }
        }
    }

    private fun clientJarFor(m: GameManifest): File {
        val own = File(versionDir, "$versionId.jar")
        if (own.isFile) return own
        var id: String? = m.inheritsFrom
        while (id != null) {
            val jar = File(gameHome, "versions/$id/$id.jar")
            if (jar.isFile) return jar
            id = runCatching { readManifest(id).inheritsFrom }.getOrNull()
        }
        return own
    }

    private fun findJna(): File? {
        val version = manifest.libraries?.firstOrNull { it.name?.startsWith("net.java.dev.jna:jna:") == true }
            ?.name?.split(":")?.getOrNull(2)?.removeSuffix("-mojang") ?: return null
        listOf(EnginePaths.jna, File(EnginePaths.jnaDownloads, Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())))
            .forEach { root ->
                val dir = File(root, version)
                if (File(dir, "libjnidispatch.so").let { it.isFile && it.length() > 0 }) return dir
            }
        Logger.warning(TAG, "JNA native $version unavailable, using launcher default")
        return null
    }

    // ---------------------------------------------------------------- JVM

    private fun launchJvm(gameArgs: List<String>, userArgs: String): Int {
        ZLBridge.setLdLibraryPath(runtimeLibraryPath())

        LoggerBridge.appendTitle("Env Map")
        initEnv().forEach { (k, v) ->
            LoggerBridge.appendInfo("$k = $v")
            runCatching { Os.setenv(k, v, true) }.onFailure { Logger.error(TAG, "setenv $k failed", it) }
        }

        LoggerBridge.appendTitle("DLOPEN Java Runtime")
        dlopenJavaRuntime()
        ZLBridge.dlopen("${EnginePaths.nativeLib}/libopenal.so")
        LoggerBridge.appendTitle("DLOPEN Renderer")
        pluginRenderer?.dlopen?.forEach { lib -> if (!ZLBridge.dlopen(lib)) Logger.warning(TAG, "Plugin library $lib didn't load") }
        if (!ZLBridge.dlopen(renderer.library) && !ZLBridge.dlopen(findInLdLibPath(renderer.library))) {
            Logger.error(TAG, "Failed to load renderer ${renderer.library}")
        }

        val args = ResolvedCompat.removeArgs(javaArgs(userArgs), compat.removeJvmArgs, withValue = false).toMutableList()
        nativePlugins.forEach { args.addAll(it.jvmArgs) }
        progressFinalUserArgs(args, ramAllocation())
        if (sfpewEnabled()) args.add("-Dorg.lwjgl.opengl.libname=${sfpewLibrary()}")
        else args.add("-Dorg.lwjgl.opengl.libname=${renderer.library}")
        args.addAll(gameArgs)
        args.add(0, "$runtimeHome/bin/java")

        LoggerBridge.appendTitle("JVM Args")
        val it = args.iterator()
        while (it.hasNext()) {
            val a = it.next()
            LoggerBridge.appendInfo(a)
            if ((a == "--accessToken" || a.startsWith("--accessToken")) && it.hasNext()) { it.next(); LoggerBridge.appendInfo("********************") }
        }

        ZLBridge.setupExitMethod(context.applicationContext)
        ZLBridge.initializeGameExitHook()
        answerConsoleQuestions()
        ZLBridge.chdir(gameDir.absolutePath)

        val exitCode = VMLauncher.launchJVM(args.toTypedArray())
        LoggerBridge.append("Java Exit code: $exitCode")
        return exitCode
    }

    /**
     * Mods show desktop message boxes with LWJGL's tinyfd, which asks on the console when it finds no
     * dialog program. Nobody can type there, and at the end of the input it asks again forever, so the
     * game froze (Memory Settings in Better MC BMC2). Standard input gets "Cancel" and "No" ready
     * instead (D-126); the question itself is still in the log.
     */
    private fun answerConsoleQuestions() {
        runCatching {
            val answers = File(context.cacheDir, "console-answers.txt").apply { writeText("c\nn\n".repeat(4096)) }
            val fd = Os.open(answers.path, OsConstants.O_RDONLY, 0)
            Os.dup2(fd, 0)
            Os.close(fd)
            LoggerBridge.appendInfo("Console questions from mods are answered with Cancel/No")
        }.onFailure { Logger.error(TAG, "console answers not set", it) }
    }

    private fun ramAllocation(): Int = request.instance.settings.ramMb ?: request.global.ramMb

    private fun javaArgs(userArgumentsString: String): List<String> {
        val userArguments = userArgumentsString.splitPreservingQuotes().toMutableList()
        val resolv = ensureDNSConfig()
        val overridable = linkedMapOf(
            "java.home" to javaHome(),
            "java.io.tmpdir" to EnginePaths.cache.absolutePath,
            "jna.boot.library.path" to (jnaDir?.absolutePath ?: EnginePaths.nativeLib),
            "user.home" to gameHome.absolutePath,
            "user.language" to (System.getProperty("user.language") ?: "en"),
            "user.country" to Locale.getDefault().country,
            "user.timezone" to TimeZone.getDefault().id,
            "os.name" to "Linux",
            "os.version" to "Android-${Build.VERSION.RELEASE}",
            "pojav.path.minecraft" to gameHome.absolutePath,
            "pojav.path.private.account" to EnginePaths.dataBases.absolutePath,
            "org.lwjgl.vulkan.libname" to "libvulkan.so",
            "org.lwjgl.librarypath" to lwjglNativesDir,
            "glfwstub.windowWidth" to width.toString(),
            "glfwstub.windowHeight" to height.toString(),
            "glfwstub.initEgl" to "false",
            "ext.net.resolvPath" to resolv.absolutePath,
            "log4j2.formatMsgNoLookups" to "true",
            "java.rmi.server.useCodebaseOnly" to "true",
            "com.sun.jndi.rmi.object.trustURLCodebase" to "false",
            "com.sun.jndi.cosnaming.object.trustURLCodebase" to "false",
            "net.minecraft.clientmodname" to launcherName,
            "fml.earlyprogresswindow" to "false",
            "fml.ignoreInvalidMinecraftCertificates" to "true",
            "fml.ignorePatchDiscrepancies" to "true",
            "loader.disable_forked_guis" to "true",
            "jdk.lang.Process.launchMechanism" to "FORK",
            "sodium.checks.issue2561" to "false",
            "file.encoding" to "UTF-8",
            "sun.stdout.encoding" to "UTF-8",
            "sun.stderr.encoding" to "UTF-8",
            "cpu.name" to socName(),
        )
        if (request.instance.mcVersion == "1.7.2" && request.instance.loader.name == "FORGE") overridable["sort.patch"] = "true"
        val additional = overridable.map { "-D${it.key}=${it.value}" }.filter { arg ->
            val key = arg.substringBefore('=')
            userArguments.none { it.startsWith(key) }
        }
        userArguments += additional
        return userArguments
    }

    private fun ensureDNSConfig(): File {
        val file = File(EnginePaths.engineHome, "resolv.conf")
        val servers = buildSet {
            if (LocaleList.getDefault().get(0).country == "CN") { add("223.5.5.5"); add("119.29.29.29") }
            else { add("1.1.1.1"); add("1.0.0.1") }
        }
        val text = servers.joinToString("\n") { "nameserver $it" }
        runCatching { if (!file.exists() || file.readText().trim() != text) file.writeText(text) }
        return file
    }

    private fun progressFinalUserArgs(args: MutableList<String>, ramMb: Int) {
        listOf("-Xms", "-Xmx", "-d32", "-d64", "-Xint", "-XX:+UseTransparentHugePages", "-XX:+UseLargePagesInMetaspace",
            "-XX:+UseLargePages", "-Dorg.lwjgl.opengl.libname", "-Dorg.lwjgl.freetype.libname", "-XX:ActiveProcessorCount")
            .forEach { p -> args.removeAll { it.startsWith(p) } }
        args.add("-Xms${ramMb}M")
        args.add("-Xmx${ramMb}M")
        args.add("-Dorg.lwjgl.openal.libname=${EnginePaths.nativeLib}/libopenal.so")
        args.add("-Dorg.lwjgl.freetype.libname=${File(lwjglNativesDir, "libfreetype.so").absolutePath}")
        args.add("-Dorg.lwjgl.spvc.libname=spirv-cross-c-shared")
        args.add("-Dorg.lwjgl.system.allocator=system")
        args.add("-XX:ActiveProcessorCount=${java.lang.Runtime.getRuntime().availableProcessors()}")
    }

    private val env by lazy { RuntimeEnv(runtime) }

    private fun runtimeLibraryPath(): String =
        env.runtimeLibraryPath(
            beforeNative = listOf(lwjglNativesDir),
            afterNative = listOfNotNull(jnaDir?.absolutePath, pluginRenderer?.path, Plugins.ffmpegLibraryDir) + nativePlugins.map { it.path },
        )

    private fun libraryPath(): String {
        val libName = if (is64) "lib64" else "lib"
        return listOfNotNull(
            lwjglNativesDir, "/system/$libName", "/vendor/$libName", "/vendor/$libName/hw", "/system_ext/$libName",
            EnginePaths.runtimeMod?.absolutePath, EnginePaths.nativeLib, pluginRenderer?.path, Plugins.ffmpegLibraryDir
        ).joinToString(":")
    }

    private fun findInLdLibPath(lib: String): String =
        libraryPath().split(":").map { File(it, lib) }.firstOrNull { it.isFile }?.absolutePath ?: lib

    private fun dlopenJavaRuntime() = env.dlopenJavaRuntime()

    private fun initEnv(): Map<String, String> {
        val env = ArrayMap<String, String>()
        env["POJAV_NATIVEDIR"] = EnginePaths.nativeLib
        env["JAVA_HOME"] = javaHome()
        env["HOME"] = EnginePaths.filesExternal.absolutePath
        env["TMPDIR"] = EnginePaths.cache.absolutePath
        env["LD_LIBRARY_PATH"] = libraryPath()
        env["PATH"] = listOfNotNull("$runtimeHome/bin", Plugins.ffmpegBinDir, Os.getenv("PATH")).joinToString(":")
        Plugins.ffmpegExecutable()?.let { env["POJAV_FFMPEG_PATH"] = it }
        env["AWTSTUB_WIDTH"] = width.toString()
        env["AWTSTUB_HEIGHT"] = height.toString()
        env["MOD_ANDROID_RUNTIME"] = EnginePaths.runtimeMod?.absolutePath ?: ""
        env["DALVIK_JAVAVM"] = ZLBridge.getJavaVMPointer().toString()
        env["DALVIK_APPLICATION"] = ZLBridge.jObjectToString(context.applicationContext)
        env["ALSOFT_DRIVERS"] = "opensl"
        val driver = Plugins.driver(request.instance.settings.driver ?: request.global.vulkanDriver.ifBlank { null })
        env["DRIVER_PATH"] = driver.path // bundled Turnip (the app's own library folder) or a driver plugin's
        // Which Vulkan driver the native loader hands to Minecraft's Vulkan renderer and Zink ("1" = the
        // system libvulkan.so, "0" = Turnip first); prepare() decided it (VulkanDriverPolicy).
        val vk = request.vulkanDriver
        env["POJAV_ZINK_PREFER_SYSTEM_DRIVER"] = if (vk?.preferSystem ?: request.global.zinkPreferSystemDriver) "1" else "0"
        vk?.gpu?.let { LoggerBridge.appendInfo("GPU (for compat rules): $it, model ${Build.MODEL}") }
        LoggerBridge.appendInfo(if (vk != null) "Vulkan driver: ${vk.driver} (${vk.reason})"
            else "Vulkan driver: ${if (request.global.zinkPreferSystemDriver) "System driver" else driver.name} (Zink setting; no choice from prepare)")
        if (request.global.dumpShaders) env["LIBGL_VGPU_DUMP"] = "1"

        if (runtime.javaVersion >= 11) {
            val jsph = if (runtime.javaVersion == 17) "libjsph17" else "libjsph21"
            if (File(EnginePaths.nativeLib).listFiles { _, n -> n.startsWith(jsph) }?.isNotEmpty() == true) {
                env["JSP"] = "${EnginePaths.nativeLib}/$jsph.so"
            }
        }
        loaderEnvKey()?.let { env[it] = "1" }
        setRendererEnv(env)
        env["VERDANT_VERSION"] = launcherVersion
        env.putAll(compat.env)
        if (File(gameDir, "config/lwjgl3ify.cfg").isFile) {
            val xdg = File(gameDir, ".local/share").apply { mkdirs() }
            env["XDG_DATA_HOME"] = xdg.absolutePath
        }
        return env
    }

    private fun loaderEnvKey(): String? = when (request.instance.loader.name) {
        "FORGE" -> "INST_FORGE"; "NEOFORGE" -> "INST_NEOFORGE"; "FABRIC" -> "INST_FABRIC"; "QUILT" -> "INST_QUILT"
        "OPTIFINE" -> "INST_OPTIFINE"; "CLEANROOM" -> "INST_FORGE"; "LEGACY_FABRIC" -> "INST_FABRIC"; else -> null
    }

    private fun sfpewLibrary() = "${EnginePaths.nativeLib}/libSimpleFPEWrapper.so"
    private fun sfpewEnabled() = (request.global.sfpewLayer ?: renderer.supportsSfpewByDefault) && File(sfpewLibrary()).exists() && !fpeEmulatorModPresent()

    private fun fpeEmulatorModPresent(): Boolean =
        File(gameDir, "mods").listFiles()?.any { f -> f.name.endsWith(".jar") && listOf("angelica", "actinium").any { f.name.lowercase().contains(it) } } == true

    private fun setRendererEnv(env: MutableMap<String, String>) {
        val r = renderer
        env["SDL_OPENGL_LIBRARY"] = r.id
        if (r.id.startsWith("opengles2")) {
            env["LIBGL_ES"] = "2"; env["LIBGL_MIPMAP"] = "3"; env["LIBGL_NOERROR"] = "1"
            env["LIBGL_NOINTOVLHACK"] = "1"; env["LIBGL_NORMALIZE"] = "1"
        }
        env += r.env()
        r.egl?.let { egl ->
            env["POJAVEXEC_EGL"] = egl
            val path = if (egl.startsWith("/")) egl else "${EnginePaths.nativeLib}/$egl"
            if (File(path).isFile) env["SDL_EGL_LIBRARY"] = path
        }
        env["POJAV_RENDERER"] = r.id
        if (sfpewEnabled()) {
            env["SFPEW_LAYER"] = "1"
            env["SFPEW_EGL"] = env["SDL_EGL_LIBRARY"] ?: env["POJAVEXEC_EGL"] ?: "libEGL.so"
            env["SDL_OPENGL_LIBRARY"] = sfpewLibrary()
            env["SDL_EGL_LIBRARY"] = sfpewLibrary()
        }
        if (r.mesaBased) {
            env["LIB_MESA_NAME"] = r.library
            env["MESA_GLSL_CACHE_DIR"] = EnginePaths.cache.absolutePath
        }
        if (r.needsZinkDriverOverride) {
            env["MESA_LOADER_DRIVER_OVERRIDE"] = "zink"; env["MESA_GL_VERSION_OVERRIDE"] = "4.6"
            env["MESA_GLSL_VERSION_OVERRIDE"] = "460"; env["force_glsl_extensions_warn"] = "true"
            env["allow_higher_compat_version"] = "true"; env["allow_glsl_extension_directive_midshader"] = "true"
        }
        if (!env.containsKey("LIBGL_ES")) {
            val gles = detectedGlesVersion()
            env["LIBGL_ES"] = when {
                gles < 3 -> "2"
                r.id.startsWith("opengles") -> r.id.replace("opengles", "").replace("_5", "")
                else -> "3"
            }
        }
    }

    // ---------------------------------------------------------------- game args (LaunchArgs port)

    private fun buildGameArgs(clientJar: File): List<String> {
        val list = mutableListOf<String>()
        list += ResolvedCompat.removeArgs(launchJavaArgs(clientJar) + minecraftJvmArgs(clientJar), compat.removeJvmArgs, withValue = false)
        list += compat.jvmArgs
        // Opens the main class's package to mio.Wrapper (on the class path), which calls main reflectively.
        // "module/package" only names a module when the main class is on a module path (Forge's
        // BootstrapLauncher, whose module and package share a name); for a class-path main class such as
        // Fabric's KnotClient there is no such module, and Java only warns "Unknown module".
        if (runtime.javaVersion > 8 && mainClassOnModulePath()) {
            val pkg = manifest.mainClass.substringBeforeLast('.')
            list += "--add-exports"; list += "$pkg/$pkg=ALL-UNNAMED"
        }
        list += "mio.Wrapper"
        list += manifest.mainClass
        list += ResolvedCompat.removeArgs(minecraftClientArgs(), compat.removeGameArgs, withValue = true)
        val world = request.joinWorld?.takeIf { it.isNotBlank() && supportsQuickPlay("--quickPlaySingleplayer") }
        if (world != null) { list += "--quickPlaySingleplayer"; list += world }
        else (request.joinServer ?: request.instance.settings.serverIp)?.takeIf { it.isNotBlank() }?.let { addr ->
            val host = addr.substringBefore(':'); val port = addr.substringAfter(':', "25565")
            if (supportsQuickPlay()) {
                list += "--quickPlayMultiplayer"; list += "$host:$port"
            } else { list += "--server"; list += host; list += "--port"; list += port }
        }
        val userGameArgs = request.instance.settings.gameArgs?.splitPreservingQuotes().orEmpty()
        graphicsBackendArg(clientJar)?.takeIf { "--graphicsBackend" !in userGameArgs && "--graphicsBackend" !in compat.gameArgs }?.let {
            list += "--graphicsBackend"; list += it
            LoggerBridge.appendInfo("Graphics API: passing --graphicsBackend $it")
        }
        list += userGameArgs
        list += compat.gameArgs
        return list
    }

    /**
     * Minecraft 26.x reads "Prefer OpenGL/Vulkan" from options.txt, but a launch on the emulator
     * showed the game starting with "default" (which tries Vulkan first) although the launcher had
     * just written "opengl". The game's own launch argument --graphicsBackend decides the order
     * reliably ([GL, Vulkan] for opengl, [Vulkan, GL] for vulkan; the other one stays the fallback),
     * so it is passed when the Graphics API is Vulkan or OpenGL and the version's Main knows it.
     * "default" leaves the choice to the game and its options screen.
     */
    private fun graphicsBackendArg(clientJar: File): String? {
        val api = launchGraphicsApi?.takeIf { it == "vulkan" || it == "opengl" } ?: return null
        val knows = runCatching {
            java.util.zip.ZipFile(clientJar).use { z ->
                val e = z.getEntry("net/minecraft/client/main/Main.class") ?: return@use false
                String(z.getInputStream(e).use { it.readBytes() }, Charsets.ISO_8859_1).contains("graphicsBackend")
            }
        }.getOrDefault(false)
        return if (knows) api else null
    }

    private fun mainClassOnModulePath(): Boolean =
        manifest.arguments?.jvm.orEmpty().mapNotNull { it as? String }.any { it == "-p" || it == "--module-path" || it.startsWith("--module-path=") }

    /** The version's own arguments offer --quickPlayMultiplayer (read from the JSON, not the version number). */
    private fun supportsQuickPlay(flag: String = "--quickPlayMultiplayer"): Boolean =
        manifest.arguments?.game.orEmpty().any { it.toString().contains(flag) }

    private fun launchJavaArgs(clientJar: File): List<String> {
        val args = mutableListOf<String>()
        val acc = request.account
        if (acc.type.name == "AUTHLIB_INJECTOR" && acc.authServerUrl != null) {
            val base = acc.authServerUrl!!
            if (dev.verdant.core.auth.YggdrasilAuth.isNide8(base)) {
                args += "-javaagent:${EnginePaths.nide8Auth.absolutePath}=${base.trimEnd('/').substringAfterLast('/')}"
                args += "-Dnide8auth.client=true"
            } else {
                args += "-javaagent:${EnginePaths.authlibInjector.absolutePath}=$base"
                args += "-Dauthlibinjector.side=client"
            }
        }
        OfflineSkinServer.forAccount(acc)?.let { (server, agentArgs) ->
            skinServer = server
            LoggerBridge.append("Using offline skin server on port ${server.port}")
            args += agentArgs
        }
        args += cacioArgs(runtime.javaVersion == 8)
        args += "-javaagent:${EnginePaths.mioLibPatcher.absolutePath}"
        args += checkedExtraArgs(request.extraJvmArgs)

        val log4j = File(versionDir, "log4j2.xml")
        if (!log4j.exists()) runCatching {
            val legacy = GameVersions.releasedBefore(request.instance.mcVersion, "2017-06-02T13:50:27+00:00") // 1.12
            val asset = if (legacy) "components/log4j-1.7.xml" else "components/log4j-1.12.xml"
            log4j.parentFile?.mkdirs()
            context.assets.open(asset).use { i -> log4j.outputStream().use { i.copyTo(it) } }
        }.onFailure { Logger.warning(TAG, "Failed to write fallback log4j config", it) }
        args += "-Dlog4j.configurationFile=${log4j.absolutePath}"
        args += "-Dminecraft.client.jar=${clientJar.absolutePath}"
        args += "-Dminecraft.launcher.brand=$launcherName"
        args += "-Dminecraft.launcher.version=$launcherVersion"
        return args
    }

    /** [extra] without any -javaagent whose jar is missing (the JVM would refuse to start). */
    private fun checkedExtraArgs(extra: List<String>): List<String> = ExtraJvmArgs.checked(extra) { msg -> LoggerBridge.appendInfo(msg) }

    private fun cacioArgs(isJava8: Boolean): List<String> {
        val a = mutableListOf(
            "-Djava.awt.headless=false",
            "-Dcacio.managed.screensize=${width}x${height}",
            "-Dcacio.font.fontmanager=sun.awt.X11FontManager",
            "-Dcacio.font.fontscaler=sun.font.FreetypeFontScaler",
            "-Dswing.defaultlaf=javax.swing.plaf.nimbus.NimbusLookAndFeel",
        )
        if (isJava8) {
            a += "-Dawt.toolkit=net.java.openjdk.cacio.ctc.CTCToolkit"
            a += "-Djava.awt.graphicsenv=net.java.openjdk.cacio.ctc.CTCGraphicsEnvironment"
        } else {
            a += "-Dawt.toolkit=com.github.caciocavallosilano.cacio.ctc.CTCToolkit"
            a += "-Djava.awt.graphicsenv=com.github.caciocavallosilano.cacio.ctc.CTCGraphicsEnvironment"
            a += "-javaagent:${EnginePaths.cacio17Agent.absolutePath}"
            listOf("java.desktop/java.awt", "java.desktop/java.awt.peer", "java.desktop/sun.awt.image", "java.desktop/sun.java2d",
                "java.desktop/java.awt.dnd.peer", "java.desktop/sun.awt", "java.desktop/sun.awt.event", "java.desktop/sun.awt.datatransfer",
                "java.desktop/sun.font").forEach { a += "--add-exports=$it=ALL-UNNAMED" }
            // Newer Java (24+) has no java.base/sun.security.action: exporting it only prints a warning.
            if (runtime.javaVersion < 24) a += "--add-exports=java.base/sun.security.action=ALL-UNNAMED"
            listOf("java.base/java.util", "java.desktop/java.awt", "java.desktop/sun.font", "java.desktop/sun.java2d",
                "java.base/java.lang.reflect", "java.base/java.net").forEach { a += "--add-opens=$it=ALL-UNNAMED" }
        }
        val dir = if (isJava8) EnginePaths.cacio8 else EnginePaths.cacio17
        val cp = StringBuilder("-Xbootclasspath/").append(if (isJava8) "p" else "a")
        dir.listFiles()?.filter { it.name.endsWith(".jar") }?.forEach { cp.append(":").append(it.absolutePath) }
        a += cp.toString()
        return a
    }

    /** The bundled LWJGL folder: an override's choice when that folder exists, else by the version's LWJGL. */
    private fun lwjglDir(): String =
        compat.lwjgl?.takeIf { File(EnginePaths.components, "lwjgl/$it").isDirectory } ?: lwjglVersionDir(lwjglVersion)

    private fun disableFmlEarlyWindow(dir: File) = runCatching {
        val toml = File(dir, "config/fml.toml").apply { parentFile?.mkdirs() }
        val off = "earlyWindowControl = false"
        if (!toml.isFile) { toml.writeText("$off\n"); return@runCatching }
        val lines = toml.readLines()
        val key = lines.firstOrNull { it.trim().startsWith("earlyWindowControl") }
        if (key == null) toml.writeText((listOf(off) + lines).joinToString("\n", postfix = "\n"))
        else if (key.substringAfter('=').substringBefore('#').trim().trim('"', '\'').equals("true", true))
            toml.writeText(lines.joinToString("\n", postfix = "\n") { if (it == key) key.replaceFirst(Regex("true", RegexOption.IGNORE_CASE), "false") else it })
    }.onFailure { Logger.warning(TAG, "Couldn't turn off FML's early window", it) }

    private fun lwjglClassPath(): String {
        val versionDir = lwjglDir()
        val dir = File(EnginePaths.components, "lwjgl/$versionDir")
        val isLwjgl2 = lwjglVersion in 1..299
        return dir.listFiles { f -> f.name.endsWith(".jar") }
            ?.sortedBy { f ->
                when (f.name) { "lwjgl.jar" -> 0; "lwjgl-$versionDir-merged-modules.jar" -> 1; "lwjgl-lwjglx.jar" -> 3; else -> 2 }
            }
            ?.filter { isLwjgl2 || it.name != "lwjgl-lwjglx.jar" }
            ?.joinToString(":") { it.absolutePath } ?: ""
    }

    private fun libraryClassPath(clientJar: File): List<String> {
        val libs = LinkedHashMap<String, String>()
        val libRoot = File(gameHome, "libraries").absolutePath
        for (lib in manifest.libraries.orEmpty()) {
            val name = lib.name ?: continue
            if (!(GameManifest.Rule.checkRules(lib.rules) && !lib.isNative)) continue
            if (Libraries.isFiltered(name)) continue
            val patch = compat.libraries.firstOrNull { p -> name == p.match || name.startsWith(p.match + ":") }
            if (patch?.remove == true) { LoggerBridge.appendInfo("Override: removed library $name"); continue }
            val path = patch?.replace?.let { Libraries.pathOf(it) }?.also { LoggerBridge.appendInfo("Override: $name -> ${patch.replace}") }
                ?: Libraries.replacementFor(name)?.path ?: lib.downloads?.artifact?.path ?: Libraries.pathOf(name)
            if (name.startsWith("org.ow2.asm:asm:")) libs.keys.filter { it.startsWith("org.ow2.asm:asm-all:") }.forEach { libs.remove(it) }
            libs[name] = "$libRoot/$path"
        }
        return libs.values.filter { File(it).exists().also { e -> if (!e) Logger.debug(TAG, "Ignored missing library $it") } } +
                listOfNotNull(clientJar.takeIf { it.exists() }?.absolutePath)
    }

    /** MioLibPatcher's OSHI stub as a class-path jar, so Knot and module layers can load it ([AgentStubs]). */
    private fun agentStubJar(): String? {
        if (!AgentStubs.needed(manifest.libraries.orEmpty().mapNotNull { it.name })) return null
        val jar = runCatching { AgentStubs.extract(EnginePaths.mioLibPatcher, File(EnginePaths.engineHome, "agent-stubs/verdant-oshi-stub.jar")) }
            .onFailure { Logger.warning(TAG, "Couldn't extract MioLibPatcher's OSHI stub", it) }.getOrNull()
        LoggerBridge.appendInfo(if (jar != null) "OSHI: MioLibPatcher's stub is on the class path (${jar.name})"
            else "OSHI: MioLibPatcher has no stub classes; OSHI may not read CPU and memory")
        return jar?.absolutePath
    }

    private fun minecraftJvmArgs(clientJar: File): List<String> {
        val classPath = (listOf(lwjglClassPath(), EnginePaths.mioLaunchWrapper.absolutePath) + listOfNotNull(agentStubJar()) +
            libraryClassPath(clientJar)).joinToString(":")
        val vars = mapOf(
            "classpath_separator" to ":",
            "library_directory" to File(gameHome, "libraries").absolutePath,
            "version_name" to manifest.id,
            // Modern Forge/NeoForge list the game jar in -DignoreList; the installer appends ${primary_jar_name}.
            "primary_jar_name" to clientJar.name,
            "natives_directory" to runtimeLibraryPath(),
            "launcher_name" to launcherName,
            "launcher_version" to launcherVersion,
            "version_type" to versionType,
        )
        var hasClasspath = false
        val jvm = manifest.arguments?.jvm.orEmpty().mapNotNull { (it as? String) }.map { arg ->
            when {
                arg.startsWith("-Djava.library.path=") -> "-Djava.library.path=\${natives_directory}"
                // The instance may share the parent's jar (versions/1.20.1/1.20.1.jar) instead of a copy named
                // after the loader version; list both, or the module layer sees two "minecraft" modules.
                arg.startsWith("-DignoreList=") -> listOf("$versionId.jar", clientJar.name).distinct().fold(arg) { a, n -> "$a,$n" }
                arg.contains("-Dio.netty.native.workdir") || arg.contains("-Djna.tmpdir") ||
                        arg.contains("-Dorg.lwjgl.system.SharedLibraryExtractPath") ->
                    arg.replace("\${natives_directory}", EnginePaths.cache.absolutePath)
                arg == "\${classpath}" -> { hasClasspath = true; classPath }
                else -> arg
            }
        }.map { substitute(it, vars) }
        return if (hasClasspath) jvm else jvm + listOf("-cp", classPath)
    }

    private fun minecraftClientArgs(): List<String> {
        val acc = request.account
        val assetsRoot = File(gameHome, "assets").absolutePath
        val assetIndexId = manifest.assetIndex?.id ?: manifest.assets ?: request.instance.mcVersion
        val virtualDir = File(assetsRoot, "virtual/$assetIndexId")
        val vars = mapOf(
            "auth_session" to acc.accessToken,
            "auth_access_token" to acc.accessToken,
            "auth_player_name" to acc.username,
            "auth_uuid" to acc.uuid.replace("-", ""),
            "auth_xuid" to (acc.xuid ?: ""),
            "assets_root" to assetsRoot,
            "assets_index_name" to assetIndexId,
            "game_assets" to if (virtualDir.isDirectory) virtualDir.absolutePath else assetsRoot,
            "game_directory" to gameDir.absolutePath,
            "user_properties" to "{}",
            "user_type" to "msa",
            "version_name" to manifest.id,
            "launcher_name" to launcherName,
            "launcher_version" to launcherVersion,
            "version_type" to versionType,
            "clientid" to "",
            "resolution_width" to width.toString(),
            "resolution_height" to height.toString(),
        )
        val raw = manifest.minecraftArguments ?: manifest.arguments?.game.orEmpty().filterIsInstance<String>().joinToString(" ")
        return raw.split(" ").filter { it.isNotEmpty() }.map { substitute(it, vars) }
    }

    private fun substitute(arg: String, vars: Map<String, String>) =
        vars.entries.fold(arg) { acc, (k, v) -> acc.replace("\${$k}", v) }

    // ---------------------------------------------------------------- misc

    private fun disableSplash(dir: File) {
        val cfg = File(dir, "config").apply { mkdirs() }
        val f = File(cfg, "splash.properties")
        runCatching {
            val content = if (f.exists()) f.readText() else "enabled=true"
            if (content.contains("enabled=true")) f.writeText(content.replace("enabled=true", "enabled=false"))
        }
    }

    private fun printLauncherInfo() {
        LoggerBridge.appendTitle("Launch Minecraft")
        LoggerBridge.appendInfo("Launcher: $launcherName $launcherVersion")
        LoggerBridge.appendInfo("Architecture: ${Architecture.archAsString(Architecture.getDeviceArchitecture())}")
        LoggerBridge.appendInfo("Device: ${Build.MANUFACTURER} ${Build.MODEL} (API ${Build.VERSION.SDK_INT}, SoC ${socName()})")
        LoggerBridge.appendInfo("Renderer: ${renderer.name}")
        LoggerBridge.appendInfo("Version: ${request.instance.versionId} (MC ${request.instance.mcVersion}, ${request.instance.loader})")
        LoggerBridge.appendInfo("Game dir: ${gameDir.absolutePath}")
        LoggerBridge.appendInfo("Java runtime: ${runtime.name} (${runtime.versionString})")
        LoggerBridge.appendInfo("LWJGL: ${lwjglDir()}")
        LoggerBridge.appendInfo("Account: ${request.account.username} (${request.account.type})")
        LoggerBridge.appendInfo("RAM: ${ramAllocation()} MB, resolution ${width}x$height")
    }

    private fun socName(): String = runCatching {
        ProcessBuilder("getprop", "ro.soc.model").start().inputStream.bufferedReader().use { it.readLine() }
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: Build.HARDWARE

    private fun detectedGlesVersion(): Int {
        val egl = EGLContext.getEGL() as EGL10
        val display = egl.eglGetDisplay(EGL10.EGL_DEFAULT_DISPLAY)
        if (!egl.eglInitialize(display, null)) return -3
        try {
            val es3 = egl.eglQueryString(display, EGL10.EGL_EXTENSIONS).split(' ').contains("EGL_KHR_create_context")
            val num = IntArray(1)
            if (!egl.eglGetConfigs(display, null, 0, num)) return -2
            val configs = arrayOfNulls<EGLConfig>(num[0])
            if (!egl.eglGetConfigs(display, configs, num[0], num)) return -1
            var best = 0
            val v = IntArray(1)
            for (i in 0 until num[0]) {
                if (!egl.eglGetConfigAttrib(display, configs[i], EGL10.EGL_RENDERABLE_TYPE, v)) continue
                best = when {
                    es3 && (v[0] and 0x40) == 0x40 -> maxOf(best, 3)
                    (v[0] and 0x4) == 0x4 -> maxOf(best, 2)
                    (v[0] and 0x1) == 0x1 -> maxOf(best, 1)
                    else -> best
                }
            }
            return best
        } finally { egl.eglTerminate(display) }
    }
}

fun detectLwjglVersion(m: GameManifest): Int {
    for (lib in m.libraries.orEmpty()) {
        val name = lib.name ?: continue
        val prefix = when {
            name.startsWith("org.lwjgl.lwjgl:lwjgl:") -> "org.lwjgl.lwjgl:lwjgl:"
            name.startsWith("org.lwjgl:lwjgl:") -> "org.lwjgl:lwjgl:"
            else -> continue
        }
        val v = name.substring(prefix.length).takeWhile { it.isDigit() || it == '.' }.filter { it != '.' }.toIntOrNull()
        if (v != null && v in 200..999) return v
    }
    return 0
}

fun lwjglVersionDir(v: Int) = if (v >= 341) "3.4.1" else "3.3.3"


fun String.splitPreservingQuotes(delimiter: Char = ' '): List<String> {
    val result = mutableListOf<String>()
    val cur = StringBuilder()
    var inQuotes = false
    for ((i, c) in withIndex()) {
        when {
            c == '"' && (i == 0 || this[i - 1] != '\\') -> inQuotes = !inQuotes
            (if (delimiter == ' ') c.isWhitespace() else c == delimiter) && !inQuotes -> {
                if (cur.isNotEmpty()) { result.add(cur.toString()); cur.clear() }
            }
            else -> cur.append(c)
        }
    }
    if (cur.isNotEmpty()) result.add(cur.toString())
    return result
}
