package dev.verdant.core.net

/**
 * Download sources. OFFICIAL uses only Mojang/Microsoft hosts (alternate official hosts are
 * used as fallback). BMCLAPI is an opt-in mirror (Zalith parity); every file is still
 * verified against the SHA-1 published in Mojang's own manifests.
 */
@kotlinx.serialization.Serializable
enum class DownloadSource { OFFICIAL, OFFICIAL_THEN_BMCLAPI, BMCLAPI_THEN_OFFICIAL }

object Mirrors {
    @Volatile var source: DownloadSource = DownloadSource.OFFICIAL

    private val officialAlternates = listOf(
        "https://piston-meta.mojang.com/" to "https://launchermeta.mojang.com/",
        "https://launchermeta.mojang.com/" to "https://piston-meta.mojang.com/",
        "https://piston-data.mojang.com/" to "https://launcher.mojang.com/",
        "https://launcher.mojang.com/" to "https://piston-data.mojang.com/",
    )

    private val bmcl = listOf(
        "https://piston-meta.mojang.com/" to "https://bmclapi2.bangbang93.com/",
        "https://launchermeta.mojang.com/" to "https://bmclapi2.bangbang93.com/",
        "https://piston-data.mojang.com/" to "https://bmclapi2.bangbang93.com/",
        "https://launcher.mojang.com/" to "https://bmclapi2.bangbang93.com/",
        "https://resources.download.minecraft.net/" to "https://bmclapi2.bangbang93.com/assets/",
        "https://libraries.minecraft.net/" to "https://bmclapi2.bangbang93.com/maven/",
        "https://maven.minecraftforge.net/" to "https://bmclapi2.bangbang93.com/maven/",
        "https://maven.neoforged.net/releases/" to "https://bmclapi2.bangbang93.com/maven/",
        "https://maven.fabricmc.net/" to "https://bmclapi2.bangbang93.com/maven/",
        "https://meta.fabricmc.net/" to "https://bmclapi2.bangbang93.com/fabric-meta/",
        // MCIM mirror of Modrinth (no API key is involved, so nothing secret leaves the app).
        "https://api.modrinth.com/" to "https://mod.mcimirror.top/modrinth/",
        "https://cdn.modrinth.com/" to "https://mod.mcimirror.top/",
    )

    private fun map(url: String, table: List<Pair<String, String>>): String? =
        table.firstOrNull { url.startsWith(it.first) }?.let { it.second + url.removePrefix(it.first) }

    fun urlsFor(url: String, source: DownloadSource = this.source): List<String> {
        val official = listOfNotNull(url, map(url, officialAlternates))
        val mirror = listOfNotNull(map(url, bmcl))
        return when (source) {
            DownloadSource.OFFICIAL -> official
            DownloadSource.OFFICIAL_THEN_BMCLAPI -> official + mirror
            DownloadSource.BMCLAPI_THEN_OFFICIAL -> mirror + official
        }.distinct()
    }
}
