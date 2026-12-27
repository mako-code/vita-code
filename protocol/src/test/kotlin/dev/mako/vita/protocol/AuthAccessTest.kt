package dev.mako.vita.protocol

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.*
import org.junit.Test

class AuthAccessTest {
    private val whenMade = "2026-10-11T09:00:00.000Z"
    private val client = """{"sessionId":"self","current":true,"connected":true,"client":{"label":"Phone"},
        "issuedAt":"$whenMade","expiresAt":"$whenMade","proofKeyThumbprint":"shared",
        "scopes":["access:write"],"permissions":[]}"""
    private val link = """{"id":"l","createdAt":"$whenMade","expiresAt":"$whenMade","scopes":["access:read"]}"""
    private val snapshot = """{"clientSessions":[$client],"pairingLinks":[]}"""
    private fun event(kind: String, data: String) = WireJson.parseToJsonElement("""{"version":1,"type":"$kind","revision":1,"payload":$data}""")
    private fun begin() = AuthAccess.next(null, event("snapshot", snapshot))

    @Test fun `updates replace only the named row and a fresh connection replaces every row`() {
        val list = begin()
        val me = list.current!!
        assertTrue(me.granted.isEmpty())
        val paired = AuthAccess.next(list, event("pairingLinkUpserted", link))
        assertEquals(setOf("access:read"), paired.pairingLinks.single().granted)
        val changed = AuthAccess.next(paired, event("pairingLinkUpserted", link.replace("access:read", "terminal:read")))
        assertEquals(setOf("terminal:read"), changed.pairingLinks.single().granted)
        val device = client.replace("self", "tablet").replace("true", "false")
        val next = AuthAccess.next(changed, event("clientUpserted", device))
        val named = AuthAccess.next(next, event("clientUpserted", device.replace("Phone", "Tablet")))
        assertEquals("Tablet", named.clientSessions.single { !it.current }.client.label)
        assertEquals(me, named.current)
        assertEquals(list, AuthAccess.next(named, event("snapshot", snapshot)))
        val without = AuthAccess.next(named, event("pairingLinkRemoved", """{"id":"l"}"""))
        assertEquals(list, AuthAccess.next(without, event("clientRemoved", """{"sessionId":"tablet"}""")))
        assertThrows(IllegalArgumentException::class.java) { AuthAccess.next(null, event("clientUpserted", device)) }
    }

    @Test fun `a second session of this device cannot sign us out`() {
        val list = begin()
        val me = list.current!!
        val other = me.copy(sessionId = "other", current = false)
        assertFalse(list.canEnd(me))
        assertFalse(list.canEnd(other))
        assertTrue(list.canEnd(other.copy(proofKeyThumbprint = null)))
        assertTrue(list.canEnd(other.copy(proofKeyThumbprint = "another")))
        assertFalse(list.canForget(TrustedDevice("shared", "CODE", approvedAt = 1)))
        assertTrue(list.canForget(TrustedDevice("another", "CODE", approvedAt = 1)))
        assertFalse(list.copy(clientSessions = emptyList()).canEnd(other))
        assertFalse(list.copy(clientSessions = listOf(me.copy(proofKeyThumbprint = null))).canEnd(other))
    }

    @Test fun `never delegate more than requested or more than the current session holds`() {
        val view = setOf(Scope.OrchestrationRead.wire)
        val held = view + Scope.AccessWrite.wire
        val body = NewPairing.input("  Browser  ", view, held)
        assertEquals("Browser", body["label"].str())
        assertEquals(view, body["scopes"].arr()!!.mapNotNull { it.str() }.toSet())
        assertNull(NewPairing.input(" ", view, held)["label"])
        for (invalid in listOf(emptySet(), view + Scope.TerminalOperate.wire, setOf("review:write"), setOf("unknown"))) {
            assertThrows(IllegalArgumentException::class.java) { NewPairing.input("", invalid, held + "review:write" + "unknown") }
        }
        assertThrows(IllegalArgumentException::class.java) { NewPairing.input("", view, view) }
    }

    @Test fun `operating a terminal includes reading it`() {
        val operate = Scope.TerminalOperate.wire
        val read = Scope.TerminalRead.wire
        val selected = NewPairing.toggle(emptySet(), operate, true)
        assertEquals(setOf(operate, read), selected)
        assertEquals(setOf(read), NewPairing.toggle(selected, operate, false))
        assertTrue(NewPairing.toggle(selected, read, false).isEmpty())
        assertThrows(IllegalArgumentException::class.java) {
            NewPairing.input("", setOf(operate), setOf(Scope.AccessWrite.wire, operate))
        }
    }

    @Test fun `a pairing secret travels in the fragment only and never to a relay or loopback`() {
        val made = IssuedPairing(WireJson.parseToJsonElement("""{"id":"i","credential":"one&+two#%","expiresAt":"$whenMade"}""").obj()!!)
        assertFalse(made.toString().contains(made.code))
        val url = made.link("https://example.com:8340/path?old=gone#other".toHttpUrl())
        assertEquals("https://example.com:8340/pair", url.substringBefore('#'))
        val target = parsePairingLink(url)
        assertEquals("https://example.com:8340/", target.httpBaseUrl.toString())
        assertEquals(made.code, target.code)
        listOf("localhost", "HOST.localhost", "127.1.2.3", "[::1]", "[::]", "0.0.0.0", "client.t3coderelay.com", "name:secret@example.com").forEach {
            assertNull(SavedRoute("one", "https://$it").pairingAddress())
        }
        assertNull(SavedRoute("two", "https://server.example", learned = true).pairingAddress())
        assertEquals("https://server.example/", SavedRoute("one", "https://server.example").pairingAddress().toString())
    }
}
