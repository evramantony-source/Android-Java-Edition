package dev.verdant.core.install

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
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
    /** Entries in a format this launcher can't read are skipped with a warning (TolerantList). */
    @Serializable(with = LibraryListSerializer::class)
    val libraries: List<Library> = emptyList(),
    val javaVersion: JavaVersionInfo? = null,
    val minecraftArguments: String? = null,
    val arguments: JsonElement? = null,
) {
    @Serializable data class AssetIndexRef(val id: String, val sha1: String? = null, val size: Long = -1, val totalSize: Long = -1, val url: String)
    @Serializable data class DownloadInfo(val sha1: String? = null, val size: Long = -1, val url: String = "", val path: String? = null)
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
    /** [features] is kept raw: any rule that names features is skipped (Libraries.rulesAllow), whatever their values. */
    @Serializable data class Rule(val action: String = "allow", val os: OsRule? = null, val features: JsonElement? = null)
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

/**
 * Decodes a JSON list one element at a time and leaves out elements that don't fit [element],
 * logging a warning, so one entry in a new format doesn't make a whole version unreadable.
 */
open class TolerantListSerializer<T>(private val element: KSerializer<T>) : KSerializer<List<T>> {
    private val list = ListSerializer(element)
    override val descriptor: SerialDescriptor = list.descriptor
    override fun serialize(encoder: Encoder, value: List<T>) = list.serialize(encoder, value)
    override fun deserialize(decoder: Decoder): List<T> {
        val json = decoder as? JsonDecoder ?: return list.deserialize(decoder)
        val array = json.decodeJsonElement() as? JsonArray ?: return emptyList()
        return array.mapNotNull { e ->
            runCatching { json.json.decodeFromJsonElement(element, e) }
                .onFailure { ParseWarnings.report("Skipped an entry this launcher can't read: ${e.toString().take(200)} (${it.message?.take(120)})") }
                .getOrNull()
        }
    }
}

object LibraryListSerializer : TolerantListSerializer<VersionJson.Library>(VersionJson.Library.serializer())

/** Where tolerant parsing reports what it skipped (the launcher log listens). */
object ParseWarnings {
    @Volatile var listener: (String) -> Unit = {}
    fun report(message: String) { runCatching { listener(message) } }
}
