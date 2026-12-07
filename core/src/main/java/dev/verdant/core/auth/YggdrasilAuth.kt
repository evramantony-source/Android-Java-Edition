package dev.verdant.core.auth

import dev.verdant.core.net.call
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.MediaType.Companion.toMediaType
import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.net.Http
import dev.verdant.core.net.HttpResult
import dev.verdant.core.net.getJson
import dev.verdant.core.net.postJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.net.URI
import java.util.UUID

/**
 * Third-party Yggdrasil servers used through authlib-injector (LittleSkin, Blessing Skin, …).
 * Follows the authlib-injector spec: API Location Indication (ALI) header, then
 * authserver/authenticate | refresh | validate.
 */
class YggdrasilAuth {
    data class Server(val apiRoot: String, val name: String)

    @Serializable
    data class Profile(val id: String, val name: String)

    /** Sign-in needs the user to pick one of several characters. */
    class ProfileChoice(val profiles: List<Profile>)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Resolves a user-typed address ("littleskin.cn") to the API root and the server's display name.
     * A 32-digit hex ID is a nide8auth (统一通行证) server ID, which the game reaches through nide8auth.
     */
    suspend fun resolve(input: String): Server {
        val trimmed = input.trim()
        var url = when {
            NIDE8_ID.matches(trimmed) -> "$NIDE8_ROOT$trimmed/"
            trimmed.startsWith("http://") || trimmed.startsWith("https://") -> trimmed
            else -> "https://$trimmed"
        }
        if (!url.endsWith("/")) url += "/"
        val first = Http.getJson(url)
        val ali = first.headers["X-Authlib-Injector-API-Location"]
        var meta = first
        if (ali != null) {
            val target = URI(url).resolve(ali).toString().let { if (it.endsWith("/")) it else "$it/" }
            if (target != url) { url = target; meta = Http.getJson(url) }
        }
        if (!meta.ok) throw LoginException("$input isn't answering as an authentication server (HTTP ${meta.code}).", "Check the address, for example littleskin.cn/api/yggdrasil.")
        val obj = runCatching { json.parseToJsonElement(meta.body).jsonObject }.getOrNull()
            ?: throw LoginException("$input isn't an authlib-injector server.", "Check the address with the server's website.")
        val name = obj["meta"]?.jsonObject?.get("serverName")?.jsonPrimitive?.contentOrNull ?: URI(url).host
        return Server(url, name)
    }

    /**
     * Signs in. If the account has several characters and the server didn't pick one,
     * [choose] is asked; returning null cancels.
     */
    suspend fun login(server: Server, username: String, password: String, choose: suspend (ProfileChoice) -> Profile?): Account {
        val clientToken = UUID.randomUUID().toString().replace("-", "")
        val r = Http.postJson("${server.apiRoot}authserver/authenticate", buildJsonObject {
            put("agent", buildJsonObject { put("name", "Minecraft"); put("version", 1) })
            put("username", username); put("password", password)
            put("clientToken", clientToken); put("requestUser", true)
        }.toString())
        if (!r.ok) throw apiError(r, server)
        val obj = json.parseToJsonElement(r.body).jsonObject
        var accessToken = obj["accessToken"]!!.jsonPrimitive.content
        val available = obj["availableProfiles"]?.let { json.decodeFromJsonElement(kotlinx.serialization.builtins.ListSerializer(Profile.serializer()), it) }.orEmpty()
        var selected = obj["selectedProfile"]?.let { json.decodeFromJsonElement(Profile.serializer(), it) }
        if (selected == null) {
            if (available.isEmpty()) throw LoginException("This ${server.name} account has no Minecraft character.", "Create a character on the server's website first.")
            val pick = if (available.size == 1) available[0] else choose(ProfileChoice(available)) ?: throw LoginException("Sign-in cancelled.", null)
            val bound = refreshRaw(server.apiRoot, accessToken, clientToken, pick)
            accessToken = bound.first; selected = bound.second ?: pick
        }
        return Account(
            id = "ygg-${server.apiRoot.hashCode().toUInt().toString(16)}-${selected.id}",
            type = AccountType.AUTHLIB_INJECTOR,
            username = selected.name,
            uuid = MicrosoftAuth.dashed(selected.id),
            accessToken = accessToken,
            clientToken = clientToken,
            authServerUrl = server.apiRoot,
            authServerName = server.name,
        )
    }

    /** True when the stored token is still accepted by the server. */
    suspend fun validate(account: Account): Boolean {
        val r = Http.postJson("${account.authServerUrl}authserver/validate", buildJsonObject {
            put("accessToken", account.accessToken); account.clientToken?.let { put("clientToken", it) }
        }.toString())
        return r.code == 204 || r.ok
    }

    suspend fun refresh(account: Account): Account {
        val (token, profile) = refreshRaw(account.authServerUrl!!, account.accessToken, account.clientToken, null)
        return account.copy(accessToken = token, username = profile?.name ?: account.username)
    }

    private suspend fun refreshRaw(apiRoot: String, accessToken: String, clientToken: String?, select: Profile?): Pair<String, Profile?> {
        val r = Http.postJson("${apiRoot}authserver/refresh", buildJsonObject {
            put("accessToken", accessToken)
            clientToken?.let { put("clientToken", it) }
            select?.let { p -> put("selectedProfile", buildJsonObject { put("id", p.id); put("name", p.name) }) }
        }.toString())
        if (!r.ok) {
            if (r.code == 403) throw LoginException("Your sign-in on this server has expired.", "Remove the account and sign in again.", sessionExpired = true)
            throw apiError(r, null)
        }
        val obj = json.parseToJsonElement(r.body).jsonObject
        return obj["accessToken"]!!.jsonPrimitive.content to obj["selectedProfile"]?.let { json.decodeFromJsonElement(Profile.serializer(), it) }
    }

    /**
     * Uploads a skin or cape ([type] "skin" or "cape") through the authlib-injector texture API
     * (PUT {api}/api/user/profile/{uuid}/{type}). Not every server allows uploads from launchers;
     * those that don't are reported plainly.
     */
    suspend fun uploadTexture(account: Account, type: String, png: ByteArray, slim: Boolean) {
        require(type == "skin" || type == "cape")
        val body = okhttp3.MultipartBody.Builder().setType(okhttp3.MultipartBody.FORM)
            .apply { if (type == "skin") addFormDataPart("model", if (slim) "slim" else "") }
            .addFormDataPart("file", "$type.png", png.toRequestBody("image/png".toMediaType()))
            .build()
        textureResult(Http.call("PUT", textureUrl(account, type), body, mapOf("Authorization" to "Bearer ${account.accessToken}")), account, type)
    }

    /** Removes the account's skin or cape on its server. */
    suspend fun clearTexture(account: Account, type: String) {
        require(type == "skin" || type == "cape")
        textureResult(Http.call("DELETE", textureUrl(account, type), null, mapOf("Authorization" to "Bearer ${account.accessToken}")), account, type)
    }

    private fun textureUrl(account: Account, type: String) = "${account.authServerUrl}api/user/profile/${account.uuid.replace("-", "")}/$type"

    private fun textureResult(r: HttpResult, account: Account, type: String) {
        if (r.ok || r.code == 204) return
        val where = account.authServerName ?: "This server"
        throw when (r.code) {
            401 -> LoginException("$where didn't accept this account's sign-in.", "Remove the account and sign in again.", sessionExpired = true)
            403, 404, 405, 501 -> LoginException("$where doesn't let launchers change the $type.", "Change it on the server's website instead.")
            400 -> LoginException("$where refused the $type: ${runCatching { json.parseToJsonElement(r.body).jsonObject["errorMessage"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: "the image was rejected"}.", "Check the image size and try again.")
            else -> LoginException("Couldn't change the $type on $where (HTTP ${r.code}).", "Try again later.")
        }
    }

    companion object {
        const val NIDE8_ROOT = "https://auth.mc-user.com:233/"
        private val NIDE8_ID = Regex("^[0-9a-fA-F]{32}$")

        fun isNide8(apiRoot: String?) = apiRoot?.startsWith(NIDE8_ROOT) == true
    }

    private fun apiError(r: HttpResult, server: Server?): LoginException {
        val obj: JsonObject? = runCatching { json.parseToJsonElement(r.body).jsonObject }.getOrNull()
        val msg = obj?.get("errorMessage")?.jsonPrimitive?.contentOrNull
        val where = server?.name ?: "The server"
        return when {
            r.code == 403 || obj?.get("error")?.jsonPrimitive?.contentOrNull == "ForbiddenOperationException" ->
                LoginException(msg ?: "Wrong email/username or password.", "Check your details on $where's website.")
            else -> LoginException("$where returned an error: ${msg ?: "HTTP ${r.code}"}.", "Try again later.")
        }
    }
}
