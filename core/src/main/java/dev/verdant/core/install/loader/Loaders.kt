package dev.verdant.core.install.loader

import dev.verdant.core.install.ProgressListener
import dev.verdant.core.model.LoaderType

/** What the launch tests found for one loader build on one Minecraft version (D-121). */
enum class TestResult {
    /** No launch test of exactly this build on this game version. */
    NONE,
    /** The game started with the loader, but the title screen couldn't be checked (the emulator's GPU can't draw 26.2 and newer). */
    STARTED,
    /** A launch test reached the title screen. */
    PASSED,
}

/** One installable loader build for a Minecraft version. */
data class LoaderVersion(
    /** What the installer needs, e.g. Forge's full Maven version "1.20.1-47.3.0". */
    val version: String,
    /** The loader's own mark for a finished build; false for betas and for builds it doesn't recommend yet. */
    val stable: Boolean = true,
    /** The build the launcher picks by itself. Whether it may be called "recommended" is [tested]'s business. */
    val suggested: Boolean = false,
    /** What people see, e.g. "47.3.0". */
    val display: String = version,
    /** An alpha, beta, pre-release or release candidate. */
    val beta: Boolean = false,
    val tested: TestResult = TestResult.NONE,
    /** Why this build doesn't work with the game version, or null when nothing is known against it. */
    val problem: String? = null,
)

/**
 * A mod loader's version list and installer. [install] writes the loader's version JSON
 * (inheriting the vanilla version) and runs any installer steps; the vanilla installer then
 * fetches and verifies its libraries like any other version.
 */
interface LoaderProvider {
    val type: LoaderType

    /**
     * Builds for [mcVersion], newest first. Empty when the loader doesn't support that version.
     * [GameInstaller.loaderVersions][dev.verdant.core.install.GameInstaller.loaderVersions] adds
     * the default choice, test results and known problems ([LoaderAdvice]).
     */
    suspend fun versions(mcVersion: String): List<LoaderVersion>

    /** Returns the installed version id, e.g. `fabric-loader-0.16.9-1.21.4`. */
    suspend fun install(mcVersion: String, loaderVersion: String, listener: ProgressListener): String
}

class LoaderException(message: String, val fix: String? = null) : Exception(message)
