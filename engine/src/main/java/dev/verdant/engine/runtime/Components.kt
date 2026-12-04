/*
 * Port of Zalith Launcher 2 components/{Components,AssetManifest,UnpackSingleTask}.kt and
 * components/jre/UnpackJnaTask.kt (GPL-3.0). Modified for Verdant Launcher: no UI state,
 * same SHA-1 manifest format and the same staged, atomic install.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.runtime

import android.content.Context
import com.movtery.zalithlauncher.utils.device.Architecture
import com.movtery.zalithlauncher.utils.logging.Logger
import dev.verdant.core.net.sha1
import dev.verdant.engine.internal.EnginePaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.apache.commons.io.FileUtils
import java.io.File
import java.io.IOException

private const val TAG = "Components"
const val ASSET_MANIFEST_FILE = "manifest.json"

enum class Component(val dirName: String, val assetsDir: String) {
    AUTH_LIBS("auth_libs", "components/auth_libs"),
    CACIOCAVALLO("caciocavallo", "components/caciocavallo"),
    CACIOCAVALLO17("caciocavallo17", "components/caciocavallo17"),
    LWJGL333("lwjgl/3.3.3", "app_runtime/lwjgl/3.3.3"),
    LWJGL341("lwjgl/3.4.1", "app_runtime/lwjgl/3.4.1"),
    LAUNCHER("launcher", "components/launcher"),
}

@Serializable data class AssetManifest(val formatVersion: Int, val component: String, val algorithm: String, val files: List<AssetManifestFile>)
@Serializable data class AssetManifestFile(val path: String, val size: Long, val sha1: String)

private val manifestJson = Json { ignoreUnknownKeys = true }

private fun safe(path: String) {
    require(path.isNotEmpty() && !path.startsWith('/') && !path.contains('\\') &&
            path.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Unsafe component path: $path" }
}

object ComponentInstaller {
    /** (assetPath, outputPath, size, sha1) */
    private data class Item(val asset: String, val out: String, val size: Long, val sha1: String)

    private fun load(context: Context, assetsDir: String): AssetManifest =
        context.assets.open("$assetsDir/$ASSET_MANIFEST_FILE").use {
            manifestJson.decodeFromString(AssetManifest.serializer(), it.readBytes().decodeToString())
        }.also { m ->
            require(m.formatVersion == 1 && m.algorithm == "SHA-1" && m.component == assetsDir) { "Bad asset manifest for $assetsDir" }
            m.files.forEach { safe(it.path) }
        }

    private fun verify(dir: File, items: List<Item>): Boolean {
        if (!dir.isDirectory) return false
        items.forEach { i ->
            val f = File(dir, i.out)
            if (!f.isFile || f.length() != i.size || f.sha1() != i.sha1) return false
        }
        return true
    }

    private suspend fun ensure(context: Context, root: File, dirName: String, assetsDir: String, items: List<Item>) =
        withContext(Dispatchers.IO) {
            val target = File(root, dirName)
            if (verify(target, items)) return@withContext
            Logger.info(TAG, "$dirName: unpacking ${items.size} files")
            target.parentFile?.mkdirs()
            val staging = File(target.parentFile, ".${target.name}.installing")
            if (staging.exists()) FileUtils.deleteDirectory(staging)
            staging.mkdirs()
            try {
                items.forEach { i ->
                    val out = File(staging, i.out); out.parentFile?.mkdirs()
                    context.assets.open("$assetsDir/${i.asset}").use { input -> out.outputStream().use { input.copyTo(it) } }
                }
                if (!verify(staging, items)) throw IOException("Component $dirName failed SHA-1 verification")
                if (target.exists()) FileUtils.deleteDirectory(target)
                if (!staging.renameTo(target)) throw IOException("Cannot move component $dirName into place")
            } finally {
                if (staging.exists()) FileUtils.deleteQuietly(staging)
            }
        }

    suspend fun ensure(context: Context, c: Component) {
        val m = load(context, c.assetsDir)
        ensure(context, EnginePaths.components, c.dirName, c.assetsDir, m.files.map { Item(it.path, it.path, it.size, it.sha1) })
    }

    /** JNA natives: runtimes/jna/<ver>/natives/<abi>/libjnidispatch.so → jna/<ver>/libjnidispatch.so */
    suspend fun ensureJna(context: Context) {
        val abi = Architecture.archAsStringAndroid(Architecture.getDeviceArchitecture())
        val m = load(context, "runtimes/jna")
        val items = m.files.mapNotNull { f ->
            val p = f.path.split('/')
            if (p.size != 4 || p[1] != "natives" || p[2] != abi) null else Item(f.path, "${p[0]}/libjnidispatch.so", f.size, f.sha1)
        }
        if (items.isNotEmpty()) ensure(context, EnginePaths.jnaDir, "jna", "runtimes/jna", items)
    }

    suspend fun ensureAll(context: Context, onStatus: (String) -> Unit) {
        Component.entries.forEach { c ->
            onStatus("Verifying ${c.dirName}…")
            ensure(context, c)
        }
        onStatus("Verifying JNA…")
        ensureJna(context)
    }
}
