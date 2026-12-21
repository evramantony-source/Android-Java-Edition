package dev.verdant.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class LoaderType(val display: String) {
    VANILLA("Vanilla"), FABRIC("Fabric"), QUILT("Quilt"), FORGE("Forge"),
    NEOFORGE("NeoForge"), OPTIFINE("OptiFine"), CLEANROOM("Cleanroom"), LEGACY_FABRIC("Legacy Fabric")
}

/**
 * Per-instance overrides. `null` means "use the global setting" (Zalith's FOLLOW_GLOBAL).
 */
@Serializable
data class InstanceSettings(
    val ramMb: Int? = null,
    val jvmArgs: String? = null,
    val gameArgs: String? = null,
    /** Runtime folder name, e.g. "Internal-21"; null = auto by MC version. */
    val javaRuntime: String? = null,
    /** Renderer unique id; null = global/recommended. */
    val renderer: String? = null,
    /** 25..300 percent. */
    val resolutionScale: Int? = null,
    val serverIp: String? = null,
    val controlLayout: String? = null,
    val skipIntegrityCheck: Boolean? = null,
    /** null = global; true = this instance's own folder; false = shared .minecraft. */
    val versionIsolation: Boolean? = null,
    /** Text shown as the version type on the title screen (Zalith "custom info"); null = global. */
    val customInfo: String? = null,
    /** "auto", "vulkan" or "opengl" (older files may hold "default_opengl"/"default"); null = global. */
    val graphicsApi: String? = null,
    /** Pass touches to the TouchController mod (Zalith's enableTouchProxy); null = off. */
    val touchController: Boolean? = null,
    /** Vulkan driver id (bundled Turnip or a driver plugin's package); null = global. */
    val driver: String? = null,
    /** Controller profile id (controller presets feature); null = the default for the controller's type. */
    val controllerProfile: String? = null,
)

@Serializable
data class Instance(
    val id: String,
    val name: String,
    /** Vanilla Minecraft version, e.g. "1.21.4". */
    val mcVersion: String,
    /** Folder/json id under versions/ that is launched (vanilla id or loader profile id). */
    val versionId: String,
    val loader: LoaderType = LoaderType.VANILLA,
    val loaderVersion: String? = null,
    val iconPath: String? = null,
    val group: String? = null,
    val pinned: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
    val lastPlayed: Long = 0,
    val playTimeMs: Long = 0,
    val settings: InstanceSettings = InstanceSettings(),
)

/** Global defaults; per-instance [InstanceSettings] override these. */
@Serializable
data class GlobalGameSettings(
    val ramMb: Int = 2048,
    val jvmArgs: String = "",
    val autoPickJava: Boolean = true,
    val javaRuntime: String = "",
    val renderer: String = "",
    val resolutionScale: Int = 100,
    val versionIsolation: Boolean = true,
    /** Trust files that already exist instead of hashing them before every launch (faster, less safe). */
    val skipIntegrityCheck: Boolean = false,
    /** Title-screen version suffix; see GameLauncher.versionType for placeholders. */
    val customInfo: String = "[launcher] [launcher_version]",
    /** "auto" (Vulkan when the device has everything it needs, else OpenGL), "vulkan" or "opengl". */
    val graphicsApi: String = "auto",
    /** Vulkan driver id: "" = bundled Turnip, otherwise a driver plugin's package name. */
    val vulkanDriver: String = "",
    /** Package names of native-library plugins the player switched off. */
    val disabledNativePlugins: List<String> = emptyList(),
    /** Zink on Adreno: use the phone's own Vulkan driver instead of the bundled Turnip. */
    val zinkPreferSystemDriver: Boolean = false,
    /** SimpleFPEWrapper fixed-function layer: null = the renderer's default. */
    val sfpewLayer: Boolean? = null,
    /** Writes the shaders GL4ES-family renderers translate, for renderer bug reports. */
    val dumpShaders: Boolean = false,
    /** Asks Android for steady clocks while playing (less throttling, more heat). */
    val sustainedPerformance: Boolean = false,
    /** Render at [customWidth]×[customHeight] instead of a percentage of the screen. */
    val customResolution: Boolean = false,
    val customWidth: Int = 0,
    val customHeight: Int = 0,
    /** Ask for the display's highest refresh rate at the current resolution while playing. */
    val maxRefreshRate: Boolean = true,
)
