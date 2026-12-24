package dev.verdant.core.compat

import dev.verdant.core.install.TolerantListSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * `compat/overrides.json`: fixes for particular game versions that can be shipped by editing one
 * JSON file on GitHub, without a new APK. The app downloads the file from the repository's main
 * branch, keeps the last good copy for offline use, and falls back to the copy built into the APK.
 * Every field is optional; unknown fields are ignored. docs/MAINTENANCE.md explains each one.
 */
@Serializable
data class CompatFile(
    val schema: Int = 1,
    @Serializable(with = RuleList::class) val rules: List<CompatRule> = emptyList(),
    /** Where to download a Java runtime the APK doesn't bundle, tried in order. */
    @Serializable(with = JavaSourceList::class) val javaSources: List<JavaSource> = emptyList(),
    /** What Minecraft's Vulkan renderer needs from the device (Graphics compatibility screen, Auto API). */
    val vulkan: VulkanNeeds? = null,
    /** Mods known to fail or misbehave on Android, for the mod advice checks (D-118). */
    @Serializable(with = AndroidModList::class) val androidMods: List<AndroidMod> = emptyList(),
    /** Which mod loader builds work with which game versions (D-121). */
    @Serializable(with = LoaderRuleList::class) val loaderRules: List<LoaderRule> = emptyList(),
    /** Loader builds a launch test has started, exactly as tested; only these may be called "recommended". */
    @Serializable(with = TestedLoaderList::class) val testedLoaders: List<TestedLoader> = emptyList(),
)

/**
 * Loader builds that don't work with some game versions. Checked before every launch and when the
 * launcher picks a loader build. Every field but [loader] is optional.
 */
@Serializable
data class LoaderRule(
    /** "fabric", "quilt", "forge", "neoforge", "optifine", "legacy_fabric". */
    val loader: String,
    /** Oldest game version the rule covers, e.g. "26.1" (its snapshots and pre-releases included); null = all. */
    val mcFrom: String? = null,
    /** Newest game version the rule covers, inclusive; null = all. */
    val mcTo: String? = null,
    /** The oldest build that works. */
    val min: String? = null,
    /** Builds that don't work although they are newer than [min]. */
    val broken: List<String> = emptyList(),
    /** No build of this loader works yet: shown as "Not supported yet", with Fabric suggested instead. */
    val unsupported: Boolean = false,
    /** Builds that work but should be replaced; the instance page offers the update, launches aren't stopped. */
    val outdated: List<String> = emptyList(),
    /** Plain-language reason, shown to the player. */
    val reason: String = "",
    /** Where this comes from, for people reading the file. */
    val sources: List<String> = emptyList(),
)

/** One launch-tested combination. */
@Serializable
data class TestedLoader(
    val loader: String,
    val mc: String,
    /** The exact loader build, as the launcher installs it. */
    val version: String,
    /** "pass" = title screen reached; "started" = the game started, but the emulator's GPU can't draw this version. */
    val result: String,
    /** Workflow run or date, for people reading the file. */
    val source: String? = null,
)

/**
 * One mod that doesn't work (or works badly) on Android. A jar matches when its mod id is in [ids]
 * or its file name matches one of [files] (regular expressions, case ignored), and the instance's
 * loader and game version and the mod's own version fit the optional filters.
 */
@Serializable
data class AndroidMod(
    val name: String,
    val ids: List<String> = emptyList(),
    val files: List<String> = emptyList(),
    /** Modrinth and CurseForge project slugs, so Browse can warn before installing. */
    val slugs: List<String> = emptyList(),
    /** "crash" (the game won't start), "broken" (starts, but the mod doesn't work) or "warning" (works with limits). */
    val severity: String = "warning",
    /** Plain-language reason, shown to the player. */
    val reason: String,
    /** Fabric, Quilt, Forge, NeoForge; empty = all. */
    val loaders: List<String> = emptyList(),
    /** Game version range in Fabric syntax (">=1.16 <1.17", "1.12.x"); null = all. */
    val mcVersions: String? = null,
    /** Mod version range in Fabric syntax ("<2.0"); null = all. */
    val modVersions: String? = null,
    /** A mod to install instead, per loader. */
    val alternative: AndroidAlternative? = null,
    /** A renderer that makes the mod work (renderer id and name), offered as the fix. */
    val renderer: String? = null,
    val rendererName: String? = null,
    /** Where this entry comes from (issue or wiki links). */
    val sources: List<String> = emptyList(),
)

@Serializable
data class AndroidAlternative(
    val name: String,
    /** Loader name ("Fabric", "Forge"...) or "*" → Modrinth project slug. */
    val modrinth: Map<String, String> = emptyMap(),
)

@Serializable
data class CompatRule(
    /** Free text for people reading the file. */
    val comment: String? = null,
    val match: Match = Match(),
    /** Added to the Java arguments, after the launcher's own. */
    val jvmArgs: List<String> = emptyList(),
    /** Java arguments starting with any of these are removed (from the version's own and the launcher's). */
    val removeJvmArgs: List<String> = emptyList(),
    /** Added to the end of the game arguments. */
    val gameArgs: List<String> = emptyList(),
    /** Game arguments equal to one of these are removed, with the value that follows them. */
    val removeGameArgs: List<String> = emptyList(),
    /** Environment variables for the game process. */
    val env: Map<String, String> = emptyMap(),
    /** Use this Java major version instead of the one the version's JSON asks for. */
    val java: Int? = null,
    /** Preferred renderer (name or id) when the instance's renderer is Automatic. */
    val renderer: String? = null,
    /** "opengl" or "vulkan": used when the instance's Graphics API is Auto. */
    val graphicsApi: String? = null,
    /** Bundled LWJGL to use ("3.3.3", "3.4.1", or any folder a newer engine bundles). */
    val lwjgl: String? = null,
    /** Library swaps: a library whose name starts with [LibraryPatch.match] is replaced or removed. */
    val libraries: List<LibraryPatch> = emptyList(),
    /**
     * Which Vulkan driver Minecraft's own Vulkan renderer gets: "system-first" (the device's
     * libvulkan.so; the bundled Turnip only when the system driver finds no GPU or lacks what Minecraft
     * needs) or "turnip-first" (Turnip on Adreno, the system driver when Turnip can't load). The Zink
     * renderer keeps its own setting. Usually matched by [Match.gpus] or [Match.devices].
     */
    val vulkanDriver: String? = null,
)

@Serializable
data class Match(
    /** Exact version ids, e.g. ["26.2-snapshot-1"]. */
    val versions: List<String> = emptyList(),
    /** A regular expression the version id must match, e.g. "^26\\.2". */
    val pattern: String? = null,
    /** Oldest version (inclusive), by Mojang's release time. */
    val from: String? = null,
    /** Newest version (inclusive), by Mojang's release time. */
    val to: String? = null,
    /** Mojang's version types, e.g. ["snapshot"]. */
    val types: List<String> = emptyList(),
    /** Loaders, e.g. ["vanilla", "fabric", "neoforge"]. */
    val loaders: List<String> = emptyList(),
    /** Regular expressions for the GPU (OpenGL ES renderer string, e.g. "Adreno \\(TM\\) 830"), case ignored. */
    val gpus: List<String> = emptyList(),
    /** Phone models (Android's Build.MODEL, e.g. "SM-S938B"); a model starting with one of these matches. */
    val devices: List<String> = emptyList(),
)

@Serializable
data class LibraryPatch(
    /** "group:artifact" (optionally ":version") of the library to change. */
    val match: String,
    /** Remove the library from the classpath instead of replacing it. */
    val remove: Boolean = false,
    /** Replacement "group:artifact:version". */
    val replace: String? = null,
    /** Download address of the replacement jar. */
    val url: String? = null,
    /** SHA-1 of the replacement jar; required, the file is refused without a match. */
    val sha1: String? = null,
)

@Serializable
data class JavaSource(
    /**
     * "url" (one file per Java version and CPU), "github-release" (search a repository's releases)
     * or "github-files" (a repository folder with Zalith's split runtime: universal.tar.xz,
     * bin-<cpu>.tar.xz and version).
     */
    val type: String,
    /** For "url": the Java major version this file provides. */
    val major: Int? = null,
    /** For "url": "arm64", "x86_64", "arm" or "x86"; omit to use it on every CPU. */
    val arch: String? = null,
    val url: String? = null,
    /** For "url": SHA-256 of the file; required. */
    val sha256: String? = null,
    /** For "github-release": "owner/repo". */
    val repo: String? = null,
    /** For "github-release": exact asset file name with {major} and {arch}, e.g. "jre{major}-{arch}.tar.xz". */
    val asset: String? = null,
    /**
     * For "github-release": a regular expression for the asset name instead of [asset]. {major} is
     * the Java version; {arch} matches every common spelling of the CPU (arm64 also matches aarch64).
     */
    val assetPattern: String? = null,
    /** For "github-files": the folder, with {major}, e.g. "ZalithLauncher/src/main/assets/runtimes/jre-{major}". */
    val path: String? = null,
    /** For "github-files": branch, tag or commit; "main" when omitted. */
    val ref: String? = null,
)

@Serializable
data class VulkanNeeds(
    val minApi: String = "1.2",
    val extensions: List<String> = emptyList(),
    val features: List<String> = emptyList(),
)

/** What applies to one launch: every matching rule, merged in file order (later rules win for single values). */
@Serializable
data class ResolvedCompat(
    val jvmArgs: List<String> = emptyList(),
    val removeJvmArgs: List<String> = emptyList(),
    val gameArgs: List<String> = emptyList(),
    val removeGameArgs: List<String> = emptyList(),
    val env: Map<String, String> = emptyMap(),
    val java: Int? = null,
    val renderer: String? = null,
    val graphicsApi: String? = null,
    val lwjgl: String? = null,
    val libraries: List<LibraryPatch> = emptyList(),
    val vulkanDriver: String? = null,
    /** The matching rules' comments, for the launch log. */
    val applied: List<String> = emptyList(),
) {
    val isEmpty: Boolean get() = applied.isEmpty()

    companion object {
        fun merge(rules: List<CompatRule>): ResolvedCompat = rules.fold(ResolvedCompat()) { acc, r ->
            acc.copy(
                jvmArgs = acc.jvmArgs + r.jvmArgs, removeJvmArgs = acc.removeJvmArgs + r.removeJvmArgs,
                gameArgs = acc.gameArgs + r.gameArgs, removeGameArgs = acc.removeGameArgs + r.removeGameArgs,
                env = acc.env + r.env, java = r.java ?: acc.java, renderer = r.renderer ?: acc.renderer,
                graphicsApi = r.graphicsApi ?: acc.graphicsApi, lwjgl = r.lwjgl ?: acc.lwjgl,
                vulkanDriver = r.vulkanDriver ?: acc.vulkanDriver,
                libraries = acc.libraries + r.libraries, applied = acc.applied + (r.comment ?: "(rule without comment)"),
            )
        }

        /**
         * Removes arguments listed in [remove]. Java arguments match by prefix. Game arguments match
         * exactly, and the value after a matched one ("--quickPlayPath <path>") goes with it.
         */
        fun removeArgs(args: List<String>, remove: List<String>, withValue: Boolean): List<String> {
            if (remove.isEmpty()) return args
            val out = ArrayList<String>(args.size)
            var i = 0
            while (i < args.size) {
                val a = args[i]
                val hit = if (withValue) a in remove else remove.any { a.startsWith(it) }
                if (!hit) { out += a; i++; continue }
                i += if (withValue && i + 1 < args.size && !args[i + 1].startsWith("--")) 2 else 1
            }
            return out
        }
    }
}

object CompatJson {
    val json = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false; encodeDefaults = false }
    fun parse(text: String): CompatFile = json.decodeFromString(CompatFile.serializer(), text)
}

object RuleList : TolerantListSerializer<CompatRule>(CompatRule.serializer())
object JavaSourceList : TolerantListSerializer<JavaSource>(JavaSource.serializer())
object AndroidModList : TolerantListSerializer<AndroidMod>(AndroidMod.serializer())
object LoaderRuleList : TolerantListSerializer<LoaderRule>(LoaderRule.serializer())
object TestedLoaderList : TolerantListSerializer<TestedLoader>(TestedLoader.serializer())
