/*
 * Java runtime paths and loading, taken unchanged from GameLauncher (a port of Zalith
 * Launcher 2 game/launch/Launcher.kt, GPL-3.0) so the game and the installer JVM share it.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.launch

import com.movtery.zalithlauncher.bridge.ZLBridge
import com.movtery.zalithlauncher.utils.device.Architecture
import dev.verdant.engine.internal.EnginePaths
import dev.verdant.engine.runtime.Runtime
import dev.verdant.engine.runtime.RuntimesManager
import java.io.File
import java.io.IOException

internal class RuntimeEnv(val runtime: Runtime) {
    val runtimeHome: String = RuntimesManager.getRuntimeHome(runtime.name).absolutePath
    fun javaHome() = if (runtime.isJDK8) "$runtimeHome/jre" else runtimeHome
    private val is64 get() = Architecture.is64BitsDevice

    fun javaLibDir(): String {
        val arch = runtime.arch?.let { if (Architecture.archAsInt(it) == Architecture.ARCH_X86) "i386/i486/i586" else it }
            ?: throw IOException("Unsupported runtime ${runtime.name}: arch is null")
        var libDir = "/lib"
        arch.split("/").forEach { a -> if (File(runtimeHome, "lib/$a").isDirectory) libDir = "/lib/$a" }
        return libDir
    }

    fun jvmLibDir(): String {
        val path = (if (RuntimesManager.isJDK8(runtimeHome)) "/jre" else "") + javaLibDir()
        return if (File("$runtimeHome$path/server/libjvm.so").exists()) "/server" else "/client"
    }

    /** `LD_LIBRARY_PATH` for the JVM: runtime libs, system libs, then [extra] before and after the engine's own libs. */
    fun runtimeLibraryPath(beforeNative: List<String> = emptyList(), afterNative: List<String> = emptyList()): String {
        val javaLib = javaLibDir(); val jvmLib = jvmLibDir()
        val libName = if (is64) "lib64" else "lib"
        return buildList {
            add("$runtimeHome$javaLib/jli")
            if (runtime.isJDK8) add("$runtimeHome/jre$javaLib$jvmLib:$runtimeHome/jre$javaLib")
            else add("$runtimeHome$javaLib$jvmLib")
            add("/system/$libName"); add("/vendor/$libName"); add("/vendor/$libName/hw"); add("/system_ext/$libName")
            add(EnginePaths.jna.absolutePath)
            EnginePaths.runtimeMod?.absolutePath?.let { add(it) }
            addAll(beforeNative)
            add(EnginePaths.nativeLib)
            addAll(afterNative)
        }.joinToString(":")
    }

    private fun locateLibs(dir: File): List<File> = dir.listFiles()?.flatMap {
        when {
            it.isFile && it.name.endsWith(".so") -> listOf(it)
            it.isDirectory -> locateLibs(it)
            else -> emptyList()
        }
    } ?: emptyList()

    fun dlopenJavaRuntime() {
        var javaLib = "$runtimeHome${javaLibDir()}"
        val jli = if (File("$javaLib/jli/libjli.so").exists()) "$javaLib/jli" else javaLib
        if (runtime.isJDK8) javaLib = "$runtimeHome/jre${javaLibDir()}"
        val jvm = "$javaLib${jvmLibDir()}"
        ZLBridge.dlopen("$jli/libjli.so")
        ZLBridge.dlopen("$jvm/libjvm.so")
        listOf("libfreetype.so", "libverify.so", "libjava.so", "libnet.so", "libnio.so", "libawt.so", "libawt_headless.so", "libfontmanager.so")
            .forEach { ZLBridge.dlopen("$javaLib/$it") }
        locateLibs(File(runtimeHome)).forEach { ZLBridge.dlopen(it.absolutePath) }
    }
}
