package dev.verdant.core.install.loader

import dev.verdant.core.install.ProgressListener
import dev.verdant.core.model.LoaderType

/** One installable loader build for a Minecraft version. */
data class LoaderVersion(
    /** What the installer needs, e.g. Forge's full Maven version "1.20.1-47.3.0". */
    val version: String,
    val stable: Boolean = true,
    val recommended: Boolean = false,
    /** What people see, e.g. "47.3.0". */
    val display: String = version,
)

/**
 * A mod loader's version list and installer. [install] writes the loader's version JSON
 * (inheriting the vanilla version) and runs any installer steps; the vanilla installer then
 * fetches and verifies its libraries like any other version.
 */
interface LoaderProvider {
    val type: LoaderType

    /** Builds for [mcVersion], newest first. Empty when the loader doesn't support that version. */
    suspend fun versions(mcVersion: String): List<LoaderVersion>

    /** Returns the installed version id, e.g. `fabric-loader-0.16.9-1.21.4`. */
    suspend fun install(mcVersion: String, loaderVersion: String, listener: ProgressListener): String
}

class LoaderException(message: String, val fix: String? = null) : Exception(message)
