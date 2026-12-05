/*
 * Port of Zalith Launcher 2 game/renderer package (GPL-3.0). Renderer ids, libraries,
 * EGL names and environment values are kept identical to upstream; configurable
 * renderers use their upstream default configuration. Modified for Verdant Launcher.
 *
 * Original code Copyright (C) 2025-2026 MovTery <movtery228@qq.com> and contributors.
 * This file is part of Verdant Launcher and is licensed under GPL-3.0-or-later.
 */
package dev.verdant.engine.renderer

import android.os.Build
import dev.verdant.engine.api.RendererInfo
import dev.verdant.engine.internal.EnginePaths
import dev.verdant.engine.plugin.PluginRenderer
import dev.verdant.engine.plugin.Plugins
import java.io.File

abstract class Renderer {
    abstract val id: String            // POJAV_RENDERER value
    abstract val uniqueId: String      // stable id stored in settings (same UUIDs as upstream)
    abstract val name: String
    open val summary: String? = null
    open val minMc: String? = null
    open val maxMc: String? = null
    open val mesaBased: Boolean = false
    open val needsZinkDriverOverride: Boolean = false
    open val supportsSfpewByDefault: Boolean = false
    abstract val library: String
    open val egl: String? = null
    open fun env(): Map<String, String> = emptyMap()
    fun info() = RendererInfo(uniqueId, name, summary, minMc, maxMc)
}

object GL4ES : Renderer() {
    override val id = "opengles2"; override val uniqueId = "8b52d82d-8f6d-4d3a-a767-dc93f8b72fc7"
    override val name = "GL4ES"; override val maxMc = "1.21.4"; override val library = "libgl4es_114.so"
}

object KryptonWrapper : Renderer() {
    override val id = "opengles3"; override val uniqueId = "e7b90ed6-e518-4d4e-93dc-5c7133cd5b31"
    override val name = "Krypton Wrapper (NG-GL4ES)"; override val maxMc = "26.3-snapshot-3"
    override val library = "libng_gl4es.so"
    override fun env() = mapOf("LIBGL_USE_MC_COLOR" to "1", "LIBGL_GL" to "31", "LIBGL_ES" to "3", "LIBGL_NORMALIZE" to "1", "LIBGL_NOERROR" to "1")
}

object MobileGlues : Renderer() {
    override val id = "opengles3_mobileglues"; override val uniqueId = "acaf8100-bbaf-4d68-b30d-38bf42fcd640"
    override val name = "MobileGlues"; override val summary = "OpenGL 4.0"
    override val supportsSfpewByDefault = true
    override val library = "libmobileglues.so"; override val egl = "libmobileglues.so"
    override fun env(): Map<String, String> {
        val dir = File(EnginePaths.filesPrivate, "mobileglues").apply { mkdirs() }
        return mapOf("LIBGL_ES" to "3", "LIBGL_EGL" to "libmobileglues.so", "MG_COUNT_LAUNCH" to "1", "MG_DIR_PATH" to dir.absolutePath)
    }
}

object KopperZink : Renderer() {
    override val id = "opengles3_desktopgl_zink_kopper"; override val uniqueId = "0fa435e2-46df-45c9-906c-b29606aaef00"
    override val name = "Kopper Zink (Vulkan)"; override val maxMc = "26.3-snapshot-3"
    override val mesaBased = true; override val needsZinkDriverOverride = true
    override val library = "libglxshim.so"; override val egl = "libEGL_mesa.so"
    override fun env() = mapOf("LIBGL_ES" to "3")
}

object VirGL : Renderer() {
    override val id = "gallium_virgl"; override val uniqueId = "a3ccc1fe-de3f-4a81-8c45-2485181b63b3"
    override val name = "VirGLRenderer"; override val maxMc = "26.3-snapshot-3"; override val mesaBased = true
    override val library = "libOSMesa_2121.so"
    override fun env() = mapOf("VTEST_SOCKET_NAME" to File(EnginePaths.cache, ".virgl_test").absolutePath)
}

object Freedreno : Renderer() {
    override val id = "gallium_freedreno"; override val uniqueId = "1ad7249f-5784-4f00-bc72-174b3578ee46"
    override val name = "Freedreno (Adreno)"; override val maxMc = "26.3-snapshot-3"; override val mesaBased = true
    override val library = "libOSMesa_8.so"
}

object Panfrost : Renderer() {
    override val id = "gallium_panfrost"; override val uniqueId = "9b2808c4-11af-4c72-a9c6-94c940396475"
    override val name = "Panfrost (Mali)"; override val maxMc = "1.21.4"; override val mesaBased = true
    override val library = "libOSMesa_2300d.so"
}

object Renderers {
    /** Same order as upstream (first entry is the fallback). */
    val builtIn: List<Renderer> = listOf(KryptonWrapper, GL4ES, KopperZink, MobileGlues, VirGL, Freedreno, Panfrost)

    /** Built-in renderers followed by those from installed renderer plugins (see [Plugins]). */
    val all: List<Renderer> get() = builtIn + Plugins.renderers

    fun byId(uniqueId: String?): Renderer? = all.firstOrNull { it.uniqueId == uniqueId }

    /** True if the renderer library is actually present in this APK. */
    fun isInstalled(r: Renderer): Boolean =
        if (r is PluginRenderer) File(r.library).isFile else File(EnginePaths.nativeLib, r.library).exists()

    fun available(): List<Renderer> = all.filter { isInstalled(it) }

    fun supports(r: Renderer, mcVersion: String): Boolean {
        val max = r.maxMc
        return max == null || McVersions.compare(mcVersion, max) <= 0
    }

    private fun gpuVendorHint(): String = (Build.HARDWARE + " " + Build.BOARD + " " + (if (Build.VERSION.SDK_INT >= 31) Build.SOC_MODEL else "")).lowercase()

    /**
     * Device-based recommendation with fallback chain. MobileGlues is the most compatible
     * modern choice; Krypton Wrapper is the safe default; GL4ES for very old versions.
     */
    fun recommend(mcVersion: String): List<Renderer> {
        val chain = buildList {
            add(MobileGlues)
            add(KryptonWrapper)
            if (gpuVendorHint().let { it.contains("qcom") || it.contains("sm") || it.contains("kona") || it.contains("lahaina") }) add(KopperZink)
            add(GL4ES)
        }
        return chain.filter { isInstalled(it) && supports(it, mcVersion) }.ifEmpty { available() }
    }
}

/** Minimal Minecraft version comparison (release ids like 1.20.1, 26.2; snapshots sort by prefix). */
/**
 * Compares Minecraft release-style versions: "1.21" == "1.21.0" < "1.21.4", and a pre-release
 * ("1.20.1-pre1", "1.21-rc1") sorts before its release. Names with no leading number
 * (snapshots such as "24w14a") sort after every release, which keeps max-version checks conservative.
 */
object McVersions {
    private data class Parsed(val nums: List<Int>, val preRelease: Boolean)

    private fun parse(v: String): Parsed? {
        val main = v.trim().substringBefore('-').substringBefore(' ')
        val nums = main.split('.').map { it.toIntOrNull() ?: return null }
        return Parsed(nums, main.length < v.trim().length)
    }

    fun compare(a: String, b: String): Int {
        val pa = parse(a); val pb = parse(b)
        if (pa == null || pb == null) return when {
            pa == null && pb == null -> a.compareTo(b)
            pa == null -> 1
            else -> -1
        }
        for (i in 0 until maxOf(pa.nums.size, pb.nums.size)) {
            val c = pa.nums.getOrElse(i) { 0 }.compareTo(pb.nums.getOrElse(i) { 0 })
            if (c != 0) return c
        }
        return when {
            pa.preRelease == pb.preRelease -> 0
            pa.preRelease -> -1
            else -> 1
        }
    }
}
