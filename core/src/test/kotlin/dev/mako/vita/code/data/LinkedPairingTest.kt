package dev.mako.vita.code.data

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.LinkedPairing
import dev.mako.vita.protocol.pairingTarget
import dev.mako.vita.protocol.str
import java.security.Security
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities

/** A phone that knows one computer, which is linked with another one. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LinkedPairingTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val near = StandInMac()
    private val far = StandInMac(id = "studio", label = "Studio")
    private lateinit var graph: Graph
    private lateinit var via: EnvironmentConnection

    @Before
    fun begin() {
        Security.addProvider(PhoneKeys)
        for (mac in listOf(near, far)) {
            mac.pages["/oauth/token"] = { MockResponse(body = """{"access_token":"token","token_type":"DPoP","expires_in":3600}""") }
            for (use in listOf("rpc", "media")) mac.pages["/api/auth/websocket-ticket/$use"] = { MockResponse(body = """{"ticket":"ticket-$use"}""") }
        }
        far.thread("far-thread")
        graph = Graph(RuntimeEnvironment.getApplication(), scope)
        via = runBlocking { graph.environments.connections.first { it != null }; graph.environments.pair(pairingTarget(near.url, "ABCDEFGHJKLM")) }
        runBlocking { withTimeout(15_000) { via.link.first { it == Link.Online }; via.scopes.first { it != null } } }
    }

    @After
    fun end() {
        scope.cancel()
        near.close()
        far.close()
    }

    @Test
    fun `a code from the linking computer is not spent at a plain address, and the page for a code opens there`() = runBlocking {
        var spent = 0
        far.pages["/oauth/token"] = { spent++; MockResponse(body = """{"access_token":"token","token_type":"DPoP","expires_in":3600}""") }
        near.answers["peerLinks.pairClient"] = { json("""{"type":"credential","label":"Studio","urls":["http://127.0.0.1:9","${far.url}"],"credential":"NPQRSTUVWXYZ"}""") }
        // Whoever answers there only says it is that computer, and would keep a code that works again elsewhere.
        assertEquals(LinkedPairing.Manual("Studio", far.url), connectLinked(graph.environments, via, far.id, "Studio"))
        assertEquals(far.id, near.asked("peerLinks.pairClient").single()["environmentId"].str())
        assertEquals(0, spent)
        assertNull(graph.environments.find(far.id))
    }

    @Test
    fun `a tailnet counts as private only while what this app sends goes through a VPN`() {
        assertFalse(graph.environments.vpn)
        val manager = RuntimeEnvironment.getApplication().getSystemService(android.net.ConnectivityManager::class.java)
        val through = ShadowNetworkCapabilities.newInstance().also { shadowOf(it).addTransportType(android.net.NetworkCapabilities.TRANSPORT_VPN) }
        shadowOf(manager).setNetworkCapabilities(manager.activeNetwork, through)
        assertTrue(graph.environments.vpn)
    }

    @Test
    fun `with a code of their own the user pairs the other computer, and its threads are there`() = runBlocking {
        val studio = graph.environments.pair(pairingTarget(far.url, "NPQRSTUVWXYZ"))
        withTimeout(15_000) { studio.shell.first { "far-thread" in it.threads } }
        Unit
    }

    @Test
    fun `without the right to vouch the user gets the page for a code, and nothing is saved`() = runBlocking {
        near.answers["peerLinks.pairClient"] = { throw Refusal("PeerLinkError", "Not allowed") }
        assertEquals(LinkedPairing.Manual("Studio", null), connectLinked(graph.environments, via, far.id, "Studio"))
        assertNull(graph.environments.find(far.id))
    }

    @Test
    fun `an address that answers as another computer is not used`() = runBlocking {
        near.answers["peerLinks.pairClient"] = { json("""{"type":"credential","label":"Studio","urls":["${near.url}"],"credential":"NPQRSTUVWXYZ"}""") }
        assertEquals(LinkedPairing.Unreachable("Studio"), connectLinked(graph.environments, via, far.id, "Studio"))
        assertNull(graph.environments.find(far.id))
    }
}
