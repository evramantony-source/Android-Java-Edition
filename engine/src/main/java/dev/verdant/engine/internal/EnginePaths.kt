/*
 * Port of Zalith Launcher 2 path/PathManager.kt + path/LibPath.kt (GPL-3.0),
 * reduced to the directories the engine needs. Modified for Verdant Launcher.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.internal

import android.content.Context
import java.io.File

object EnginePaths {
    lateinit var filesPrivate: File; private set
    lateinit var filesExternal: File; private set
    lateinit var cache: File; private set
    lateinit var nativeLib: String; private set
    var runtimeMod: File? = null; private set
    lateinit var multirt: File; private set
    lateinit var jnaDir: File; private set
    lateinit var components: File; private set
    lateinit var dataBases: File; private set
    lateinit var engineHome: File; private set

    val cacio8 get() = File(components, "caciocavallo")
    val cacio17 get() = File(components, "caciocavallo17")
    val cacio17Agent get() = File(cacio17, "cacio-agent.jar")
    val jna get() = File(jnaDir, "jna")
    val jnaDownloads get() = File(jnaDir, "downloads")
    val mioLibPatcher get() = File(components, "launcher/MioLibPatcher.jar")
    val mioLaunchWrapper get() = File(components, "launcher/MioLaunchWrapper.jar")
    val forgeInstaller get() = File(components, "launcher/forge_installer.jar")
    val authlibInjector get() = File(components, "auth_libs/authlib-injector.jar")
    val nide8Auth get() = File(components, "auth_libs/nide8auth.jar")

    @Volatile private var initialized = false

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        filesPrivate = context.filesDir
        filesExternal = context.getExternalFilesDir(null) ?: File(filesPrivate, "data_files")
        cache = context.cacheDir
        nativeLib = context.applicationInfo.nativeLibraryDir
        runtimeMod = context.getDir("runtime_mod", 0)
        dataBases = File(filesPrivate.parentFile, "databases")
        engineHome = File(filesPrivate, "engine")
        multirt = File(engineHome, "runtimes")
        jnaDir = File(engineHome, "jna_dir")
        components = File(filesPrivate, "components")
        listOfNotNull(runtimeMod, engineHome, multirt, jnaDir, components, filesExternal).forEach { it.mkdirs() }
        initialized = true
    }
}
