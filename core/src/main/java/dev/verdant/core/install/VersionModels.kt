package dev.verdant.core.install

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement

val LenientJson = Json { ignoreUnknownKeys = true; isLenient = true; explicitNulls = false; encodeDefaults = true }

@Serializable
data class VersionManifest(val latest: Latest, val versions: List<Entry>) {
    @Serializable data class Latest(val release: String, val snapshot: String)
    @Serializable
    data class Entry(
        val id: String,
        val type: String,
        val url: String,
        val time: String = "",
        val releaseTime: String = "",
        val sha1: String? = null,
    ) {
        val isRelease get() = type == "release"
        val isSnapshot get() = type == "snapshot"
        val isLegacy get() = type == "old_beta" || type == "old_alpha"
    }

    companion object {
        const val URL = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    }
}

@Serializable
data class VersionJson(
    val id: String,
    val inheritsFrom: String? = null,
    val type: String? = null,
    val mainClass: String? = null,
    val assets: String? = null,
    val assetIndex: AssetIndexRef? = null,
    val downloads: Map<String, DownloadInfo>? = null,
    val libraries: List<Library> = emptyList(),
    val javaVersion: JavaVersionInfo? = null,
    val minecraftArguments: String? = null,
    val arguments: JsonElement? = null,
) {
    @Serializable data class AssetIndexRef(val id: String, val sha1: String? = null, val size: Long = -1, val totalSize: Long = -1, val url: String)
    @Serializable data class DownloadInfo(val sha1: String? = null, val size: Long = -1, val url: String, val path: String? = null)
    @Serializable data class JavaVersionInfo(val component: String? = null, val majorVersion: Int = 8)
    @Serializable
    data class Library(
        val name: String,
        val url: String? = null,
        val downloads: LibraryDownloads? = null,
        val rules: List<Rule>? = null,
        val natives: Map<String, String>? = null,
        val sha1: String? = null,
        val size: Long = -1,
        /** Old Forge JSONs list accepted SHA-1s here instead of [sha1]. */
        val checksums: List<String>? = null,
    )
    @Serializable data class LibraryDownloads(val artifact: DownloadInfo? = null, val classifiers: Map<String, DownloadInfo>? = null)
    @Serializable data class Rule(val action: String, val os: OsRule? = null, val features: Map<String, Boolean>? = null)
    @Serializable data class OsRule(val name: String? = null, val arch: String? = null)
}

@Serializable
data class AssetIndex(
    val objects: Map<String, AssetObject>,
    val virtual: Boolean = false,
    @SerialName("map_to_resources") val mapToResources: Boolean = false,
) {
    @Serializable data class AssetObject(val hash: String, val size: Long)
}
