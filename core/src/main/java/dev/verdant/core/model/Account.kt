package dev.verdant.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class AccountType(val display: String) {
    OFFLINE("Offline"), MICROSOFT("Microsoft"), AUTHLIB_INJECTOR("authlib-injector")
}

@Serializable
data class Account(
    val id: String,
    val type: AccountType,
    val username: String,
    /** Dashed UUID. */
    val uuid: String,
    val accessToken: String = "0",
    /** Microsoft: OAuth refresh token. */
    val refreshToken: String? = null,
    /** authlib-injector: Yggdrasil client token bound to [accessToken]. */
    val clientToken: String? = null,
    val xuid: String? = null,
    /** authlib-injector API root URL, ending with "/" (AUTHLIB_INJECTOR only). */
    val authServerUrl: String? = null,
    val authServerName: String? = null,
    /** Local skin PNG (OFFLINE only, optional). */
    val skinPath: String? = null,
    val capePath: String? = null,
    val slimModel: Boolean = false,
    /** Epoch ms when [accessToken] stops working (MICROSOFT); 0 = unknown. */
    val expiresAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val isOffline get() = type == AccountType.OFFLINE

    /** True when the token can't be decrypted any more (for example after a device restore): sign in again. */
    val needsRelogin get() = type != AccountType.OFFLINE && accessToken.isEmpty()
}
