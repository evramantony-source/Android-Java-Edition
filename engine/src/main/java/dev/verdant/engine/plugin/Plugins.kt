/*
 * Port of Zalith Launcher 2's game/plugin package (GPL-3.0): renderer plugins (FCL/Zalith V1 and
 * V2), Vulkan driver plugins, native-library plugins and the FFmpeg plugin. The metadata keys and
 * formats are upstream's, so plugins made for FCL, Zalith or PojavLauncher work unchanged.
 * Modified for Verdant Launcher.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.plugin

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.system.Os
import com.movtery.zalithlauncher.utils.logging.Logger
import dev.verdant.engine.renderer.Renderer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

enum class PluginKind { RENDERER, DRIVER, NATIVE_LIBRARY, FFMPEG }

/** An installed plugin app, for the plugin list in settings. */
data class PluginInfo(val packageName: String, val appName: String, val version: String, val kind: PluginKind, val description: String)

/** A Vulkan driver: the bundled Turnip, or one from a driver plugin. */
data class DriverInfo(val id: String, val name: String, val path: String, val bundled: Boolean)

/** A renderer that lives in another app's native library folder. */
class PluginRenderer(
    val packageName: String,
    override val id: String,
    override val name: String,
    override val summary: String?,
    override val minMc: String?,
    override val maxMc: String?,
    override val library: String,
    override val egl: String?,
    /** The plugin's native library folder, added to the game's library path. */
    val path: String,
    private val environment: Map<String, String>,
    val dlopen: List<String>,
    override val mesaBased: Boolean,
) : Renderer() {
    override val uniqueId: String get() = packageName
    override fun env(): Map<String, String> = environment
}

/** A native-library plugin: its folder joins the library path and its entries become JVM arguments. */
data class NativeLibPlugin(val packageName: String, val name: String, val path: String, val jvmArgs: List<String>)

object Plugins {
    private const val TAG = "Plugins"
    private const val FFMPEG_PACKAGE = "net.kdt.pojavlaunch.ffmpeg"
    const val BUNDLED_DRIVER = "default turnip"
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; classDiscriminator = "type" }

    @Volatile var renderers: List<PluginRenderer> = emptyList(); private set
    @Volatile var drivers: List<DriverInfo> = emptyList(); private set
    @Volatile var natives: List<NativeLibPlugin> = emptyList(); private set
    @Volatile var installed: List<PluginInfo> = emptyList(); private set
    /** The FFmpeg plugin's library folder, or null when it isn't installed. */
    @Volatile var ffmpegLibraryDir: String? = null; private set
    /** Folder with `ffmpeg`/`ffprobe` links for the game's PATH. */
    @Volatile var ffmpegBinDir: String? = null; private set
    @Volatile private var loaded = false

    fun ffmpegExecutable(): String? = ffmpegLibraryDir?.let { File(it, "libffmpeg.so") }?.takeIf { it.isFile }?.absolutePath

    fun driver(id: String?): DriverInfo =
        drivers.firstOrNull { it.id == id } ?: drivers.firstOrNull() ?: DriverInfo(BUNDLED_DRIVER, "Turnip (bundled)", dev.verdant.engine.internal.EnginePaths.nativeLib, true)

    /** Scans installed apps for plugins (once, unless [force]). */
    @SuppressLint("QueryPermissionsNeeded")
    @Synchronized
    fun load(context: Context, force: Boolean = false) {
        if (loaded && !force) return
        loaded = true
        val pm = context.packageManager
        val foundRenderers = mutableListOf<PluginRenderer>()
        val foundDrivers = mutableListOf(DriverInfo(BUNDLED_DRIVER, "Turnip (bundled)", context.applicationInfo.nativeLibraryDir, bundled = true))
        val foundNatives = mutableListOf<NativeLibPlugin>()
        val infos = mutableListOf<PluginInfo>()
        val apps = runCatching {
            pm.queryIntentActivities(Intent(Intent.ACTION_MAIN), PackageManager.GET_META_DATA or PackageManager.GET_SHARED_LIBRARY_FILES)
                .map { it.activityInfo.applicationInfo }.distinctBy { it.packageName }
        }.getOrDefault(emptyList())
        for (app in apps) {
            if (app.flags and ApplicationInfo.FLAG_SYSTEM != 0 || app.packageName == context.packageName) continue
            val meta = app.metaData ?: continue
            runCatching {
                val label = app.loadLabel(pm).toString()
                val version = runCatching { pm.getPackageInfo(app.packageName, 0).versionName.orEmpty() }.getOrDefault("")
                val dir = app.nativeLibraryDir ?: return@runCatching
                // Renderer, new format (JSON in a string resource).
                val v2 = rendererV2(context, app, meta, label)
                if (v2 != null) {
                    foundRenderers += v2; infos += PluginInfo(app.packageName, label, version, PluginKind.RENDERER, v2.name)
                } else if (meta.getBoolean("fclPlugin", false) || meta.getBoolean("zalithRendererPlugin", false)) {
                    rendererV1(meta, app.packageName, dir, label)?.let { r ->
                        foundRenderers += r; infos += PluginInfo(app.packageName, label, version, PluginKind.RENDERER, r.name)
                    }
                }
                if (meta.getBoolean("fclPlugin", false)) meta.getString("driver")?.let { d ->
                    foundDrivers += DriverInfo(app.packageName, "$d ($label)", dir, bundled = false)
                    infos += PluginInfo(app.packageName, label, version, PluginKind.DRIVER, d)
                }
                if (meta.getBoolean("FCLNativePlugin", false)) {
                    val env = meta.getString("environment") ?: return@runCatching
                    val args = env.split(' ').filter { '=' in it }.map { parseNativeEntry(it, dir) }
                    foundNatives += NativeLibPlugin(app.packageName, meta.getString("des") ?: label, dir, args)
                    infos += PluginInfo(app.packageName, label, version, PluginKind.NATIVE_LIBRARY, meta.getString("des").orEmpty())
                }
            }.onFailure { Logger.error(TAG, "Couldn't read plugin ${app.packageName}", it) }
        }
        loadFfmpeg(context, pm)?.let { infos += it }
        renderers = foundRenderers.filter { File(it.library).isFile || it.library.isNotBlank() }
        drivers = foundDrivers
        natives = foundNatives
        installed = infos.distinctBy { it.packageName to it.kind }.sortedBy { it.appName.lowercase() }
    }

    /** Upstream's V1 format: `renderer` = "id:gl.so:egl.so", `pojavEnv` = "K=V:K=V", `des` = name. */
    internal fun rendererV1(meta: Bundle, pkg: String, dir: String, appName: String): PluginRenderer? {
        val rendererString = meta.getString("renderer") ?: return null
        val des = meta.getString("des") ?: return null
        val envString = meta.getString("pojavEnv") ?: return null
        val parts = rendererString.split(':')
        if (parts.size < 3) return null
        val (env, dlopen, id) = parseV1Env(envString, dir, parts[0])
        val egl = parts[2].let { if (it.startsWith("/")) "$dir$it" else it }
        return PluginRenderer(
            packageName = pkg, id = id, name = des, summary = "From $appName",
            minMc = meta.versionString("minMCVer"), maxMc = meta.versionString("maxMCVer"),
            library = "$dir/${parts[1]}", egl = egl, path = dir, environment = env,
            dlopen = dlopen.map { "$dir/$it" }, mesaBased = env.containsKey("LIB_MESA_NAME") || env.containsKey("MESA_LIBRARY"),
        )
    }

    /** Splits a V1 `pojavEnv` string; returns (environment, dlopen libraries, renderer id). */
    internal fun parseV1Env(envString: String, dir: String, defaultId: String): Triple<Map<String, String>, List<String>, String> {
        var id = defaultId
        val env = linkedMapOf<String, String>()
        val dlopen = mutableListOf<String>()
        envString.split(':').filter { '=' in it }.forEach { e ->
            val key = e.substringBefore('='); val value = e.substringAfter('=')
            when (key) {
                "POJAV_RENDERER" -> id = value
                "DLOPEN" -> dlopen += value.split(',').filter { it.isNotBlank() }
                "LIB_MESA_NAME", "MESA_LIBRARY" -> env[key] = "$dir/$value"
                else -> env[key] = value
            }
        }
        return Triple(env, dlopen, id)
    }

    @Serializable
    internal data class V2Config(
        val displayName: String,
        val rendererId: String,
        val rendererGLPath: String,
        val rendererEGLPath: String,
        val dlopenLibPaths: List<String> = emptyList(),
        val env: List<V2Env> = emptyList(),
        val minMCVer: String? = null,
        val maxMCVer: String? = null,
    )

    @Serializable
    internal sealed interface V2Env {
        @Serializable @SerialName("NormalEnv") data class Normal(val key: String, val value: String) : V2Env
        @Serializable @SerialName("SelectableEnv") data class Selectable(val key: String, val check: Boolean? = true, val items: Items) : V2Env
        @Serializable @SerialName("CustomizableEnv") data class Customizable(val key: String, val defaultValue: String? = null) : V2Env
        @Serializable @SerialName("ToggleableEnv") data class Toggleable(val key: String, val value: String, val toggle: Boolean = true) : V2Env
    }

    @Serializable internal data class Items(val defaultValue: String, val values: List<String> = emptyList())

    /** Parses a V2 config; options a player could change use the plugin's defaults. */
    internal fun parseV2(configJson: String, pkg: String, dir: String, appName: String): PluginRenderer {
        val c = json.decodeFromString(V2Config.serializer(), configJson)
        fun String.path() = if (startsWith("**|")) File(dir, removePrefix("**|")).absolutePath else this
        val env = linkedMapOf<String, String>()
        c.env.forEach { e ->
            when (e) {
                is V2Env.Normal -> env[e.key] = e.value.path()
                is V2Env.Toggleable -> if (e.toggle) env[e.key] = e.value.path()
                is V2Env.Selectable -> if (e.check != false) env[e.key] = e.items.defaultValue
                is V2Env.Customizable -> e.defaultValue?.takeIf { it.isNotBlank() }?.let { env[e.key] = it }
            }
        }
        return PluginRenderer(
            packageName = pkg, id = c.rendererId, name = c.displayName, summary = "From $appName",
            minMc = c.minMCVer, maxMc = c.maxMCVer, library = c.rendererGLPath.path(), egl = c.rendererEGLPath.path(),
            path = dir, environment = env, dlopen = c.dlopenLibPaths.map { it.path() }, mesaBased = true,
        )
    }

    private fun rendererV2(context: Context, app: ApplicationInfo, meta: Bundle, appName: String): PluginRenderer? {
        val res = runCatching { meta.getInt("fclPlugin_V2", -1) }.getOrDefault(-1).takeIf { it > 0 } ?: return null
        val text = runCatching { context.packageManager.getResourcesForApplication(app).getString(res) }.getOrNull() ?: return null
        return runCatching { parseV2(text, app.packageName, app.nativeLibraryDir, appName) }
            .onFailure { Logger.error(TAG, "Bad renderer config in ${app.packageName}", it) }.getOrNull()
    }

    /** `KEY={nativeLibraryDir}/sub` entries point inside the plugin's folder; anything escaping it is cut back. */
    internal fun parseNativeEntry(entry: String, dir: String): String {
        val key = entry.substringBefore('='); var value = entry.substringAfter('=')
        val placeholder = "{nativeLibraryDir}"
        if (value.startsWith(placeholder)) {
            val rest = value.removePrefix(placeholder).trimStart('/')
            val base = File(dir).canonicalFile
            val resolved = File(base, rest).canonicalFile
            value = if (rest.isEmpty() || !resolved.path.startsWith(base.path)) base.path else resolved.path
        }
        return "$key=$value"
    }

    private fun loadFfmpeg(context: Context, pm: PackageManager): PluginInfo? {
        ffmpegLibraryDir = null; ffmpegBinDir = null
        val info = try { pm.getPackageInfo(FFMPEG_PACKAGE, PackageManager.GET_SHARED_LIBRARY_FILES) } catch (_: PackageManager.NameNotFoundException) { return null }
        val app = info.applicationInfo ?: return null
        val dir = app.nativeLibraryDir ?: return null
        if (!File(dir, "libffmpeg.so").isFile) return null
        ffmpegLibraryDir = dir
        runCatching {
            val bin = File(context.filesDir, "ffmpeg_bin").apply { mkdirs() }
            mapOf("ffmpeg" to "libffmpeg.so", "ffprobe" to "libffprobe.so").forEach { (name, lib) ->
                val link = File(bin, name); val target = File(dir, lib)
                if (!target.exists()) { link.delete(); return@forEach }
                if (runCatching { Os.readlink(link.absolutePath) }.getOrNull() != target.absolutePath) {
                    link.delete(); Os.symlink(target.absolutePath, link.absolutePath)
                }
            }
            ffmpegBinDir = bin.absolutePath
        }.onFailure { Logger.warning(TAG, "Couldn't link FFmpeg into PATH", it) }
        return PluginInfo(FFMPEG_PACKAGE, app.loadLabel(pm).toString(), info.versionName.orEmpty(), PluginKind.FFMPEG, "FFmpeg")
    }

    private fun Bundle.versionString(key: String): String? =
        if (!containsKey(key)) null else runCatching {
            @Suppress("DEPRECATION") when (val o = get(key)) { is String -> o; is Number -> o.toString(); else -> null }
        }.getOrNull()?.takeIf { it.isNotBlank() }
}
