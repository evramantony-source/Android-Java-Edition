package dev.verdant.core.install.loader

import dev.verdant.core.install.InstallProgress
import dev.verdant.core.install.LenientJson
import dev.verdant.core.install.ProgressListener
import dev.verdant.core.model.LoaderType
import dev.verdant.core.net.Http
import dev.verdant.core.net.HttpException
import dev.verdant.core.net.Mirrors
import dev.verdant.core.paths.LauncherPaths
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.net.URLEncoder

/**
 * Fabric, Quilt and Legacy Fabric: each has a meta service that lists loader builds per game
 * version and serves a ready-made version JSON ("profile") whose libraries come from the
 * loader's own Maven (Zalith fabriclike package).
 */
class FabricLikeProvider(override val type: LoaderType, private val paths: LauncherPaths) : LoaderProvider {
    private val meta = metaOf(type)

    override suspend fun versions(mcVersion: String): List<LoaderVersion> {
        val text = try {
            Http.getString(Mirrors.urlsFor("$meta/versions/loader/${enc(mcVersion)}"))
        } catch (e: Exception) {
            if ((e.cause as? HttpException)?.code == 400 || (e.cause as? HttpException)?.code == 404) return emptyList()
            throw e
        }
        return parseVersions(text)
    }

    override suspend fun install(mcVersion: String, loaderVersion: String, listener: ProgressListener): String = withContext(Dispatchers.IO) {
        listener.onProgress(InstallProgress("Downloading ${type.display} $loaderVersion profile"))
        val text = profile(type, mcVersion, loaderVersion, server = false)
        val profile = LenientJson.parseToJsonElement(text).jsonObject
        val id = profile["id"]?.jsonPrimitive?.content ?: throw LoaderException("${type.display} returned a profile without an id.")
        check(profile["inheritsFrom"]?.jsonPrimitive?.content == mcVersion) { "${type.display} profile is for another Minecraft version." }
        val file = paths.versionJson(id)
        file.parentFile?.mkdirs()
        file.writeText(text)
        id
    }

    companion object {
        private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

        fun metaOf(type: LoaderType): String = when (type) {
            LoaderType.FABRIC -> "https://meta.fabricmc.net/v2"
            LoaderType.QUILT -> "https://meta.quiltmc.org/v3"
            LoaderType.LEGACY_FABRIC -> "https://meta.legacyfabric.net/v2"
            else -> error("$type is not a Fabric-like loader")
        }

        /**
         * The loader's version JSON, for the game or the [server]. The meta services publish it ready-made,
         * but Quilt sometimes lists a build without publishing that file (0.30.2 for 26.4 and 26.4.1,
         * December 2026: 404). It is then put together from the list's own entry for the build, which
         * holds the same libraries and main class.
         */
        suspend fun profile(type: LoaderType, mcVersion: String, loaderVersion: String, server: Boolean): String {
            val base = "${metaOf(type)}/versions/loader/${enc(mcVersion)}"
            try {
                return Http.getString(Mirrors.urlsFor("$base/${enc(loaderVersion)}/${if (server) "server" else "profile"}/json"))
            } catch (e: Exception) {
                if ((e.cause as? HttpException)?.code != 404) throw e
                val entry = LenientJson.parseToJsonElement(Http.getString(Mirrors.urlsFor(base))).jsonArray
                    .firstOrNull { (it as? JsonObject)?.get("loader")?.jsonObject?.get("version")?.jsonPrimitive?.content == loaderVersion }?.jsonObject
                    ?: throw LoaderException("${type.display} $loaderVersion isn't available for Minecraft $mcVersion.", "Pick another ${type.display} version in the instance settings.")
                return buildProfile(type, mcVersion, loaderVersion, entry, server).toString()
            }
        }

        /** The version JSON from a meta list entry ([profile]); the same content the ready-made file has. */
        fun buildProfile(type: LoaderType, mcVersion: String, loaderVersion: String, entry: JsonObject, server: Boolean): JsonObject {
            val side = if (server) "server" else "client"
            val launcherMeta = entry["launcherMeta"]!!.jsonObject
            val libraries = launcherMeta["libraries"]!!.jsonObject
            val main = launcherMeta["mainClass"].let { if (it is JsonObject) it[side] else it }?.jsonPrimitive?.content
                ?: throw LoaderException("${type.display} $loaderVersion has no main class.")
            val own = if (type == LoaderType.QUILT) "https://maven.quiltmc.org/repository/release/" else "https://maven.fabricmc.net/"
            fun maven(key: String) = (entry[key] as? JsonObject)?.get("maven")?.jsonPrimitive?.content
            fun library(name: String, url: String) = buildJsonObject { put("name", name); put("url", url) }
            return buildJsonObject {
                put("id", "${if (type == LoaderType.QUILT) "quilt" else "fabric"}-loader-$loaderVersion-$mcVersion")
                put("inheritsFrom", mcVersion)
                put("type", "release")
                put("mainClass", main)
                putJsonObject("arguments") {
                    put("game", buildJsonArray { })
                    if (!server) put("jvm", buildJsonArray {
                        // What both services put in every profile: it works around a bug in some Java builds.
                        add(JsonPrimitive("-XX:+UnlockDiagnosticVMOptions")); add(JsonPrimitive("-XX:-UseBASE64Intrinsics"))
                        if (type != LoaderType.QUILT) add(JsonPrimitive("-DFabricMcEmu= net.minecraft.client.main.Main "))
                    })
                }
                put("libraries", buildJsonArray {
                    listOf("common", side).forEach { k -> (libraries[k] as? JsonArray)?.forEach { add(it) } }
                    maven("loader")?.let { add(library(it, own)) }
                    maven("hashed")?.let { add(library(it, own)) }
                    // Unobfuscated versions (26.1 and newer) have no intermediary names: Fabric lists 0.0.0.
                    maven("intermediary")?.takeIf { !it.endsWith(":0.0.0") }
                        ?.let { add(library(it, if (type == LoaderType.LEGACY_FABRIC) "https://maven.legacyfabric.net/" else "https://maven.fabricmc.net/")) }
                })
            }
        }

        /**
         * Newest first, by version number: Quilt's list for a game version comes in no particular
         * order (its first finished build is 0.24.0, from 2024). Fabric and Legacy Fabric also mark
         * the build they stand behind as `stable`; Quilt marks nothing, so only betas count as unfinished.
         */
        fun parseVersions(json: String): List<LoaderVersion> =
            LenientJson.parseToJsonElement(json).jsonArray.mapNotNull { e ->
                val loader = (e as? JsonObject)?.get("loader")?.jsonObject ?: return@mapNotNull null
                val v = loader["version"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val beta = isPreRelease(v)
                LoaderVersion(v, stable = loader["stable"]?.jsonPrimitive?.booleanOrNull ?: !beta, beta = beta)
            }.sortedWith(compareByDescending(VersionOrder) { it.version })
    }
}
