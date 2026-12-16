package dev.verdant.engine.api

import java.io.InputStream

/** A Java runtime the engine can start Minecraft with. */
data class RuntimeInfo(
    val name: String,
    val javaVersion: Int,
    val versionString: String?,
    val arch: String?,
    /** Shipped inside the APK ("Internal-N"); can be reinstalled any time. */
    val bundled: Boolean,
    /** Runs on this device (right CPU architecture and readable release file). */
    val compatible: Boolean,
)

/** Java runtime management (Zalith's Java manager screen). */
interface RuntimeManager {
    fun runtimes(): List<RuntimeInfo>

    /** Imports a runtime packed as `.tar.xz` (Pojav/Zalith format). Throws with a readable message if it can't run here. */
    suspend fun importRuntime(name: String, input: InputStream)

    fun deleteRuntime(name: String)

    /** Unpacks the bundled runtime for [javaMajor] (8, 17, 21, 25) if the APK has it; returns its name. */
    suspend fun installBundled(javaMajor: Int, onStatus: (String) -> Unit = {}): String?
}

/** The renderers this device can use, for settings screens. */
interface RendererCatalog {
    fun renderers(): List<RendererInfo>

    /** Renderers that support [mcVersion], best first for this GPU. */
    fun recommendedRenderers(mcVersion: String): List<RendererInfo>

    /** Vulkan drivers: the bundled Turnip first, then those from driver plugins. */
    fun drivers(): List<DriverChoice> = emptyList()

    /** Plugin apps installed on the device; [rescan] looks again (after installing one). */
    fun plugins(rescan: Boolean = false): List<InstalledPlugin> = emptyList()

    /** What this device offers for Minecraft's OpenGL and Vulkan renderers (Graphics compatibility screen). */
    fun graphicsReport(): GraphicsReport? = null
}

data class GraphicsReport(
    val glesVersion: String,
    /** Null when the device has no usable Vulkan driver. */
    val vulkanVersion: String?,
    val vulkanDriver: String,
    val minVulkan: String,
    /** (requirement, kind "extension"/"feature", present) */
    val requirements: List<Triple<String, String, Boolean>>,
    val vulkanSupported: Boolean,
    /** What Graphics API "Auto" picks on this device. */
    val autoChoice: String,
    /** How Minecraft's Vulkan renderer did in the last launch that tried it ("Vulkan active (…)" or "Vulkan failed → OpenGL fallback (…)"). */
    val lastVulkanLaunch: String? = null,
)

/** A Vulkan driver choice; [id] "" is the bundled Turnip. */
data class DriverChoice(val id: String, val name: String)

/** [kind] is RENDERER, DRIVER, NATIVE_LIBRARY or FFMPEG. */
data class InstalledPlugin(val packageName: String, val appName: String, val version: String, val kind: String, val description: String)
