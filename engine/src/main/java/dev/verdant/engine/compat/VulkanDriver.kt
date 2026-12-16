package dev.verdant.engine.compat

import kotlinx.serialization.Serializable

/**
 * The Vulkan driver a launch gives the game, and why. [preferSystem] becomes
 * POJAV_ZINK_PREFER_SYSTEM_DRIVER: the native loader (egl_bridge.c load_vulkan) loads the bundled
 * Turnip when it is "0" and the device's own libvulkan.so when it is "1" (or when Turnip can't load).
 * The same handle serves Minecraft's own Vulkan renderer and the Zink renderer.
 */
@Serializable
data class VulkanDriverChoice(
    val preferSystem: Boolean,
    /** "System driver" or the Turnip driver's name. */
    val driver: String,
    val reason: String,
    /** "system-first", "turnip-first" or "zink" (the Zink renderer's own setting). */
    val rule: String,
    /** The GPU name compat rules' "gpus" were matched against, for the launch log. */
    val gpu: String? = null,
)

/**
 * Picks the Vulkan driver.
 *
 * Minecraft's own Vulkan renderer (Graphics API Vulkan, or Default, where the game may try Vulkan)
 * follows compat/overrides.json's "vulkanDriver" (default "system-first"):
 *  - system-first: the system driver when it has everything Minecraft needs; otherwise Turnip when
 *    Turnip can run here (Adreno GPU, Android 9+, Turnip present); otherwise the system driver.
 *    On an S25 Ultra (Adreno 830) the bundled Turnip finds no GPU at all
 *    ("VK_ERROR_INITIALIZATION_FAILED: Failed to get number of physical devices"), while the
 *    system driver works.
 *  - turnip-first: Turnip when it can run here, else the system driver (upstream Zalith's behaviour).
 *
 * With Graphics API OpenGL only the Zink renderer uses Vulkan; it keeps the "Zink: prefer system
 * driver" setting (Turnip by default).
 */
object VulkanDriverPolicy {
    const val SYSTEM_FIRST = "system-first"
    const val TURNIP_FIRST = "turnip-first"
    const val SYSTEM = "System driver"

    fun usesMinecraftVulkan(api: String?): Boolean = api == "vulkan" || api == "default"

    /** Turnip only drives Adreno GPUs, and the native loader only tries it on Android 9+. */
    fun turnipCanRun(gpu: String?, sdk: Int, turnipPresent: Boolean): Boolean =
        turnipPresent && sdk >= 28 && gpu?.contains("adreno", ignoreCase = true) == true

    fun choose(
        api: String?,
        zinkRenderer: Boolean,
        zinkPreferSystem: Boolean,
        rule: String?,
        turnipName: String,
        turnipCanRun: Boolean,
        system: () -> VulkanReport,
    ): VulkanDriverChoice {
        if (!usesMinecraftVulkan(api)) {
            val why = if (zinkRenderer) "Zink renderer, \"prefer system driver\" is ${if (zinkPreferSystem) "on" else "off"}"
                else "Graphics API OpenGL: only the Zink renderer would use Vulkan (\"prefer system driver\" ${if (zinkPreferSystem) "on" else "off"})"
            val useSystem = zinkPreferSystem || !turnipCanRun
            return VulkanDriverChoice(useSystem, if (useSystem) SYSTEM else turnipName, why, "zink")
        }
        val r = when (rule) { null, "" -> SYSTEM_FIRST; else -> rule }
        val zinkNote = if (zinkRenderer) "; the Zink renderer shares this driver if the game falls back to OpenGL" else ""
        if (r == TURNIP_FIRST) {
            return if (turnipCanRun) VulkanDriverChoice(false, turnipName, "rule turnip-first$zinkNote", r)
            else VulkanDriverChoice(true, SYSTEM, "rule turnip-first, but Turnip can't run on this GPU$zinkNote", r)
        }
        val unknown = if (r != SYSTEM_FIRST) "unknown rule \"$r\", using system-first; " else ""
        val sys = runCatching(system).getOrNull()
        val sysState = when {
            sys == null -> "system driver check failed"
            sys.apiVersion == null -> "system driver found no Vulkan GPU"
            !sys.apiOk -> "system driver is Vulkan ${sys.apiVersion}, Minecraft needs ${sys.minApi}"
            sys.missing.isNotEmpty() -> "system driver lacks ${sys.missing.joinToString(", ")}"
            else -> null
        }
        return when {
            sysState == null -> VulkanDriverChoice(true, SYSTEM, "${unknown}system-first: system driver has Vulkan ${sys!!.apiVersion} and everything Minecraft needs$zinkNote", SYSTEM_FIRST)
            turnipCanRun -> VulkanDriverChoice(false, turnipName, "${unknown}system-first: $sysState, falling back to Turnip$zinkNote", SYSTEM_FIRST)
            else -> VulkanDriverChoice(true, SYSTEM, "${unknown}system-first: $sysState and Turnip can't run on this GPU$zinkNote", SYSTEM_FIRST)
        }
    }
}

/** What happened to Minecraft's Vulkan renderer in one launch, read from the game's output. */
@Serializable
data class VulkanOutcome(
    /** "active", "fallback" (Vulkan failed, OpenGL used) or "opengl" (Vulkan not tried). */
    val state: String,
    /** The backend the game used, e.g. "Vulkan" or "OpenGL". */
    val backend: String,
    /** The Vulkan driver the native loader actually loaded: "Turnip", "system libvulkan.so", or null if none. */
    val loadedDriver: String? = null,
    /** Why Vulkan failed (the exception message), for "fallback". */
    val reason: String? = null,
    val version: String? = null,
    val time: Long = 0,
) {
    val text: String get() = when (state) {
        "active" -> "Vulkan active" + (loadedDriver?.let { " ($it)" } ?: "")
        "fallback" -> "Vulkan failed → OpenGL fallback (${reason ?: "unknown reason"}" + (loadedDriver?.let { "; driver: $it" } ?: "") + ")"
        else -> "OpenGL ($backend); Vulkan not tried"
    }
}

/**
 * Reads the game's output line by line and reports once which graphics backend the game ended up
 * with. Lines it uses:
 *  - "AdrenoSupp: Loaded Turnip" / "OSMDroid: Loaded Vulkan" (native loader: which driver was loaded);
 *  - "Failed to create backend Vulkan" followed by the exception line (Minecraft 26.x);
 *  - "Using graphics backend <name>" (Minecraft 26.x, after picking a backend).
 */
class VulkanBackendWatcher(private val version: String?, private val onOutcome: (VulkanOutcome) -> Unit) {
    private var loaded: String? = null
    private var failed = false
    private var reason: String? = null
    private var awaitingReason = false
    @Volatile var outcome: VulkanOutcome? = null; private set

    fun feed(text: String) {
        if (outcome != null) return
        text.split('\n').forEach { raw -> line(raw.trimEnd('\r')) }
    }

    private fun line(l: String) {
        if (outcome != null || l.isBlank()) return
        when {
            "AdrenoSupp: Loaded Turnip" in l -> loaded = "Turnip"
            "OSMDroid: Loaded Vulkan" in l -> loaded = if ("ptr=0x0" in l || "ptr=(nil)" in l) "none (system libvulkan.so didn't load)" else "system libvulkan.so"
            "Failed to create backend Vulkan" in l -> { failed = true; awaitingReason = true }
            awaitingReason -> {
                awaitingReason = false
                reason = (if ("Exception: " in l) l.substringAfter("Exception: ") else if ("Error: " in l) l.substringAfter("Error: ") else l.trim()).take(200)
                if (BACKEND.containsMatchIn(l)) line(l)
            }
            else -> BACKEND.find(l)?.let { m ->
                val backend = m.groupValues[1]
                val state = when {
                    backend.equals("Vulkan", true) -> "active"
                    failed -> "fallback"
                    else -> "opengl"
                }
                VulkanOutcome(state, backend, loaded, reason, version, System.currentTimeMillis()).also { outcome = it; onOutcome(it) }
            }
        }
    }

    companion object {
        private val BACKEND = Regex("Using graphics backend ([A-Za-z0-9_]+)")
    }
}

/**
 * The last launch's [VulkanOutcome] for the Graphics compatibility screen. The game runs in another
 * process, so it goes through a file in the app's private storage. Launches that didn't try Vulkan
 * leave the previous result.
 */
object VulkanStatusStore {
    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true }
    private val file get() = java.io.File(dev.verdant.engine.internal.EnginePaths.filesPrivate, "vulkan_status.json")

    fun save(o: VulkanOutcome) {
        if (o.state == "opengl") return
        runCatching { file.writeText(json.encodeToString(VulkanOutcome.serializer(), o)) }
    }

    fun load(): VulkanOutcome? = runCatching { json.decodeFromString(VulkanOutcome.serializer(), file.readText()) }.getOrNull()
}
