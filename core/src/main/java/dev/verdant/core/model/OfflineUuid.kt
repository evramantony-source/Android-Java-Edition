package dev.verdant.core.model

import java.nio.charset.StandardCharsets
import java.util.UUID

object OfflineAccounts {
    private val NAME = Regex("^[A-Za-z0-9_]{3,16}$")

    /** Minecraft's rule for offline names: 3–16 chars of A–Z, a–z, 0–9 and underscore. */
    fun isValidName(name: String): Boolean = NAME.matches(name)

    /** Same algorithm as the vanilla server: UUID v3 of "OfflinePlayer:<name>". */
    fun uuidFor(name: String): UUID =
        UUID.nameUUIDFromBytes("OfflinePlayer:$name".toByteArray(StandardCharsets.UTF_8))

    fun create(name: String, skinPath: String? = null, slim: Boolean = false): Account {
        require(isValidName(name)) { "Invalid offline username: $name" }
        val uuid = uuidFor(name).toString()
        return Account(
            id = "offline-$uuid",
            type = AccountType.OFFLINE,
            username = name,
            uuid = uuid,
            accessToken = "0",
            skinPath = skinPath,
            slimModel = slim,
        )
    }
}
