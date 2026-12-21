package dev.verdant.feature.modadvice

import dev.verdant.core.compat.AndroidMod
import dev.verdant.core.content.PlanAdvice
import dev.verdant.core.launch.IssueLevel
import dev.verdant.core.launch.LaunchFix
import dev.verdant.core.launch.LaunchIssue
import dev.verdant.core.launch.PreLaunchChecker
import dev.verdant.core.model.LoaderType
import dev.verdant.core.repo.ModMeta

/** A jar in `mods/`, on or off. [file] is the name without `.disabled`. */
data class InstalledMod(val file: String, val enabled: Boolean, val meta: ModMeta?, val modified: Long = 0L)

/**
 * Smart mod advice (D-118): problems in an instance's mods the loader would stop on, or that are
 * known not to work on Android, each in plain words with a one-tap fix. Pure: the caller scans the
 * folder and reads the Android list from compat/overrides.json.
 *
 * Wrong-loader and duplicate jars stay in [PreLaunchChecker.mods], which runs whether or not this
 * feature is on.
 */
object ModAdvisor {
    /**
     * Ids every instance of a loader has without a mod jar: the game, Java and the loader itself
     * (and what the loader bundles: Fabric Loader 0.15+ and NeoForge ship MixinExtras).
     */
    fun platformIds(loader: LoaderType): Set<String> = BASE + when (loader) {
        LoaderType.FABRIC, LoaderType.LEGACY_FABRIC -> setOf("fabricloader", "fabric-loader", "mixinextras")
        LoaderType.QUILT -> setOf("fabricloader", "fabric-loader", "quilt_loader", "mixinextras")
        LoaderType.FORGE, LoaderType.CLEANROOM -> setOf("forge", "fml", "javafml", "lowcodefml", "mcp")
        LoaderType.NEOFORGE -> setOf("neoforge", "forge", "fml", "javafml", "lowcodefml", "mixinextras")
        else -> emptySet()
    }

    private val BASE = setOf("minecraft", "java")

    /**
     * Every problem found, launch blockers first. [launchOnly] drops what isn't worth stopping Play
     * for (Android "warning" entries) and anything the player chose not to be warned about again.
     */
    fun check(
        mcVersion: String,
        loader: LoaderType,
        mods: List<InstalledMod>,
        android: List<AndroidMod>,
        ignored: Set<String> = emptySet(),
        launchOnly: Boolean = false,
    ): List<LaunchIssue> {
        val accepted = PreLaunchChecker.acceptedLoaders(loader, mcVersion) ?: return emptyList()
        // Jars for another loader are reported (and disabled) by the wrong-loader check; they won't load anyway.
        val on = mods.filter { it.enabled && (it.meta == null || it.meta.loader in accepted) }
        val out = ArrayList<LaunchIssue>()
        out += missing(loader, on, mods.filter { !it.enabled && (it.meta == null || it.meta.loader in accepted) })
        out += breaks(on)
        out += gameVersion(mcVersion, on)
        out += androidList(mcVersion, loader, on, android, launchOnly)
        return out.filter { it.id !in ignored }.sortedBy { it.level.ordinal }
    }

    private fun idsOf(m: ModMeta) = listOfNotNull(m.id) + m.provides + m.nested

    private fun missing(loader: LoaderType, on: List<InstalledMod>, off: List<InstalledMod>): List<LaunchIssue> {
        val have = platformIds(loader) + on.flatMap { it.meta?.let(::idsOf).orEmpty() }
        // A missing id → the mods that need it.
        val need = LinkedHashMap<String, MutableList<String>>()
        for (m in on) {
            val meta = m.meta ?: continue
            for (dep in meta.depends.keys) if (dep !in have) need.getOrPut(dep) { ArrayList() } += meta.name
        }
        if (need.isEmpty()) return emptyList()
        val out = ArrayList<LaunchIssue>()
        // Turned off by hand (or by a profile): turning them back on is the fix.
        val enable = need.keys.mapNotNull { id -> off.firstOrNull { o -> o.meta?.let(::idsOf)?.contains(id) == true }?.let { id to it } }
        if (enable.isNotEmpty()) {
            val files = enable.map { it.second.file }.distinct()
            out += LaunchIssue(
                "advice-enable", IssueLevel.BLOCKER,
                if (files.size == 1) "A mod another mod needs is turned off" else "Mods other mods need are turned off",
                enable.joinToString(" ") { (id, o) -> "${names(need.getValue(id))} ${if (need.getValue(id).size == 1) "needs" else "need"} ${o.meta?.name ?: id}, which is turned off." } +
                    " The game stops at start-up without ${if (files.size == 1) "it" else "them"}.",
                LaunchFix.EnableMods(files),
            )
        }
        for ((id, who) in need) {
            if (enable.any { it.first == id }) continue
            out += LaunchIssue(
                "advice-missing:$id", IssueLevel.BLOCKER, "Missing mod: ${pretty(id)}",
                "${names(who)} ${if (who.size == 1) "needs" else "need"} \"$id\", which isn't installed. The loader stops the game at start-up until it's added.",
                LaunchFix.InstallMod(id, pretty(id)),
            )
        }
        return out
    }

    private fun breaks(on: List<InstalledMod>): List<LaunchIssue> {
        val out = ArrayList<LaunchIssue>()
        val seen = HashSet<Pair<String, String>>()
        for (a in on) {
            val meta = a.meta ?: continue
            for ((id, range) in meta.breaks) {
                val b = on.firstOrNull { it !== a && it.meta?.let(::idsOf)?.contains(id) == true } ?: continue
                val bVersion = b.meta?.version
                val hit = if (range == "*" || range.isBlank()) true else bVersion?.let { VersionRanges.matches(range, it, meta.loader) } ?: false
                if (hit != true) continue
                if (!seen.add(a.file to b.file)) continue
                out += LaunchIssue(
                    "advice-breaks:${meta.id ?: a.file}:$id", IssueLevel.BLOCKER, "${meta.name} can't run with ${b.meta?.name ?: id}",
                    "${meta.name} says it doesn't work together with ${b.meta?.name ?: id}${if (range != "*") " ($range)" else ""}; the game stops or crashes with both. Disable ${b.meta?.name ?: b.file}?",
                    LaunchFix.DisableMods(listOf(b.file)),
                )
            }
        }
        return out
    }

    private fun gameVersion(mcVersion: String, on: List<InstalledMod>): List<LaunchIssue> {
        val wrong = on.filter { m ->
            val meta = m.meta ?: return@filter false
            val range = meta.depends["minecraft"] ?: return@filter false
            VersionRanges.matches(range, mcVersion, meta.loader) == false
        }
        if (wrong.isEmpty()) return emptyList()
        return listOf(LaunchIssue(
            "advice-mcversion", IssueLevel.BLOCKER,
            if (wrong.size == 1) "A mod is for another Minecraft version" else "${wrong.size} mods are for another Minecraft version",
            "${names(wrong.map { "${it.meta!!.name} (needs ${it.meta.depends["minecraft"]})" })} won't load on Minecraft $mcVersion. Disable ${if (wrong.size == 1) "it" else "them"}, then look for a version made for $mcVersion in Browse?",
            LaunchFix.DisableMods(wrong.map { it.file }),
        ))
    }

    /** Android list entries that match an enabled jar. */
    fun androidMatches(mcVersion: String, loader: LoaderType, on: List<InstalledMod>, android: List<AndroidMod>): List<Pair<AndroidMod, List<InstalledMod>>> =
        android.mapNotNull { e ->
            if (e.loaders.isNotEmpty() && e.loaders.none { it.equals(loader.display, true) || (loader == LoaderType.LEGACY_FABRIC && it.equals("Fabric", true)) }) return@mapNotNull null
            if (e.mcVersions != null && VersionRanges.fabric(e.mcVersions!!, mcVersion) != true) return@mapNotNull null
            val pats = e.files.mapNotNull { runCatching { Regex(it, RegexOption.IGNORE_CASE) }.getOrNull() }
            val hits = on.filter { m ->
                val byId = m.meta?.id != null && m.meta.id in e.ids
                val byFile = pats.any { it.containsMatchIn(m.file) }
                (byId || byFile) && (e.modVersions == null || m.meta?.version?.let { v -> VersionRanges.fabric(e.modVersions!!, v) } == true)
            }
            if (hits.isEmpty()) null else e to hits
        }

    private fun androidList(mcVersion: String, loader: LoaderType, on: List<InstalledMod>, android: List<AndroidMod>, launchOnly: Boolean): List<LaunchIssue> =
        androidMatches(mcVersion, loader, on, android).mapNotNull { (e, hits) ->
            val level = when (e.severity.lowercase()) { "crash", "broken" -> IssueLevel.BLOCKER; else -> IssueLevel.WARNING }
            if (launchOnly && level != IssueLevel.BLOCKER) return@mapNotNull null
            val files = hits.map { it.file }
            val alt = e.alternative?.let { a -> (a.modrinth[loader.display] ?: a.modrinth.entries.firstOrNull { it.key.equals(loader.display, true) }?.value ?: a.modrinth["*"])?.let { slug -> a.name to slug } }
            val fix = when {
                alt != null -> LaunchFix.ReplaceMod(files, alt.second, alt.first)
                e.renderer != null -> LaunchFix.UseRenderer(e.renderer!!, e.rendererName ?: e.renderer!!)
                e.severity.lowercase() == "warning" -> null
                else -> LaunchFix.DisableMods(files)
            }
            val headline = when (e.severity.lowercase()) {
                "crash" -> "${e.name} crashes on Android"
                "broken" -> "${e.name} doesn't work on Android"
                else -> "${e.name} has limits on Android"
            }
            LaunchIssue("advice-android:${e.ids.firstOrNull() ?: e.name}", level, headline, e.reason, fix)
        }

    /** Warnings for installing a project from Browse, matched by its Modrinth/CurseForge slug. */
    fun forProject(slug: String, mcVersion: String, loader: LoaderType, android: List<AndroidMod>): List<PlanAdvice> =
        android.filter { e ->
            e.slugs.any { it.equals(slug, true) } &&
                (e.loaders.isEmpty() || e.loaders.any { it.equals(loader.display, true) }) &&
                (e.mcVersions == null || VersionRanges.fabric(e.mcVersions!!, mcVersion) != false)
        }.map { e ->
            val alt = e.alternative?.let { a -> (a.modrinth.entries.firstOrNull { it.key.equals(loader.display, true) }?.value ?: a.modrinth["*"])?.let { a.name to it } }
            val title = when (e.severity.lowercase()) {
                "crash" -> "${e.name} crashes on Android"
                "broken" -> "${e.name} doesn't work on Android"
                else -> "${e.name} has limits on Android"
            }
            PlanAdvice(title, e.reason + if (e.modVersions != null) " (versions ${e.modVersions})" else "", alt?.second, alt?.first)
        }

    /** "fabric-api" → "Fabric API"-ish: good enough for a button until Modrinth gives the real name. */
    fun pretty(id: String): String = id.split('-', '_').joinToString(" ") { w ->
        when (w.lowercase()) { "api" -> "API"; "lib" -> "Lib"; else -> w.replaceFirstChar { it.uppercase() } }
    }

    private fun names(list: List<String>): String = if (list.size <= 3) list.joinToString(", ") else list.take(3).joinToString(", ") + " and ${list.size - 3} more"
}
