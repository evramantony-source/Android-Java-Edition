package dev.verdant.core.auth

import dev.verdant.core.model.AccountType
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class MicrosoftAuthTest {
    private lateinit var server: MockWebServer

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() = server.close()

    private fun endpoints() = MicrosoftAuth.Endpoints(
        oauth = server.url("/oauth").toString(),
        xbl = server.url("/xbl").toString(),
        xsts = server.url("/xsts").toString(),
        minecraft = server.url("/mc").toString(),
    )

    private fun json(code: Int, body: String) =
        MockResponse.Builder().code(code).addHeader("Content-Type", "application/json").body(body).build()

    private fun enqueueDeviceCode(interval: Int = 1) = server.enqueue(json(200,
        """{"device_code":"dc","user_code":"ABCD-EFGH","verification_uri":"https://microsoft.com/link","expires_in":900,"interval":$interval}"""))

    private fun enqueueXbox() {
        server.enqueue(json(200, """{"Token":"xbl-token","DisplayClaims":{"xui":[{"uhs":"uhs1"}]}}"""))
        server.enqueue(json(200, """{"Token":"xsts-token","DisplayClaims":{"xui":[{"uhs":"uhs1","xid":"2535400000000000"}]}}"""))
    }

    private fun enqueueMinecraft() {
        server.enqueue(json(200, """{"access_token":"mc-token","expires_in":86400}"""))
        server.enqueue(json(200, """{"id":"069a79f444e94726a5befca90e38aaf5","name":"Notch"}"""))
    }

    @Test fun deviceCodeFlowHonoursPendingAndSlowDown() = runTest {
        enqueueDeviceCode(interval = 1)
        server.enqueue(json(400, """{"error":"authorization_pending"}"""))
        server.enqueue(json(400, """{"error":"slow_down"}"""))
        server.enqueue(json(200, """{"access_token":"ms-token","refresh_token":"ms-refresh","expires_in":3600}"""))
        enqueueXbox(); enqueueMinecraft()

        val auth = MicrosoftAuth("client", endpoints(), now = { testScheduler.currentTime })
        var shown: MicrosoftAuth.DeviceCode? = null
        val account = auth.login { shown = it }

        assertEquals("ABCD-EFGH", shown?.userCode)
        // 1 s, 1 s, then 1 + 5 s after slow_down.
        assertEquals(8_000L, testScheduler.currentTime)
        assertEquals(AccountType.MICROSOFT, account.type)
        assertEquals("Notch", account.username)
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", account.uuid)
        assertEquals("msa-069a79f4-44e9-4726-a5be-fca90e38aaf5", account.id)
        assertEquals("mc-token", account.accessToken)
        assertEquals("ms-refresh", account.refreshToken)
        assertEquals("2535400000000000", account.xuid)

        val requests = List(server.requestCount) { server.takeRequest() }
        assertTrue(requests[0].body!!.utf8().contains("client_id=client"))
        assertTrue(requests[4].body!!.utf8().contains("\"RpsTicket\":\"d=ms-token\""))
        assertTrue(requests[6].body!!.utf8().contains("XBL3.0 x=uhs1;xsts-token"))
        assertEquals("Bearer mc-token", requests[7].headers["Authorization"])
    }

    @Test fun noXboxProfileIsExplained() = runTest {
        server.enqueue(json(200, """{"Token":"xbl-token","DisplayClaims":{"xui":[{"uhs":"uhs1"}]}}"""))
        server.enqueue(json(401, """{"Identity":"0","XErr":2148916233,"Message":""}"""))
        val e = expectLogin { MicrosoftAuth("client", endpoints()).minecraftSession("ms") }
        assertTrue(e.message!!.contains("no Xbox profile"))
    }

    @Test fun childAccountIsExplained() = runTest {
        server.enqueue(json(200, """{"Token":"xbl-token","DisplayClaims":{"xui":[{"uhs":"uhs1"}]}}"""))
        server.enqueue(json(401, """{"XErr":2148916238}"""))
        val e = expectLogin { MicrosoftAuth("client", endpoints()).minecraftSession("ms") }
        assertTrue(e.message!!.contains("child account"))
    }

    @Test fun notOwningTheGameIsExplained() = runTest {
        enqueueXbox()
        server.enqueue(json(200, """{"access_token":"mc-token","expires_in":86400}"""))
        server.enqueue(json(404, """{"error":"NOT_FOUND"}"""))
        val e = expectLogin { MicrosoftAuth("client", endpoints()).minecraftSession("ms") }
        assertTrue(e.message!!.contains("doesn't own Minecraft"))
    }

    @Test fun unapprovedClientIdIsExplained() = runTest {
        enqueueXbox()
        server.enqueue(json(403, """{"error":"FORBIDDEN"}"""))
        val e = expectLogin { MicrosoftAuth("client", endpoints()).minecraftSession("ms") }
        assertTrue(e.message!!.contains("client ID"))
    }

    @Test fun malformedAnswerBecomesLoginException() = runTest {
        server.enqueue(json(200, """{"unexpected":true}"""))
        val e = expectLogin { MicrosoftAuth("client", endpoints()).minecraftSession("ms") }
        assertTrue(e.message!!.contains("doesn't understand"))
    }

    @Test fun expiredRefreshTokenAsksForSignIn() = runTest {
        server.enqueue(json(400, """{"error":"invalid_grant"}"""))
        val e = expectLogin { MicrosoftAuth("client", endpoints()).refreshMsToken("old") }
        assertTrue(e.sessionExpired)
    }

    @Test fun missingClientIdFailsWithoutNetwork() = runTest {
        val auth = MicrosoftAuth("", endpoints())
        assertEquals(false, auth.isConfigured)
        val e = expectLogin { auth.requestDeviceCode() }
        assertTrue(e.fix!!.contains("offline account"))
        assertEquals(0, server.requestCount)
    }

    @Test fun dashedUuid() {
        assertEquals("069a79f4-44e9-4726-a5be-fca90e38aaf5", MicrosoftAuth.dashed("069a79f444e94726a5befca90e38aaf5"))
        assertEquals("already-dashed", MicrosoftAuth.dashed("already-dashed"))
    }

    private suspend fun expectLogin(block: suspend () -> Unit): LoginException {
        try { block() } catch (e: LoginException) { return e }
        fail("expected LoginException"); throw AssertionError()
    }
}
