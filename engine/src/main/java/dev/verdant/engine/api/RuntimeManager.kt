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
}
