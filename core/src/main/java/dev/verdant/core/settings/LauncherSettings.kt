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
    val launcherLogRetentionDays: Int = 7,
)
