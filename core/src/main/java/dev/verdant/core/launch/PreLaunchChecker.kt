package dev.verdant.core.launch

import dev.verdant.core.install.loader.LoaderProblem
import dev.verdant.core.model.LoaderType

/** How serious a problem found before launch is. */
enum class IssueLevel {
    /** The game would fail to start or crash; Play needs a fix or "Play anyway". */
    BLOCKER,
    /** The game may start but run badly or crash later. */
    WARNING,
}

/** One-tap fixes the launcher can apply for a [LaunchIssue]. */
sealed interface LaunchFix {
    /** Set this instance's memory to [mb]. */
    data class SetMemory(val mb: Int) : LaunchFix
    /** Let the launcher pick Java for this instance. */
    data object AutomaticJava : LaunchFix
    /** Use renderer [id] for this instance. */
    data class UseRenderer(val id: String, val name: String) : LaunchFix
    /** Disable these jars in `mods/` (file names). */
    data class DisableMods(val files: List<String>) : LaunchFix
    /** Open Android's storage settings. */
    data object OpenStorageSettings : LaunchFix
    /** Open Android's battery saver settings. */
    data object OpenBatterySaver : LaunchFix
    /** Check every game file against its SHA-1 on the next launch and replace bad ones. */
    data object Repair : LaunchFix
    /** Disable the jars in `mods/` whose metadata id is one of [ids]. */
    data class DisableModIds(val ids: List<String>) : LaunchFix
    /** Turn shaders off (Iris and OptiFine) so the game starts. */
    data object DisableShaders : LaunchFix
    /** Search Browse for a missing mod. */
    data class FindMod(val query: String) : LaunchFix
    /** Turn these disabled jars in `mods/` back on (file names without `.disabled`). */
    data class EnableMods(val files: List<String>) : LaunchFix
    /** Download Modrinth project [slug] (with its dependencies) for this instance; falls back to searching Browse. */
    data class InstallMod(val slug: String, val name: String) : LaunchFix
    /** Disable [files] and install Modrinth project [slug] in their place. */
    data class ReplaceMod(val files: List<String>, val slug: String, val name: String) : LaunchFix
    /**
     * Give the instance another build of its loader [name]: [version], or the one the launcher picks
     * when the fix is applied. The loader is installed again on the next launch; mods stay in place.
     */
    data class UpdateLoader(val name: String, val version: String? = null, val display: String? = null) : LaunchFix
    /** Get the files a pack lists but couldn't include from CurseForge, with the saved key. */
    data class GetPackFiles(val count: Int) : LaunchFix
}

data class LaunchIssue(val id: String, val level: IssueLevel, val title: String, val detail: String, val fix: LaunchFix? = null)

/** A mod jar as the checker sees it. [loader] is what its metadata says ("Fabric", "Forge", ...), or null if unknown. */
data class ModJar(val fileName: String, val modId: String?, val loader: String?, val modified: Long)

/** What a pack's own list says is missing (D-125): [titles], and whether CurseForge can still be asked with the saved key. */
data class MissingPackFiles(val titles: List<String>, val canDownload: Boolean, val hasKey: Boolean)

/** Everything the checker looks at. Gathered by the launcher; null means "not known, don't check". */
data class CheckInput(
    val mcVersion: String,
    val loader: LoaderType,
    val freeStorageBytes: Long? = null,
    /** Whether this version still has files to download; null if not known. */
    val missingFiles: Int? = null,
    val online: Boolean = true,
    val totalRamMb: Int? = null,
    val availableRamMb: Int? = null,
    val allocatedRamMb: Int,
    val requiredJava: Int? = null,
    /** Java version of the runtime chosen by hand; null = automatic. */
    val chosenJava: Int? = null,
    /** Renderer chosen by hand: id, name and whether it supports [mcVersion]; null = automatic. */
    val chosenRenderer: Triple<String, String, Boolean>? = null,
    /** The best renderer for [mcVersion] on this device: id and name. */
    val bestRenderer: Pair<String, String>? = null,
    val mods: List<ModJar> = emptyList(),
    val powerSaveMode: Boolean = false,
    /** The instance's loader build as people know it ("0.24.0", "47.3.0"). */
    val loaderVersion: String? = null,
    /** What's known against that build on [mcVersion] (compat/overrides.json). */
    val loaderProblem: LoaderProblem? = null,
    /** The build to update to: version and display name; null when it couldn't be looked up. */
    val loaderUpdate: Pair<String, String>? = null,
    /** Files the pack's Missing Mods Checker would stop the game for; null when nothing is missing. */
    val packFiles: MissingPackFiles? = null,
)

/**
 * Looks for problems before launch and says, in plain words, what to do about each one.
 * Pure, so every rule is unit tested.
 */
object PreLaunchChecker {
    /** Below this the game can't even write its logs and saves safely. */
    const val MIN_FREE_BYTES = 200L * 1024 * 1024
    /** Rough room needed when a version still has to download (client, libraries, assets). */
    const val DOWNLOAD_BYTES = 1024L * 1024 * 1024
    /** What Android, the launcher and the renderer need besides the Java heap. */
    const val SYSTEM_RESERVE_MB = 1536

    fun check(i: CheckInput): List<LaunchIssue> = buildList {
        storage(i)?.let(::add)
        memory(i).let(::addAll)
        loader(i)?.let(::add)
        java(i)?.let(::add)
        renderer(i)?.let(::add)
        addAll(packFiles(i))
        addAll(mods(i))
        if (i.powerSaveMode) add(LaunchIssue(
            "power-save", IssueLevel.WARNING, "Battery saver is on",
            "Android slows the processor down in battery saver, so the game will run at a lower frame rate.",
            LaunchFix.OpenBatterySaver,
        ))
    }.sortedBy { it.level }

    private fun packFiles(i: CheckInput): List<LaunchIssue> {
        val p = i.packFiles?.takeIf { it.titles.isNotEmpty() } ?: return emptyList()
        // Without the checker mod nothing waits for the files; the mod checks say what is broken without them.
        val checker = i.mods.filter { it.modId == dev.verdant.core.content.modpack.PackFiles.CHECKER_ID }.map { it.fileName }.ifEmpty { return emptyList() }
        val n = p.titles.size
        val names = p.titles.take(3).joinToString(", ") + if (n > 3) " and ${n - 3} more" else ""
        val how = when {
            p.canDownload -> "The launcher can get them with your CurseForge key. Files whose authors block other apps are left for you to download by hand."
            !p.hasKey -> "Add your CurseForge key in Settings → CurseForge and press Play again to get them here, or download them by hand from the instance's Content tab."
            else -> "CurseForge doesn't let the launcher download ${if (n == 1) "it" else "them"}. Get ${if (n == 1) "it" else "them"} by hand from the instance's Content tab."
        }
        return listOf(
            LaunchIssue(
                "pack-files", IssueLevel.BLOCKER, if (n == 1) "This pack needs 1 more file from CurseForge" else "This pack needs $n more files from CurseForge",
                "The pack couldn't include $names. $how", if (p.canDownload) LaunchFix.GetPackFiles(n) else null,
            ),
            LaunchIssue(
                "pack-files-checker", IssueLevel.BLOCKER, "The pack would wait forever for those files",
                "Its Missing Mods Checker opens a window that Android can't show, and the game doesn't start until every file is there. You can turn it off and try without the files, but if other mods need them the game crashes while starting.",
                LaunchFix.DisableMods(checker),
            ),
        )
    }

    /** The most memory this device can give the game safely, rounded to 256 MB. */
    fun safeMaxMemory(totalRamMb: Int): Int = ((totalRamMb - SYSTEM_RESERVE_MB).coerceAtLeast(512) / 256) * 256

    /** A sensible allocation: 2 GB vanilla, more for big mod lists, never above [safeMaxMemory]. */
    fun recommendedMemory(totalRamMb: Int, loader: LoaderType, modCount: Int): Int {
        val want = when {
            loader == LoaderType.VANILLA || loader == LoaderType.OPTIFINE -> 2048
            modCount >= 100 -> 6144
            modCount >= 50 -> 4096
            modCount >= 10 -> 3072
            else -> 2048
        }
        return want.coerceAtMost(safeMaxMemory(totalRamMb)).coerceAtLeast(1024)
    }

    private fun storage(i: CheckInput): LaunchIssue? {
        val free = i.freeStorageBytes ?: return null
        val missing = i.missingFiles
        if (missing != null && missing > 0 && !i.online) return LaunchIssue(
            "offline", IssueLevel.BLOCKER, "No internet connection",
            "This version still needs $missing files from Mojang or the mod loader. Connect to the internet for this first launch; later launches work offline.",
        )
        val need = if (missing == null || missing > 0) DOWNLOAD_BYTES else MIN_FREE_BYTES
        if (free >= need) return null
        val mb = free / (1024 * 1024)
        return LaunchIssue(
            "storage", if (free < MIN_FREE_BYTES) IssueLevel.BLOCKER else IssueLevel.WARNING, "Storage is almost full",
            if (need == DOWNLOAD_BYTES) "Only $mb MB is free, and this version still has files to download (up to about 1 GB). Free some space first."
            else "Only $mb MB is free. The game needs room for logs, saves and its cache, and may fail to save your world.",
            LaunchFix.OpenStorageSettings,
        )
    }

    private fun memory(i: CheckInput): List<LaunchIssue> {
        val total = i.totalRamMb ?: return emptyList()
        val enabledMods = i.mods.size
        val safe = safeMaxMemory(total)
        val rec = recommendedMemory(total, i.loader, enabledMods)
        val out = mutableListOf<LaunchIssue>()
        if (i.allocatedRamMb > safe) out += LaunchIssue(
            "memory-high", if (i.allocatedRamMb > total - 512) IssueLevel.BLOCKER else IssueLevel.WARNING, "Too much memory for this device",
            "The game is set to use ${i.allocatedRamMb} MB, but this device has $total MB in total. Android will close the game when it runs short. Use $rec MB instead.",
            LaunchFix.SetMemory(rec),
        ) else if (i.allocatedRamMb < rec && rec - i.allocatedRamMb >= 1024 && enabledMods >= 10) out += LaunchIssue(
            "memory-low", IssueLevel.WARNING, "Not much memory for $enabledMods mods",
            "${i.allocatedRamMb} MB is little for this many mods; the game may stop with \"out of memory\". Use $rec MB instead.",
            LaunchFix.SetMemory(rec),
        )
        val avail = i.availableRamMb
        if (avail != null && out.isEmpty() && i.allocatedRamMb > avail) out += LaunchIssue(
            "memory-busy", IssueLevel.WARNING, "Other apps are using memory",
            "Only $avail MB is free right now and the game wants ${i.allocatedRamMb} MB. Close other apps, or Android may close the game.",
        )
        return out
    }

    /** A loader build known not to work with this game version: the game would stop before it starts. */
    private fun loader(i: CheckInput): LaunchIssue? {
        val p = i.loaderProblem?.takeIf { it.blocks } ?: return null
        val name = i.loader.display
        if (p.unsupported) return LaunchIssue(
            "loader-unsupported", IssueLevel.BLOCKER, "$name doesn't support Minecraft ${i.mcVersion} yet",
            "${p.reason} ${if (i.loader != LoaderType.FABRIC) "Create a Fabric instance for ${i.mcVersion} instead, or use an older Minecraft version." else "Use an older Minecraft version."}".trim(),
        )
        // Offline there is no list to choose from; the oldest working build is known from the rule.
        val target = i.loaderUpdate ?: p.min?.let { it to it }
        return LaunchIssue(
            "loader-old", IssueLevel.BLOCKER, "$name ${i.loaderVersion.orEmpty()} doesn't work with Minecraft ${i.mcVersion}",
            listOf(p.reason, target?.let { "Update it to ${it.second}; your mods and worlds stay in place." } ?: "Pick another $name version in the instance settings.")
                .filter { it.isNotBlank() }.joinToString(" "),
            LaunchFix.UpdateLoader(name, target?.first, target?.second),
        )
    }

    private fun java(i: CheckInput): LaunchIssue? {
        val need = i.requiredJava ?: return null
        val chosen = i.chosenJava ?: return null
        return when {
            chosen < need -> LaunchIssue(
                "java-old", IssueLevel.BLOCKER, "Java $chosen is too old",
                "Minecraft ${i.mcVersion} needs Java $need, but this instance is set to a Java $chosen runtime.",
                LaunchFix.AutomaticJava,
            )
            // Forge and old mods for Java 8 versions break on newer Java.
            need == 8 && chosen > 8 && i.loader != LoaderType.VANILLA -> LaunchIssue(
                "java-new", IssueLevel.WARNING, "Java $chosen may not work with these mods",
                "Minecraft ${i.mcVersion} with ${i.loader.display} is made for Java 8. Many of its mods fail on Java $chosen.",
                LaunchFix.AutomaticJava,
            )
            else -> null
        }
    }

    private fun renderer(i: CheckInput): LaunchIssue? {
        val (id, name, supported) = i.chosenRenderer ?: return null
        if (supported) return null
        val best = i.bestRenderer?.takeIf { it.first != id }
        return LaunchIssue(
            "renderer", IssueLevel.WARNING, "$name doesn't support ${i.mcVersion}",
            if (best != null) "The launcher would switch to ${best.second} for this launch. Make that this instance's renderer?" else "Choose another renderer in the instance settings.",
            best?.let { LaunchFix.UseRenderer(it.first, it.second) },
        )
    }

    /** Which loaders' mods an instance can load. Quilt loads Fabric mods; NeoForge 1.20.1 loads Forge mods. */
    fun acceptedLoaders(loader: LoaderType, mcVersion: String): Set<String>? = when (loader) {
        LoaderType.FABRIC, LoaderType.LEGACY_FABRIC -> setOf("Fabric")
        LoaderType.QUILT -> setOf("Quilt", "Fabric")
        LoaderType.FORGE, LoaderType.CLEANROOM -> setOf("Forge")
        LoaderType.NEOFORGE -> if (mcVersion == "1.20.1") setOf("NeoForge", "Forge") else setOf("NeoForge")
        LoaderType.VANILLA, LoaderType.OPTIFINE -> null
    }

    /** The mod checks alone (wrong loader, duplicates), for the instance page's mod check. */
    fun mods(i: CheckInput): List<LaunchIssue> {
        val accepted = acceptedLoaders(i.loader, i.mcVersion) ?: return emptyList()
        val out = mutableListOf<LaunchIssue>()
        val wrong = i.mods.filter { it.loader != null && it.loader !in accepted }
        if (wrong.isNotEmpty()) out += LaunchIssue(
            "mods-loader", IssueLevel.BLOCKER,
            if (wrong.size == 1) "A mod is for another loader" else "${wrong.size} mods are for another loader",
            "${names(wrong.map { "${it.fileName} (${it.loader})" })} can't run on ${i.loader.display}, and the game will stop at start-up. Disable ${if (wrong.size == 1) "it" else "them"}?",
            LaunchFix.DisableMods(wrong.map { it.fileName }),
        )
        // The same mod twice: keep the newest file.
        val dupes = i.mods.filter { it.modId != null && it !in wrong }.groupBy { it.modId }.values.filter { it.size > 1 }
        if (dupes.isNotEmpty()) {
            val older = dupes.flatMap { g -> g.sortedByDescending { it.modified }.drop(1) }
            out += LaunchIssue(
                "mods-duplicate", IssueLevel.BLOCKER, "The same mod is installed twice",
                "${names(dupes.map { g -> g.first().modId!! })}: the game stops when a mod is loaded twice. Disable the older ${if (older.size == 1) "copy" else "copies"} (${names(older.map { it.fileName })})?",
                LaunchFix.DisableMods(older.map { it.fileName }),
            )
        }
        return out
    }

    private fun names(list: List<String>): String = if (list.size <= 3) list.joinToString(", ") else list.take(3).joinToString(", ") + " and ${list.size - 3} more"
}
