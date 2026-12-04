package dev.verdant.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OfflineAccountsTest {
    @Test fun acceptsValidNames() {
        listOf("abc", "Steve", "Player_123", "a".repeat(16), "___").forEach { assertTrue(it, OfflineAccounts.isValidName(it)) }
    }

    @Test fun rejectsInvalidNames() {
        listOf("", "ab", "a".repeat(17), "has space", "dash-name", "émile", "name!", "名字abc").forEach {
            assertFalse(it, OfflineAccounts.isValidName(it))
        }
    }

    /** Expected values computed independently (md5("OfflinePlayer:<name>") with v3 bits), matching vanilla servers. */
    @Test fun uuidMatchesVanillaOfflineMode() {
        assertEquals("b50ad385-829d-3141-a216-7e7d7539ba7f", OfflineAccounts.uuidFor("Notch").toString())
        assertEquals("5627dd98-e6be-3c21-b8a8-e92344183641", OfflineAccounts.uuidFor("Steve").toString())
        assertEquals(3, OfflineAccounts.uuidFor("Player_123").version())
    }

    @Test fun createBuildsOfflineAccount() {
        val a = OfflineAccounts.create("Steve")
        assertTrue(a.isOffline)
        assertEquals(AccountType.OFFLINE, a.type)
        assertEquals("Steve", a.username)
        assertEquals("5627dd98e6be3c21b8a8e92344183641", a.uuid.replace("-", ""))
    }
}
