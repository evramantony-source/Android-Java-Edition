package dev.verdant.core.settings

/**
 * The optional "Minecraft home" features. Each lives in its own :feature-* module and can be
 * turned off in Settings → Features; none of them is on the launch path, so turning one off (or
 * one failing) never stops the game from starting.
 */
enum class Feature(val id: String) {
    SKINS("skins"),
    SKIN_SEARCH("skin-search"),
    CAPES("capes"),
    RESOURCE_PACKS("resource-packs"),
    WORLDS("worlds"),
    SERVERS("servers"),
    SCREENSHOTS("screenshots"),
    STATS("stats"),
    NEWS("news"),
    WIDGETS("widgets"),
    SEEDS("seeds"),
    QUICK_SETTINGS("quick-settings"),
    CONTROLLER_PRESETS("controller-presets"),
    MOD_PROFILES("mod-profiles"),
    MOD_ADVICE("mod-advice"),
    BACKUP_SYNC("backup-sync"),
    LOCAL_SERVER("local-server");

    companion object {
        fun enabled(settings: LauncherSettings, f: Feature) = f.id !in settings.disabledFeatures
    }
}
