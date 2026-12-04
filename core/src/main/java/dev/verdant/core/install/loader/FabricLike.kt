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
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.URLEncoder

/**
 * Fabric, Quilt and Legacy Fabric: each has a meta service that lists loader builds per game
 * version and serves a ready-made version JSON ("profile") whose libraries come from the
 * loader's own Maven (Zalith fabriclike package).
 */
class FabricLikeProvider(override val type: LoaderType, private val paths: LauncherPaths) : LoaderProvider {
    private val meta = when (type) {
        LoaderType.FABRIC -> "https://meta.fabricmc.net/v2"
        LoaderType.QUILT -> "https://meta.quiltmc.org/v3"
        LoaderType.LEGACY_FABRIC -> "https://meta.legacyfabric.net/v2"
        else -> error("$type is not a Fabric-like loader")
    }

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
        val text = Http.getString(Mirrors.urlsFor("$meta/versions/loader/${enc(mcVersion)}/${enc(loaderVersion)}/profile/json"))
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

        /**
         * Fabric and Legacy Fabric mark builds `stable`; Quilt doesn't, so its pre-releases are
         * told apart by "beta"/"pre"/"rc" in the version.
         */
        fun parseVersions(json: String): List<LoaderVersion> {
            val list = LenientJson.parseToJsonElement(json).jsonArray.mapNotNull { e ->
                val loader = (e as? JsonObject)?.get("loader")?.jsonObject ?: return@mapNotNull null
                val v = loader["version"]?.jsonPrimitive?.content ?: return@mapNotNull null
                val stable = loader["stable"]?.jsonPrimitive?.booleanOrNull
                    ?: !Regex("(?i)(beta|alpha|pre|rc)").containsMatchIn(v)
                LoaderVersion(v, stable)
            }
            val best = list.firstOrNull { it.stable }?.version ?: list.firstOrNull()?.version
            return list.map { if (it.version == best) it.copy(recommended = true) else it }
        }
    }
}
