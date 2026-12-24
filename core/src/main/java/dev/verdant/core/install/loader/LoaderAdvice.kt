package dev.verdant.core.install.loader

import dev.verdant.core.compat.CompatFile
import dev.verdant.core.compat.LoaderRule
import dev.verdant.core.model.LoaderType

/** What's known against a loader build on a game version. */
data class LoaderProblem(
    /** The game can't start with it. False: it works, but should be updated. */
    val blocks: Boolean,
    val reason: String,
    /** The oldest build that works, when known. */
    val min: String? = null,
    /** No build of this loader works with the game version yet. */
    val unsupported: Boolean = false,
)

/**
 * Picks the loader build for new instances and judges existing ones (D-121). The pick is the newest
 * finished build that works; a beta only when no finished build does. Pure, for tests.
 */
object LoaderAdvice {
    fun advise(type: LoaderType, mc: String, list: List<LoaderVersion>, compat: CompatFile): List<LoaderVersion> {
        val key = type.name.lowercase()
        val tested = compat.testedLoaders.filter { it.loader.equals(key, true) && it.mc == mc }
        val judged = list.map { v ->
            val result = when (tested.lastOrNull { it.version == v.version }?.result) {
                "pass" -> TestResult.PASSED
                "started" -> TestResult.STARTED
                else -> TestResult.NONE
            }
            v.copy(tested = result, problem = problem(type, mc, v.version, compat.loaderRules)?.takeIf { it.blocks }?.reason, suggested = false)
        }
        val pick = pick(judged)?.version
        return judged.map { if (it.version == pick) it.copy(suggested = true) else it }
    }

    /**
     * [list] is newest first. Fabric marks a brand-new build `stable: false` until it stands behind
     * it, so its marked build wins over a newer unmarked one.
     */
    private fun pick(list: List<LoaderVersion>): LoaderVersion? {
        val works = list.filter { it.problem == null }
        return works.firstOrNull { it.stable && !it.beta } ?: works.firstOrNull { !it.beta } ?: works.firstOrNull()
    }

    fun problem(type: LoaderType, mc: String, version: String, rules: List<LoaderRule>): LoaderProblem? {
        val mine = rules.filter { it.loader.equals(type.name, true) && covers(it, mc) }
        val short = short(type, mc, version)
        fun same(v: String) = v == version || v == short
        mine.firstOrNull { it.unsupported }?.let { return LoaderProblem(true, it.reason, unsupported = true) }
        mine.firstOrNull { r -> r.min != null && order(type).compare(short, short(type, mc, r.min)) < 0 || r.broken.any(::same) }
            ?.let { return LoaderProblem(true, it.reason, it.min) }
        return mine.firstOrNull { it.outdated.any(::same) }?.let { LoaderProblem(false, it.reason) }
    }

    private fun short(type: LoaderType, mc: String, v: String) =
        if (type == LoaderType.FORGE || type == LoaderType.NEOFORGE) ForgeLikeProvider.shortForge(v, mc) else v

    private fun order(type: LoaderType): Comparator<String> = if (type == LoaderType.OPTIFINE) EditionOrder else VersionOrder

    /** Snapshots and pre-releases count as the version they lead to ("26.4-pre-1" as 26.4). Weekly names ("25w14a") match only rules without a range. */
    private fun covers(r: LoaderRule, mc: String): Boolean {
        if (r.mcFrom == null && r.mcTo == null) return true
        val base = Regex("^\\d+(\\.\\d+)+").find(mc)?.value ?: return false
        return (r.mcFrom == null || VersionOrder.compare(base, r.mcFrom) >= 0) && (r.mcTo == null || VersionOrder.compare(base, r.mcTo) <= 0)
    }
}
