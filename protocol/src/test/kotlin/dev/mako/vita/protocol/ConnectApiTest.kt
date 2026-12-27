package dev.mako.vita.protocol

import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.Headers.Companion.headersOf
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ConnectApiTest {
    private val server = MockWebServer()
    private val http = OkHttpClient()
    private var device: String? = null
    private var tokens = emptyList<RelayToken>()
    private val key = SoftwareDpopKey.generate()

    @Before fun start() = server.start()
    @After fun stop() = server.close()

    private val clerk by lazy { ClerkApi(http, server.url("/"), "t3-relay", { device }, { device = it }) }
    private val relay by lazy { RelayApi(http, server.url("/"), { key }, { tokens }, { tokens = it }) }

    private fun answer(body: String, code: Int = 200, token: String? = null) =
        server.enqueue(MockResponse(code, if (token == null) headersOf() else headersOf("Authorization", token), body))

    /** The next request that arrived. One that was never sent fails the test instead of hanging it. */
    private fun taken(): RecordedRequest = checkNotNull(server.takeRequest(5, TimeUnit.SECONDS)) { "No request arrived" }

    private fun jwt(claims: String) = "e30.${Base64.getUrlEncoder().withoutPadding().encodeToString(claims.toByteArray())}.x"

    @Test
    fun `signs in with an email code and keeps the newest device token`() = runBlocking {
        answer("""{"response":{"id":"sia_1","status":"needs_first_factor","supported_first_factors":[{"strategy":"password"},{"strategy":"email_code","email_address_id":"idn_1"}]}}""", token = "one")
        answer("""{"response":{"id":"sia_1","status":"needs_first_factor"}}""", token = "two")
        answer("""{"response":{"id":"sia_1","status":"complete","created_session_id":"sess_1"}}""", token = "three")
        val step = clerk.begin(" a@example.com ") as SignInStep.EmailCode
        assertEquals("a@example.com", step.email)
        assertEquals("identifier=a%40example.com", taken().body!!.utf8())
        val prepare = taken()
        assertEquals("one", prepare.headers["Authorization"])
        assertEquals("/v1/client/sign_ins/sia_1/prepare_first_factor", prepare.url.encodedPath)
        assertEquals("1", prepare.url.queryParameter("_is_native"))
        assertEquals("sess_1", (clerk.confirm(step, "424242") as SignInStep.Done).sessionId)
        assertEquals("three", device)
    }

    @Test
    fun `a wrong code is told apart from a lost connection`() = runBlocking {
        answer("""{"errors":[{"code":"form_code_incorrect","message":"is incorrect","long_message":"Incorrect code"}]}""", 422)
        val error = runCatching { clerk.confirm(SignInStep.EmailCode("s", "a@example.com", "i"), "000000") }.exceptionOrNull() as ClerkException
        assertEquals("form_code_incorrect", error.code)
        answer("""{"response":{"object":"client","sessions":[],"last_active_session_id":null},"client":null}""")
        assertNull(clerk.session())
    }

    @Test
    fun `an answer that breaks off does not say that nobody is signed in`() = runBlocking {
        val whole = """{"response":{"object":"client","sessions":[{"id":"sess_1","status":"active","user":{"id":"user_1"}}]}}"""
        server.enqueue(MockResponse.Builder().body(whole).setHeader("Content-Length", whole.length + 100).onResponseEnd(SocketEffect.ShutdownConnection).build())
        answer(whole.dropLast(20))
        repeat(2) { assertTrue("try $it", runCatching { clerk.session() }.exceptionOrNull() is IOException) }
        answer(whole)
        assertEquals("sess_1", clerk.session()?.sessionId)
    }

    @Test
    fun `a session token is read bare and wrapped`() = runBlocking {
        val token = jwt("""{"iat":1000,"exp":1060}""")
        for (body in listOf("""{"object":"token","jwt":"$token"}""", """{"response":{"jwt":"$token"},"client":null}""")) {
            answer(body)
            val asked = System.currentTimeMillis()
            val read = clerk.token("sess_1")
            val answered = System.currentTimeMillis()
            assertEquals(token, read.jwt)
            // Exactly the token's minute, counted from some moment of the call, however long the call took.
            assertTrue("${read.expiresAtMs} for $asked..$answered", read.expiresAtMs - 60_000 in asked..answered)
            assertEquals("/v1/client/sessions/sess_1/tokens/t3-relay", taken().url.encodedPath)
        }
    }

    @Test
    fun `replaces a relay token once when the relay turns it down`() = runBlocking {
        val account = jwt("""{"sub":"user_1"}""")
        fun grant(token: String) = answer("""{"access_token":"$token","token_type":"DPoP","expires_in":300,"scope":"environment:connect"}""")
        grant("old")
        answer("""{"_tag":"RelayAuthInvalidError","code":"auth_invalid","reason":"invalid_bearer","traceId":"t1"}""", 401)
        grant("new")
        answer("""{"environmentId":"e1","endpoint":{"httpBaseUrl":"https://x.example/","wsBaseUrl":"wss://x.example/","providerKind":"cloudflare_tunnel"},"credential":"boot","expiresAt":"2027-01-01T00:00:00Z"}""")
        assertEquals("boot", relay.connect(account, "e1").credential)
        val exchange = taken()
        assertEquals("/v1/client/dpop-token", exchange.url.encodedPath)
        assertTrue(exchange.body!!.utf8().contains("client_id=t3-mobile"))
        assertNull(exchange.headers["Authorization"])
        val refused = taken()
        assertEquals("/v1/environments/e1/connect", refused.url.encodedPath)
        assertEquals("DPoP old", refused.headers["Authorization"])
        assertEquals("/v1/client/dpop-token", taken().url.encodedPath)
        val retry = taken()
        assertEquals("/v1/environments/e1/connect", retry.url.encodedPath)
        assertEquals("DPoP new", retry.headers["Authorization"])
        assertEquals("""{"clientKeyThumbprint":"${key.thumbprint()}"}""", retry.body!!.utf8())
        assertEquals(listOf("new"), tokens.map { it.token })
        assertEquals(4, server.requestCount)
    }

    @Test
    fun `codes match what the machine shows`() {
        assertEquals("CYPP-M4EE", hostCode("hr_aaaaaaaaaaaaaaaa", "k1"))
        assertNotEquals(hostCode("hr_aaaaaaaaaaaaaaaa", "k1"), hostCode("hr_aaaaaaaaaaaaaaaa", "k2"))
        assertNull(hostRequestCode("hr_a", "not a key!", "k1"))
        assertEquals("2345-Z2ZX", deviceVerificationCode("ABCDfg_9xyz"))
    }

    @Test fun `account authenticates the link challenge and registration while only the signed proof crosses back`() = runBlocking {
        val link = LinkRegistration("desktop", "account", server.url("/local").newBuilder().host("127.0.0.1").build(), server.url("/").toString().trimEnd('/'), true)
        answer("""{"challenge":"once","expiresAt":"2028-01-01T10:00:00Z"}""")
        answer("""{"ok":true,"cloudUserId":"account","environmentId":"desktop","endpoint":{"providerKind":"cloudflare_tunnel"},
            "relayIssuer":"relay","environmentCredential":"granted","cloudMintPublicKey":"public",
            "endpointRuntime":{"providerKind":"cloudflare_tunnel","connectorToken":"connector"}}""")
        val challenge = relay.linkChallenge("phone-session", link)
        assertEquals("once", challenge)
        val first = taken()
        assertEquals("POST", first.method)
        assertEquals("/v1/client/environment-link-challenges", first.url.encodedPath)
        assertEquals("Bearer phone-session", first.headers["Authorization"])
        assertEquals(link.request(), WireJson.parseToJsonElement(first.body!!.utf8()))
        assertTrue("phone-session" !in link.challenge(challenge).toString())
        val configuration = relay.register("phone-session", link, "signed-on-desktop")
        val second = taken()
        assertEquals("/v1/client/environment-links", second.url.encodedPath)
        assertEquals("Bearer phone-session", second.headers["Authorization"])
        assertEquals(link.request("signed-on-desktop"), WireJson.parseToJsonElement(second.body!!.utf8()))
        assertEquals("granted", configuration["environmentCredential"].str())
        assertTrue("phone-session" !in configuration.toString())
        assertTrue("signed-on-desktop" !in configuration.toString())
    }

    @Test fun `no registration begins with a missing challenge or a blank proof`() = runBlocking {
        val link = LinkRegistration("desktop", "account", server.url("/").newBuilder().host("127.0.0.1").build(), "https://relay.example.test", false)
        answer("""{"challenge":" "}""")
        assertTrue(runCatching { relay.linkChallenge("phone-session", link) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { relay.register("phone-session", link, "") }.exceptionOrNull() is IllegalArgumentException)
        assertEquals(1, server.requestCount)
    }
}
