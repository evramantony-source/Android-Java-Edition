package dev.verdant.core.auth

import dev.verdant.core.model.AccountType
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class YggdrasilAuthTest {
    private lateinit var server: MockWebServer
    private val auth = YggdrasilAuth()

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() = server.close()

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    @Test fun resolveFollowsApiLocationHeader() = runTest {
        server.enqueue(MockResponse.Builder().code(200).addHeader("X-Authlib-Injector-API-Location", "/api/yggdrasil/").body("<html/>").build())
        server.enqueue(json(200, """{"meta":{"serverName":"Test Skin"},"skinDomains":[]}"""))
        val s = auth.resolve(server.url("/").toString())
        assertEquals(server.url("/api/yggdrasil/").toString(), s.apiRoot)
        assertEquals("Test Skin", s.name)
    }

    @Test fun resolveAddsTrailingSlash() = runTest {
        server.enqueue(json(200, """{"meta":{"serverName":"Plain"}}"""))
        val s = auth.resolve(server.url("/api/yggdrasil").toString())
        assertTrue(s.apiRoot.endsWith("/api/yggdrasil/"))
    }

    @Test fun nide8ServerIdIsRecognised() {
        assertTrue(YggdrasilAuth.isNide8("https://auth.mc-user.com:233/00000000000000000000000000000abc/"))
        assertFalse(YggdrasilAuth.isNide8(server.url("/").toString()))
    }

    @Test fun loginWithSeveralCharactersAsksAndBinds() = runTest {
        val root = server.url("/y/").toString()
        server.enqueue(json(200, """{"accessToken":"t1","clientToken":"c","availableProfiles":[
            {"id":"11111111111111111111111111111111","name":"First"},
            {"id":"22222222222222222222222222222222","name":"Second"}]}"""))
        server.enqueue(json(200, """{"accessToken":"t2","clientToken":"c","selectedProfile":{"id":"22222222222222222222222222222222","name":"Second"}}"""))
        var offered = 0
        val acc = auth.login(YggdrasilAuth.Server(root, "Test"), "me@example.com", "pw") { choice ->
            offered = choice.profiles.size; choice.profiles[1]
        }
        assertEquals(2, offered)
        assertEquals(AccountType.AUTHLIB_INJECTOR, acc.type)
        assertEquals("Second", acc.username)
        assertEquals("22222222-2222-2222-2222-222222222222", acc.uuid)
        assertEquals("t2", acc.accessToken)
        assertEquals(root, acc.authServerUrl)
        assertTrue(acc.id.startsWith("ygg-"))
        server.takeRequest()
        val bind = server.takeRequest()
        assertEquals("/y/authserver/refresh", bind.url.encodedPath)
        assertTrue(bind.body!!.utf8().contains("\"selectedProfile\":{\"id\":\"22222222222222222222222222222222\""))
    }

    @Test fun cancellingTheChoiceCancelsSignIn() = runTest {
        server.enqueue(json(200, """{"accessToken":"t1","availableProfiles":[{"id":"1","name":"A"},{"id":"2","name":"B"}]}"""))
        try {
            auth.login(YggdrasilAuth.Server(server.url("/").toString(), "Test"), "u", "p") { null }
            fail("expected cancel")
        } catch (e: LoginException) { assertTrue(e.message!!.contains("cancelled")) }
    }

    @Test fun wrongPasswordShowsServerMessage() = runTest {
        server.enqueue(json(403, """{"error":"ForbiddenOperationException","errorMessage":"Invalid credentials."}"""))
        try {
            auth.login(YggdrasilAuth.Server(server.url("/").toString(), "Test"), "u", "bad") { null }
            fail("expected failure")
        } catch (e: LoginException) { assertEquals("Invalid credentials.", e.message) }
    }

    @Test fun validateReadsNoContentAsValid() = runTest {
        val acc = dev.verdant.core.model.Account(
            id = "ygg-x", type = AccountType.AUTHLIB_INJECTOR, username = "A", uuid = "u",
            accessToken = "t", clientToken = "c", authServerUrl = server.url("/").toString(),
        )
        server.enqueue(MockResponse.Builder().code(204).build())
        assertTrue(auth.validate(acc))
        server.enqueue(json(403, """{"error":"ForbiddenOperationException"}"""))
        assertFalse(auth.validate(acc))
    }
}
