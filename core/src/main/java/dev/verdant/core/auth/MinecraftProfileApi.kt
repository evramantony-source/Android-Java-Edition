package dev.verdant.core.auth

import dev.verdant.core.install.LenientJson
import dev.verdant.core.net.Http
import dev.verdant.core.net.HttpResult
import dev.verdant.core.net.call
import dev.verdant.core.net.getJson
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The Minecraft profile of a Microsoft account: its skins and capes, through Mojang's official
 * services API (as Zalith's wardrobe does). Every call needs the account's Minecraft access token.
 */
class MinecraftProfileApi(private val base: String = "https://api.minecraftservices.com") {
    @Serializable
    data class Skin(val id: String = "", val state: String = "", val url: String = "", val variant: String = "CLASSIC", val alias: String? = null) {
        val active get() = state == "ACTIVE"
        val slim get() = variant.equals("SLIM", ignoreCase = true)
    }

    @Serializable
    data class Cape(val id: String = "", val state: String = "", val url: String = "", val alias: String = "") {
        val active get() = state == "ACTIVE"
    }

    @Serializable
    data class Profile(val id: String = "", val name: String = "", val skins: List<Skin> = emptyList(), val capes: List<Cape> = emptyList()) {
        val activeSkin get() = skins.firstOrNull { it.active }
        val activeCape get() = capes.firstOrNull { it.active }
    }

    suspend fun profile(token: String): Profile =
        parse(Http.getJson("$base/minecraft/profile", auth(token)), "load your profile")

    /** Uploads a 64×64 or 64×32 PNG as the account's skin. */
    suspend fun uploadSkin(token: String, png: ByteArray, slim: Boolean): Profile {
        val body = MultipartBody.Builder().setType(MultipartBody.FORM)
            .addFormDataPart("variant", if (slim) "slim" else "classic")
            .addFormDataPart("file", "skin.png", png.toRequestBody("image/png".toMediaType()))
            .build()
        return parse(Http.call("POST", "$base/minecraft/profile/skins", body, auth(token) + ("Accept" to "application/json")), "upload the skin")
    }

    /** Shows the cape [capeId], or hides the cape when null. */
    suspend fun setCape(token: String, capeId: String?): Profile {
        require(capeId == null || isValidCapeId(capeId)) { "Bad cape id" }
        val r = if (capeId == null) Http.call("DELETE", "$base/minecraft/profile/capes/active", null, auth(token) + ("Accept" to "application/json"))
        else Http.call(
            "PUT", "$base/minecraft/profile/capes/active",
            """{"capeId":"$capeId"}""".toRequestBody("application/json; charset=utf-8".toMediaType()),
            auth(token) + ("Accept" to "application/json"),
        )
        return parse(r, if (capeId == null) "hide the cape" else "change the cape")
    }

    private fun auth(token: String) = mapOf("Authorization" to "Bearer $token")

    private fun parse(r: HttpResult, action: String): Profile {
        if (r.ok) return LenientJson.decodeFromString(Profile.serializer(), r.body)
        throw when (r.code) {
            401 -> LoginException("Minecraft didn't accept this account's sign-in, so it couldn't $action.", "Remove the account and sign in again.", sessionExpired = true)
            400 -> LoginException("Minecraft refused to $action: ${errorMessage(r) ?: "the request was invalid"}.", "Check the skin is a 64×64 or 64×32 PNG and try again.")
            404 -> LoginException("This account doesn't own Minecraft: Java Edition, so it has no profile.", null)
            429 -> LoginException("Minecraft is limiting skin and cape changes right now.", "Wait a minute and try again.")
            else -> LoginException("Couldn't $action (HTTP ${r.code}).", "Try again later.")
        }
    }

    private fun errorMessage(r: HttpResult): String? =
        Regex("\"errorMessage\"\\s*:\\s*\"([^\"]+)\"").find(r.body)?.groupValues?.get(1)

    companion object {
        /** Cape ids are UUIDs; anything else is refused before it reaches the request body. */
        fun isValidCapeId(id: String) = Regex("^[0-9a-fA-F-]{32,36}$").matches(id)
    }
}
