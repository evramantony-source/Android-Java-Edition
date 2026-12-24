package dev.verdant.core.install

import dev.verdant.core.compat.CompatFile
import dev.verdant.core.install.loader.LoaderAdvice
import dev.verdant.core.install.loader.LoaderException
import dev.verdant.core.install.loader.LoaderProblem
import dev.verdant.core.install.loader.LoaderProvider
import dev.verdant.core.install.loader.LoaderVersion
import dev.verdant.core.model.Instance
import dev.verdant.core.model.LoaderType
import dev.verdant.core.paths.LauncherPaths
import dev.verdant.core.repo.InstanceRepository

/**
 * Makes an instance launchable: installs its mod loader the first time (which gives the
 * instance its loader version id), then installs or repairs every file through
 * [VanillaInstaller], which follows the loader version up to its vanilla parent.
 */
class GameInstaller(
    private val paths: LauncherPaths,
    private val vanilla: VanillaInstaller,
    private val instances: InstanceRepository,
    private val providers: Map<LoaderType, LoaderProvider>,
    /** Loader minimums and launch-test results (`compat/overrides.json`). */
    private val compat: () -> CompatFile = { CompatFile() },
) {
    fun provider(type: LoaderType): LoaderProvider? = providers[type]

    val supportedLoaders: Set<LoaderType> get() = providers.keys

    /**
     * Builds of [type] for [mcVersion], newest first, with known problems, launch-test results and
     * the one the launcher picks by itself ([LoaderVersion.suggested]; none when no build works).
     */
    suspend fun loaderVersions(type: LoaderType, mcVersion: String): List<LoaderVersion> =
        LoaderAdvice.advise(type, mcVersion, provider(type)?.versions(mcVersion) ?: emptyList(), compat())

    /** What's known against [loaderVersion] of [type] on [mcVersion]; null when nothing is. */
    fun loaderProblem(type: LoaderType, mcVersion: String, loaderVersion: String): LoaderProblem? =
        LoaderAdvice.problem(type, mcVersion, loaderVersion, compat().loaderRules)

    suspend fun ensureInstalled(instance: Instance, skipIntegrity: Boolean, listener: ProgressListener): Instance {
        var inst = instance
        if (inst.loader != LoaderType.VANILLA) {
            val loaderVersion = inst.loaderVersion ?: throw LoaderException("${inst.loader.display} version isn't set for this instance.", "Pick a loader version in the instance settings.")
            val p = provider(inst.loader) ?: throw LoaderException("${inst.loader.display} isn't supported yet.")
            val missing = inst.versionId == inst.mcVersion || !paths.versionJson(inst.versionId).isFile
            if (missing) {
                val id = p.install(inst.mcVersion, loaderVersion, listener)
                inst = instances.update(inst.id) { it.copy(versionId = id) } ?: inst.copy(versionId = id)
            }
        }
        vanilla.install(inst.versionId, skipIntegrity, listener)
        return inst
    }

    /** Re-installs the loader on the next launch (after changing its version or the game version). */
    suspend fun resetLoader(id: String) = instances.update(id) { it.copy(versionId = it.mcVersion) }
}
