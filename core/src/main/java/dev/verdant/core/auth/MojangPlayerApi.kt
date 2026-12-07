package dev.verdant.core.auth

import dev.verdant.core.net.Http
import dev.verdant.core.net.getJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64

/**
 * Looks up any Java Edition player through Mojang's official public APIs: name → UUID
 * (api.mojang.com), then UUID → current skin and cape (sessionserver.mojang.com). No sign-in.
 * Mojang removed name history in 2022, so there is none to show.
 */
class MojangPlayerApi(
    private val api: String = "https://api.mojang.com",
    private val session: String = "https://sessionserver.mojang.com",
) {
    @Serializable
    data class Player(val id: String, val name: String, val skinUrl: String?, val slim: Boolean, val capeUrl: String?) {
        /** Dashed UUID. */
        val uuid get() = if (id.length == 32) "${id.substring(0, 8)}-${id.substring(8, 12)}-${id.substring(12, 16)}-${id.substring(16, 20)}-${id.substring(20)}" else id
    }

    class LookupException(message: String) : Exception(message)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** Finds a player by name or UUID; null when no such player exists. */
    suspend fun lookup(nameOrUuid: String): Player? {
        val q = nameOrUuid.trim()
        val id = when {
            UUID.matches(q) -> q.replace("-", "").lowercase()
            NAME.matches(q) -> {
                val r = Http.getJson("$api/users/profiles/minecraft/$q")
                when {
                    r.code == 204 || r.code == 404 -> return null
                    r.code == 429 -> throw LookupException("Mojang is limiting lookups right now. Wait a minute and try again.")
                    !r.ok -> throw LookupException("Mojang's player lookup answered HTTP ${r.code}. Try again later.")
                }
                json.parseToJsonElement(r.body).jsonObject["id"]?.jsonPrimitive?.content ?: return null
            }
            else -> throw LookupException("Player names are 3–16 letters, digits or underscores.")
        }
        val r = Http.getJson("$session/session/minecraft/profile/$id?unsigned=true")
        if (r.code == 204 || r.code == 404) return null
        if (r.code == 429) throw LookupException("Mojang is limiting lookups right now. Wait a minute and try again.")
        if (!r.ok) throw LookupException("Mojang's profile service answered HTTP ${r.code}. Try again later.")
        return parseProfile(json.parseToJsonElement(r.body).jsonObject)
    }

    /** Downloads a skin or cape PNG. Only Mojang's texture host is allowed. */
    suspend fun texture(url: String): ByteArray {
        val u = url.replaceFirst("http://", "https://")
        require(TEXTURE_HOST.matches(u)) { "Not a Minecraft texture URL" }
        return Http.getBytes(u, maxBytes = 1L shl 20)
    }

    internal fun parseProfile(obj: JsonObject): Player {
        val id = obj["id"]!!.jsonPrimitive.content
        val name = obj["name"]!!.jsonPrimitive.content
        val value = obj["properties"]?.jsonArray?.firstOrNull { it.jsonObject["name"]?.jsonPrimitive?.content == "textures" }
            ?.jsonObject?.get("value")?.jsonPrimitive?.content
        val textures = value?.let { json.parseToJsonElement(String(Base64.getDecoder().decode(it))).jsonObject["textures"]?.jsonObject }
        val skin = textures?.get("SKIN")?.jsonObject
        val slim = skin?.get("metadata")?.jsonObject?.get("model")?.jsonPrimitive?.content == "slim"
        return Player(id, name, skin?.get("url")?.jsonPrimitive?.content, slim, textures?.get("CAPE")?.jsonObject?.get("url")?.jsonPrimitive?.content)
    }

    companion object {
        val NAME = Regex("^[A-Za-z0-9_]{3,16}$")
        val UUID = Regex("^[0-9a-fA-F]{8}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{4}-?[0-9a-fA-F]{12}$")
        private val TEXTURE_HOST = Regex("^https://textures\\.minecraft\\.net/texture/[0-9a-fA-F]+$")
    }
}
