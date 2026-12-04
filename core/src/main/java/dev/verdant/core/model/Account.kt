package dev.verdant.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class AccountType { OFFLINE, MICROSOFT, AUTHLIB_INJECTOR }

@Serializable
data class Account(
    val id: String,
    val type: AccountType,
    val username: String,
    /** Dashed UUID. */
    val uuid: String,
    val accessToken: String = "0",
    val refreshToken: String? = null,
    val xuid: String? = null,
    /** authlib-injector server root URL (AUTHLIB_INJECTOR only). */
    val authServerUrl: String? = null,
    /** Local skin PNG (OFFLINE only, optional). */
    val skinPath: String? = null,
    val capePath: String? = null,
    val slimModel: Boolean = false,
    val expiresAt: Long = 0,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val isOffline get() = type == AccountType.OFFLINE
}
