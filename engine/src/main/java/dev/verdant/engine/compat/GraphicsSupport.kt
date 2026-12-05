package dev.verdant.engine.compat

import android.annotation.SuppressLint
import android.content.Context
import com.movtery.zalithlauncher.utils.device.VulkanChecker
import dev.verdant.core.compat.VulkanNeeds
import dev.verdant.engine.internal.EnginePaths
import java.io.File

/** One requirement of Minecraft's Vulkan renderer and whether this device has it. */
data class VulkanItem(val name: String, val kind: String, val present: Boolean)

/** The device's Vulkan support measured against what Minecraft's Vulkan renderer needs. */
data class VulkanReport(
    /** "1.3.255", or null when the device has no usable Vulkan driver. */
    val apiVersion: String?,
    val driver: String,
    val items: List<VulkanItem>,
    val minApi: String,
) {
    val apiOk: Boolean get() = apiVersion != null && compareApi(apiVersion, minApi) >= 0
    val supported: Boolean get() = apiOk && items.all { it.present }
    val missing: List<String> get() = items.filter { !it.present }.map { it.name }
}

/**
 * Uses upstream Zalith's Vulkan checker (libvulkan_check.so) to read the Vulkan version,
 * extensions and features, and compares them with Minecraft's needs. The needs come from
 * compat/overrides.json ("vulkan"), so a new Minecraft requirement can be added without an app
 * update; [DEFAULT_NEEDS] mirrors upstream's VulkanRequirements for the newest versions.
 */
object GraphicsSupport {
    val DEFAULT_NEEDS = VulkanNeeds(
        minApi = "1.2",
        extensions = listOf("VK_KHR_swapchain", "VK_KHR_dynamic_rendering", "VK_KHR_push_descriptor", "VK_KHR_synchronization2", "VK_EXT_vertex_attribute_divisor"),
        features = listOf("dynamicRendering", "multiDrawIndirect", "drawIndirectFirstInstance", "samplerAnisotropy", "shaderDrawParameters",
            "timelineSemaphore", "hostQueryReset", "synchronization2", "vertexAttributeInstanceRateDivisor"),
    )

    @Volatile private var cached: Pair<String, VulkanReport>? = null

    /**
     * Checks Vulkan through [driverPath] (a driver plugin's library folder), or the system driver
     * when null. Results are cached per driver for this process.
     */
    @SuppressLint("PrivateApi")
    fun check(context: Context, needs: VulkanNeeds?, driverPath: String? = null, driverName: String = "System driver"): VulkanReport {
        val n = needs ?: DEFAULT_NEEDS
        val key = "${driverPath.orEmpty()}|$n"
        cached?.let { (k, r) -> if (k == key) return r }
        val caps = runCatching {
            if (driverPath != null) VulkanChecker.checkCapabilities(null, driverPath, File(EnginePaths.cache, "vulkan_temp").absolutePath)
            else VulkanChecker.checkCapabilities(null, null, null)
        }.getOrNull()
        val hw = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "ro.hardware.vulkan") as String
        }.getOrDefault("")
        val items = n.extensions.map { VulkanItem(it, "extension", caps?.extensions?.contains(it) == true) } +
            n.features.map { VulkanItem(it, "feature", caps?.features?.get(it) == true) }
        val report = VulkanReport(caps?.versionString, driverName + if (hw.isNotBlank()) " ($hw)" else "", items, n.minApi)
        cached = key to report
        return report
    }

    /** "auto" (and the older "default_opengl") picks Vulkan when the device has everything, else OpenGL. */
    fun resolveApi(setting: String, report: () -> VulkanReport): String = when (setting) {
        "vulkan", "opengl", "default" -> setting
        else -> if (report().supported) "vulkan" else "opengl"
    }
}

internal fun compareApi(a: String, b: String): Int {
    val pa = a.split('.').map { it.toIntOrNull() ?: 0 }; val pb = b.split('.').map { it.toIntOrNull() ?: 0 }
    for (i in 0 until maxOf(pa.size, pb.size)) { val c = pa.getOrElse(i) { 0 }.compareTo(pb.getOrElse(i) { 0 }); if (c != 0) return c }
    return 0
}
