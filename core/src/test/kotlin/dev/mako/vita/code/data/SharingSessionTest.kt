package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ConnectLink
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.ShareBlock
import dev.mako.vita.protocol.SharingOption
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** A loopback computer and a separate account service check what each party actually receives. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class SharingSessionTest {
    private val roads = Roads()
    private val mac = roads.mac
    private val relay = roads.connect.relayOrigin
    private val calls = CopyOnWriteArrayList<String>()
    private val statePath = "/api/connect/link-state"
    private val preferences = "/api/connect/preferences"
    private val configure = "/api/connect/relay-config"
    private val proof = "/api/connect/link-proof"
    private val tunnel = SharingOption.Tunnel

    private val provider = "cloudflare_tunnel"
    @Volatile private var account = "user_1"
    @Volatile private var identity = mac.id
    @Volatile private var installed = false
    @Volatile private var publishing = false
    @Volatile private var credentials = ""
    @Volatile private var signed = ""

    @After fun close() = roads.close()

    private fun state() = """{"linked":$installed,"cloudUserId":"$account","relayUrl":"$relay","managedTunnelActive":$installed,
            "publishAgentActivity":$publishing,"holdWebhooksWhileOffline":false}"""

    private fun jsonResponse(data: String) = MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(data).build()

    private suspend fun open(privileged: Boolean = true, trusted: Boolean = true): Pair<EnvironmentConnection, SharingSession> {
        Language.start(RuntimeEnvironment.getApplication(), Prefs(roads.folder, roads.scope))
        if (privileged) mac.scopes = mac.scopes + "relay:configure"
        roads.signIn()
        roads.lan.open()
        roads.report()
        mac.answers["cloud.getRelayClientStatus"] = { json("""{"status":"available"}""") }
        mac.pages[statePath] = { jsonResponse(state()) }
        mac.pages[proof] = {
            calls.add("proof")
            signed = it.body!!.utf8()
            jsonResponse("\"signed-here\"")
        }
        mac.pages[configure] = {
            calls.add("install")
            credentials = it.body!!.utf8()
            installed = true
            jsonResponse("""{"ok":true}""")
        }
        mac.pages[preferences] = {
            calls.add("preferences")
            publishing = json(it.body!!.utf8())["publishAgentActivity"].bool()!!
            jsonResponse(state())
        }
        mac.pages["/api/connect/unlink"] = {
            calls.add("unlink")
            installed = false
            jsonResponse("""{"ok":true}""")
        }
        roads.linkHandler = { path, body ->
            when (path) {
                "/v1/client/environment-link-challenges" -> {
                    calls.add("challenge")
                    jsonResponse("""{"challenge":"once","expiresAt":"2028-03-19T13:00:00Z"}""")
                }
                "/v1/client/environment-links" -> {
                    calls.add("register")
                    if (json(body)["proof"].str() != "signed-here") MockResponse(code = 400) else
                        jsonResponse("""{"ok":true,"cloudUserId":"user_1","environmentId":"$identity","relayIssuer":"test-issuer",
                            "endpoint":{"providerKind":"$provider"},"environmentCredential":"env-session","cloudMintPublicKey":"public",
                            "endpointRuntime":{"providerKind":"$provider","connectorToken":"connector"}}""")
                }
                "/v1/client/environment-links/${mac.id}" -> {
                    calls.add("remove")
                    jsonResponse("""{"ok":true}""")
                }
                else -> null
            }
        }
        val route = if (trusted) SavedRoute.paired("http://127.0.0.1:${roads.lan.port}/".toHttpUrl(), Credential.Bearer("paired")) else roads.overLan
        val phone = roads.phone(route)
        phone.start()
        withTimeout(12_000) {
            while (phone.config.value == null || phone.scopes.value == null || phone.sharingSession() == null) delay(5)
        }
        return phone to requireNotNull(phone.sharingSession())
    }

    private suspend fun SharingSession.change(before: ConnectLink, value: Boolean, option: SharingOption = tunnel) =
        save(option, value, before, false) { true }

    @Test fun `install, publish and disconnect with a real socket and distinct HTTP credentials`() = runBlocking(Dispatchers.Default) {
        val session = open().second
        session.change(session.read(), true)
        assertEquals(listOf("challenge", "proof", "register", "install", "preferences"), calls)
        assertEquals("once", json(signed)["challenge"].str())
        assertEquals("cloudflare_tunnel", json(signed)["endpoint"].obj()?.get("providerKind").str())
        assertEquals("env-session", json(credentials)["environmentCredential"].str())
        assertEquals(relay, json(credentials)["relayUrl"].str())
        assertFalse("a relay session reached the computer", Roads.AccountSecret in roads.lan.text)
        assertFalse("a sign-in secret reached the computer", Roads.DeviceSecret in roads.lan.text)
        assertTrue(roads.accountHeard.filter { "/v1/client/environment-link" in it }.all { "paired" !in it && "env-session" !in it })
        calls.clear()
        session.change(session.read(), true, SharingOption.Activity)
        assertTrue(publishing)
        session.change(session.read(), false, SharingOption.Activity)
        assertFalse(publishing)
        session.change(session.read(), false)
        assertEquals(listOf("preferences", "preferences", "unlink", "remove"), calls)
        assertFalse(installed)
    }

    @Test fun `credentials for a different computer are never installed`() = runBlocking(Dispatchers.Default) {
        val session = open().second
        identity = "other"
        val error = runCatching { session.change(session.read(), true) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
        assertEquals(listOf("challenge", "proof", "register"), calls)
        assertFalse(installed)
    }

    @Test fun `the old confirmation cannot change an owner, a new link, or another login`() = runBlocking(Dispatchers.Default) {
        installed = true
        val (phone, session) = open()
        val seen = session.read()
        account = "different"
        assertTrue(runCatching { session.change(seen, false) }.isFailure)
        assertEquals(ShareBlock.OtherAccount, session.choice(tunnel, session.read(), false)?.off)
        account = "user_1"
        publishing = true
        assertTrue(runCatching { session.change(seen, false) }.isFailure)
        phone.stop()
        assertTrue(runCatching { session.change(seen, false) }.isFailure)
        assertTrue(calls.isEmpty())
    }

    @Test fun `an ordinary account can change preferences but cannot create a tunnel`() = runBlocking(Dispatchers.Default) {
        val session = open(privileged = false).second
        val state = session.read()
        assertEquals(ShareBlock.ConfigureAtComputer, session.choice(tunnel, state, false)?.on)
        assertTrue(runCatching { session.change(state, true) }.isFailure)
        assertTrue(calls.isEmpty())
        installed = true
        session.change(session.read(), true, SharingOption.Activity)
        assertTrue(publishing)
        assertEquals(listOf("preferences"), calls)
    }

    @Test fun `a local network address cannot receive relay credentials`() = runBlocking(Dispatchers.Default) {
        val session = open(trusted = false).second
        val state = session.read()
        assertEquals(ShareBlock.ProtectedRoute, session.choice(tunnel, state, false)?.on)
        assertTrue(runCatching { session.change(state, true) }.isFailure)
        assertTrue(calls.isEmpty())
    }

    @Test fun `a confirmation from the previous sign in cannot be used even by the same account`() = runBlocking(Dispatchers.Default) {
        installed = true
        val (phone, session) = open()
        val before = session.read()
        roads.connect.signOut()
        val step = roads.connect.begin("sam@example.com") as dev.mako.vita.protocol.SignInStep.EmailCode
        roads.connect.confirm(step, "424242")
        assertTrue(runCatching { session.change(before, false) }.isFailure)
        assertTrue(calls.isEmpty())
        val fresh = requireNotNull(phone.sharingSession())
        fresh.change(fresh.read(), true, SharingOption.Activity)
        assertTrue(publishing)
    }
}
