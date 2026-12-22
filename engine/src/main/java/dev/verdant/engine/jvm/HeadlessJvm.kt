/*
 * Headless JVM for installer programs, after Zalith Launcher 2 game/launch/JvmLauncher.kt and
 * game/download/jvm_server/JvmService.kt (GPL-3.0): the same runtime set-up as the game, in its
 * own process, without a window or renderer.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.jvm

import android.content.Context
import android.system.Os
import com.movtery.zalithlauncher.bridge.LoggerBridge
import com.movtery.zalithlauncher.bridge.ZLBridge
import com.movtery.zalithlauncher.bridge.ZLNativeInvoker
import com.movtery.zalithlauncher.context.GlobalContext
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import com.oracle.dalvik.VMLauncher
import dev.verdant.engine.internal.EnginePaths
import dev.verdant.engine.launch.RuntimeEnv
import dev.verdant.engine.runtime.RuntimesManager
import kotlinx.serialization.Serializable
import java.io.File

/** What the `:jvm` process should run. Paths are absolute. */
@Serializable
data class JvmJobSpec(
    val runtime: String,
    val args: List<String>,
    val workDir: String,
    val logFile: String,
    val resultFile: String,
    val ramMb: Int,
)

/** Runs [spec] in the current process (the `:jvm` installers and the `:server` Minecraft server use it). */
class HeadlessJvm(private val context: Context, private val spec: JvmJobSpec) {
    /** Blocks until the program's main method returns; System.exit ends the process through [writeResult]. */
    fun run(): Int {
        EnginePaths.init(context)
        GlobalContext = context
        File(spec.logFile).apply { parentFile?.mkdirs(); if (!exists()) createNewFile() } // opened without O_CREAT
        LoggerBridge.start(spec.logFile)
        val runtime = RuntimesManager.forceReload(spec.runtime)
        val env = RuntimeEnv(runtime)
        ZLBridge.setLdLibraryPath(env.runtimeLibraryPath())

        val libName = if (Architecture.is64BitsDevice) "lib64" else "lib"
        val vars = linkedMapOf(
            "POJAV_NATIVEDIR" to EnginePaths.nativeLib,
            "JAVA_HOME" to env.javaHome(),
            "HOME" to EnginePaths.filesExternal.absolutePath,
            "TMPDIR" to EnginePaths.cache.absolutePath,
            "LD_LIBRARY_PATH" to listOfNotNull("/system/$libName", "/vendor/$libName", EnginePaths.runtimeMod?.absolutePath, EnginePaths.nativeLib).joinToString(":"),
            "PATH" to listOfNotNull("${env.runtimeHome}/bin", Os.getenv("PATH")).joinToString(":"),
            "MOD_ANDROID_RUNTIME" to (EnginePaths.runtimeMod?.absolutePath ?: ""),
            "DALVIK_JAVAVM" to ZLBridge.getJavaVMPointer().toString(),
            "DALVIK_APPLICATION" to ZLBridge.jObjectToString(context.applicationContext),
        )
        if (runtime.javaVersion >= 11) {
            val jsph = if (runtime.javaVersion == 17) "libjsph17" else "libjsph21"
            if (File(EnginePaths.nativeLib).listFiles { _, n -> n.startsWith(jsph) }?.isNotEmpty() == true) vars["JSP"] = "${EnginePaths.nativeLib}/$jsph.so"
        }
        vars.forEach { (k, v) -> runCatching { Os.setenv(k, v, true) }.onFailure { Logger.error(TAG, "setenv $k failed", it) } }

        env.dlopenJavaRuntime()

        val args = buildList {
            add("${env.runtimeHome}/bin/java")
            add("-Xms256M"); add("-Xmx${spec.ramMb}M")
            add("-Djava.home=${env.javaHome()}")
            add("-Djava.io.tmpdir=${EnginePaths.cache.absolutePath}")
            add("-Duser.home=${spec.workDir}")
            add("-Duser.dir=${spec.workDir}")
            add("-Dos.name=Linux")
            add("-Djava.awt.headless=true")
            add("-Dfile.encoding=UTF-8")
            add("-Djdk.lang.Process.launchMechanism=FORK")
            addAll(spec.args)
        }
        LoggerBridge.appendTitle("JVM Args")
        args.forEach { LoggerBridge.appendInfo(it) }

        ZLNativeInvoker.onExitCallback = { code, _ -> writeResult(code) }
        ZLBridge.setupExitMethod(context.applicationContext)
        ZLBridge.initializeGameExitHook()
        File(spec.workDir).mkdirs()
        ZLBridge.chdir(spec.workDir)
        return VMLauncher.launchJVM(args.toTypedArray())
    }

    fun writeResult(code: Int) {
        runCatching { LoggerBridge.append("Java Exit code: $code") }
        runCatching { File(spec.resultFile).writeText("exit=$code\n") }
    }

    companion object { private const val TAG = "HeadlessJvm" }
}
