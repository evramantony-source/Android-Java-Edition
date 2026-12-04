package dev.verdant.core.auth

/**
 * A sign-in problem the user can act on. [message] says what happened in plain words,
 * [fix] says what to do. [sessionExpired] means the stored session can't be renewed: sign in again.
 */
class LoginException(
    message: String,
    val fix: String?,
    val sessionExpired: Boolean = false,
    cause: Throwable? = null,
) : Exception(message, cause)
