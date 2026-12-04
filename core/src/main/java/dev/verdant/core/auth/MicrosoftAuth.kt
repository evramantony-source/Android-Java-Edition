package dev.verdant.core.auth

import dev.verdant.core.model.Account
import dev.verdant.core.model.AccountType
import dev.verdant.core.net.Http
import dev.verdant.core.net.HttpResult
import dev.verdant.core.net.getJson
import dev.verdant.core.net.postForm
import dev.verdant.core.net.postJson
import kotlinx.coroutines.delay
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Microsoft account sign-in with the OAuth 2.0 device-code flow, then
 * Xbox Live → XSTS → Minecraft services, the same chain the official launcher uses.
 * Every failure becomes a [LoginException] with a plain-language reason and fix.
 */
class MicrosoftAuth(
    private val clientId: String,
    private val endpoints: Endpoints = Endpoints(),
    private val now: () -> Long = System::currentTimeMillis,
) {
    data class Endpoints(
        val oauth: String = "https://login.microsoftonline.com/consumers/oauth2/v2.0",
        val xbl: String = "https://user.auth.xboxlive.com/user/authenticate",
        val xsts: String = "https://xsts.auth.xboxlive.com/xsts/authorize",
        val minecraft: String = "https://api.minecraftservices.com",
    )

    @Serializable
    data class DeviceCode(
        @SerialName("device_code") val deviceCode: String,
        @SerialName("user_code") val userCode: String,
        @SerialName("verification_uri") val verificationUri: String,
        @SerialName("expires_in") val expiresIn: Int,
        val interval: Int = 5,
        val message: String? = null,
    )

    @Serializable
    data class MsToken(
        @SerialName("access_token") val accessToken: String,
        @SerialName("refresh_token") val refreshToken: String? = null,
        @SerialName("expires_in") val expiresIn: Long = 3600,
    )

    data class MinecraftSession(val accessToken: String, val expiresAt: Long, val uuid: String, val name: String, val xuid: String?)

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val scope = "XboxLive.signin offline_access"

    val isConfigured get() = clientId.isNotBlank()

    private fun requireConfigured() {
        if (!isConfigured) throw LoginException(
            "Microsoft sign-in isn't set up in this build.",
            "Use an offline account, or build with the MS_CLIENT_ID secret (see docs/BUILD.md).",
        )
    }

    suspend fun requestDeviceCode(): DeviceCode {
        requireConfigured()
        val r = Http.postForm("${endpoints.oauth}/devicecode", mapOf("client_id" to clientId, "scope" to scope))
        if (!r.ok) throw oauthError(r)
        return json.decodeFromString(DeviceCode.serializer(), r.body)
    }

    /** Polls until the user finishes sign-in in the browser, honouring `interval` and `slow_down`. */
    suspend fun awaitToken(code: DeviceCode): MsToken {
        var interval = code.interval.coerceAtLeast(1) * 1000L
        val deadline = now() + code.expiresIn * 1000L
        while (now() < deadline) {
            delay(interval)
            val r = Http.postForm(
                "${endpoints.oauth}/token",
                mapOf(
                    "grant_type" to "urn:ietf:params:oauth:grant-type:device_code",
                    "client_id" to clientId,
                    "device_code" to code.deviceCode,
                ),
            )
            if (r.ok) return json.decodeFromString(MsToken.serializer(), r.body)
            when (errorCode(r)) {
                "authorization_pending" -> Unit
                "slow_down" -> interval += 5000
                else -> throw oauthError(r)
            }
        }
        throw LoginException("The sign-in code expired.", "Start sign-in again and enter the new code within 15 minutes.")
    }

    suspend fun refreshMsToken(refreshToken: String): MsToken {
        requireConfigured()
        val r = Http.postForm(
            "${endpoints.oauth}/token",
            mapOf("grant_type" to "refresh_token", "client_id" to clientId, "refresh_token" to refreshToken, "scope" to scope),
        )
        if (!r.ok) {
            val e = oauthError(r)
            if (errorCode(r) == "invalid_grant") throw LoginException("Your Microsoft sign-in has expired.", "Remove the account and sign in again.", sessionExpired = true)
            throw e
        }
        return json.decodeFromString(MsToken.serializer(), r.body)
    }

    /** XBL → XSTS → Minecraft access token → profile. */
    suspend fun minecraftSession(msAccessToken: String): MinecraftSession = guarded { session(msAccessToken) }

    private suspend fun session(msAccessToken: String): MinecraftSession {
        val xbl = Http.postJson(endpoints.xbl, buildJsonObject {
            put("Properties", buildJsonObject {
                put("AuthMethod", "RPS"); put("SiteName", "user.auth.xboxlive.com"); put("RpsTicket", "d=$msAccessToken")
            })
            put("RelyingParty", "http://auth.xboxlive.com"); put("TokenType", "JWT")
        }.toString())
        if (!xbl.ok) throw LoginException("Xbox Live sign-in failed (HTTP ${xbl.code}).", "Try again in a few minutes.")
        val xblObj = json.parseToJsonElement(xbl.body).jsonObject
        val xblToken = xblObj["Token"]!!.jsonPrimitive.content
        val uhs = xblObj["DisplayClaims"]!!.jsonObject["xui"]!!.jsonArray[0].jsonObject["uhs"]!!.jsonPrimitive.content

        val xsts = Http.postJson(endpoints.xsts, buildJsonObject {
            put("Properties", buildJsonObject {
                put("SandboxId", "RETAIL")
                put("UserTokens", buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive(xblToken)) })
            })
            put("RelyingParty", "rp://api.minecraftservices.com/"); put("TokenType", "JWT")
        }.toString())
        if (!xsts.ok) throw xstsError(xsts)
        val xstsObj = json.parseToJsonElement(xsts.body).jsonObject
        val xstsToken = xstsObj["Token"]!!.jsonPrimitive.content
        val xuid = runCatching {
            xstsObj["DisplayClaims"]!!.jsonObject["xui"]!!.jsonArray[0].jsonObject["xid"]?.jsonPrimitive?.content
        }.getOrNull()

        val mc = Http.postJson("${endpoints.minecraft}/authentication/login_with_xbox", buildJsonObject {
            put("identityToken", "XBL3.0 x=$uhs;$xstsToken")
        }.toString())
        if (!mc.ok) throw when (mc.code) {
            403 -> LoginException(
                "Minecraft refused this app's sign-in (the client ID isn't approved for Minecraft yet).",
                "Microsoft must approve the Azure app first (docs/BUILD.md). Offline accounts still work.",
            )
            else -> LoginException("Minecraft services sign-in failed (HTTP ${mc.code}).", "Try again in a few minutes.")
        }
        val mcObj = json.parseToJsonElement(mc.body).jsonObject
        val mcToken = mcObj["access_token"]!!.jsonPrimitive.content
        val expiresIn = mcObj["expires_in"]?.jsonPrimitive?.longOrNull ?: 86_400

        val profile = Http.getJson("${endpoints.minecraft}/minecraft/profile", mapOf("Authorization" to "Bearer $mcToken"))
        if (profile.code == 404) throw LoginException(
            "This Microsoft account doesn't own Minecraft: Java Edition, or hasn't created a profile yet.",
            "Buy the game (or pick a name at minecraft.net), or use an offline account.",
        )
        if (!profile.ok) throw LoginException("Couldn't read your Minecraft profile (HTTP ${profile.code}).", "Try again in a few minutes.")
        val p = json.parseToJsonElement(profile.body).jsonObject
        return MinecraftSession(
            accessToken = mcToken,
            expiresAt = now() + expiresIn * 1000,
            uuid = dashed(p["id"]!!.jsonPrimitive.content),
            name = p["name"]!!.jsonPrimitive.content,
            xuid = xuid,
        )
    }

    /** Full sign-in. [onCode] is called once with the code to show the user. */
    suspend fun login(onCode: suspend (DeviceCode) -> Unit): Account {
        val code = requestDeviceCode()
        onCode(code)
        val ms = awaitToken(code)
        return toAccount(minecraftSession(ms.accessToken), ms.refreshToken)
    }

    /** Fresh Minecraft token for a stored account (uses the stored refresh token). */
    suspend fun refresh(account: Account): Account {
        val rt = account.refreshToken ?: throw LoginException("This account has no saved sign-in.", "Remove it and sign in again.", sessionExpired = true)
        val ms = refreshMsToken(rt)
        val session = minecraftSession(ms.accessToken)
        return account.copy(
            username = session.name,
            uuid = session.uuid,
            accessToken = session.accessToken,
            refreshToken = ms.refreshToken ?: rt,
            xuid = session.xuid ?: account.xuid,
            expiresAt = session.expiresAt,
        )
    }

    private fun toAccount(s: MinecraftSession, refreshToken: String?) = Account(
        id = "msa-${s.uuid}",
        type = AccountType.MICROSOFT,
        username = s.name,
        uuid = s.uuid,
        accessToken = s.accessToken,
        refreshToken = refreshToken,
        xuid = s.xuid,
        expiresAt = s.expiresAt,
    )

    /** Malformed answers become a [LoginException] instead of a crash. */
    private inline fun <T> guarded(block: () -> T): T = try {
        block()
    } catch (e: LoginException) {
        throw e
    } catch (e: dev.verdant.core.net.NetworkException) {
        throw e
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        throw LoginException("Microsoft sent an answer this launcher doesn't understand.", "Try again; if it keeps happening, share the launcher log.", cause = e)
    }

    private fun errorCode(r: HttpResult): String? =
        runCatching { json.parseToJsonElement(r.body).jsonObject["error"]?.jsonPrimitive?.content }.getOrNull()

    private fun oauthError(r: HttpResult): LoginException = when (errorCode(r)) {
        "authorization_declined" -> LoginException("Sign-in was cancelled in the browser.", "Start sign-in again if you want to add the account.")
        "expired_token" -> LoginException("The sign-in code expired.", "Start sign-in again and enter the new code within 15 minutes.")
        "invalid_client", "unauthorized_client" -> LoginException(
            "Microsoft rejected this app's client ID.",
            "Check the MS_CLIENT_ID secret and that \"Allow public client flows\" is on in Azure (docs/BUILD.md).",
        )
        else -> LoginException("Microsoft sign-in failed: ${errorCode(r) ?: "HTTP ${r.code}"}.", "Try again in a few minutes.")
    }

    private fun xstsError(r: HttpResult): LoginException {
        val xerr = runCatching { json.parseToJsonElement(r.body).jsonObject["XErr"]?.jsonPrimitive?.longOrNull }.getOrNull()
        return when (xerr) {
            2148916233 -> LoginException("This Microsoft account has no Xbox profile.", "Sign in once at xbox.com or minecraft.net to create one, then try again.")
            2148916235 -> LoginException("Xbox Live isn't available in your country or region.", "Use an offline account.")
            2148916236, 2148916237 -> LoginException("This account needs adult verification (South Korea).", "Complete verification on xbox.com, then try again.")
            2148916238 -> LoginException("This is a child account.", "An adult must add it to a Microsoft family group (account.microsoft.com/family).")
            2148916227 -> LoginException("This Xbox account is banned.", null)
            2148916229 -> LoginException("Parental controls block online play for this account.", "An adult can change this at account.microsoft.com/family.")
            else -> LoginException("Xbox sign-in was refused (${xerr ?: "HTTP ${r.code}"}).", "Try again in a few minutes.")
        }
    }

    companion object {
        fun dashed(id: String): String = if (id.contains('-') || id.length != 32) id else
            "${id.substring(0, 8)}-${id.substring(8, 12)}-${id.substring(12, 16)}-${id.substring(16, 20)}-${id.substring(20)}"
    }
}
