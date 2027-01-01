package dev.verdant.core.settings

import dev.verdant.core.model.GlobalGameSettings
import dev.verdant.core.net.DownloadSource
import kotlinx.serialization.Serializable

@Serializable
enum class ThemeSetting { SYSTEM, DARK, LIGHT }

/** Everything the launcher remembers outside accounts and instances. New fields need defaults. */
@Serializable
data class LauncherSettings(
    val game: GlobalGameSettings = GlobalGameSettings(),
    val downloadSource: DownloadSource = DownloadSource.OFFICIAL,
    /** Parallel file downloads (Zalith: 1–64). */
    val concurrentDownloads: Int = 16,
    val defaultAccountId: String? = null,
    val theme: ThemeSetting = ThemeSetting.DARK,
    val dynamicColor: Boolean = false,
    /** BCP-47 tag, "" = follow system. */
    val language: String = "",
    /** Absolute path of the data root; null = app storage on the internal volume. */
    val storageRoot: String? = null,
    val firstRunDone: Boolean = false,
    /** Days to keep the launcher's own log files (`logs/launcher-*.log`). */
    val launcherLogRetentionDays: Int = 7,
    /** Accent colour key (see ui Accent): green, teal, blue, purple, orange, pink. */
    val accent: String = "green",
    /** Launcher background image, copied into app storage; null = plain background. */
    val backgroundImage: String? = null,
    /** How visible the background image is, 5–100 %. */
    val backgroundOpacity: Int = 35,
    /** Background blur radius in dp, 0–25 (Android 12+). */
    val backgroundBlur: Int = 0,
    /** Hide the status and navigation bars in the launcher (the game is always fullscreen). */
    val launcherFullscreen: Boolean = false,
    /** Library view: sort and grouping names (feature-instances SortBy / GroupBy) and grid or list. */
    val librarySort: String = "LAST_PLAYED",
    val libraryGroup: String = "NONE",
    val libraryGrid: Boolean = true,
    /** First-run device auto-tuning has run (it never overrides settings changed by hand). */
    val autoTuned: Boolean = false,
    /** The platform chosen last in Browse: MODRINTH or CURSEFORGE. (The CurseForge key is not a setting: it must never be in a backup.) */
    val browsePlatform: String = "MODRINTH",
    /** Ids of optional features (see [Feature]) the user turned off. */
    val disabledFeatures: Set<String> = emptySet(),
)
