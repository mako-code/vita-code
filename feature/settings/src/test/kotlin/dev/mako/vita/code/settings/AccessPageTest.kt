package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.google.zxing.RGBLuminanceSource
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.AuthAccess
import dev.mako.vita.protocol.NewPairing
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.str
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h1040dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AccessPageTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val started = "2026-03-19T13:00:00.000Z"
    private val expires = "2099-03-19T13:00:00.000Z"
    private val end = "/api/auth/clients/revoke"
    private val accept = "/api/auth/connect-devices/approve"
    private val cancel = "/api/auth/pairing-links/revoke"
    private val own = session("phone", "Pixel", "same", true)
    private val tablet = session("tablet", "Tablet", "another")
    private fun session(id: String, label: String, key: String, current: Boolean = false) =
        """{"sessionId":"$id","current":$current,"connected":true,"client":{"label":"$label","os":"Android"},
            "proofKeyThumbprint":"$key","issuedAt":"$started","expiresAt":"$expires","scopes":["orchestration:read"]}"""
    private fun event(kind: String, payload: String) = json("""{"version":1,"type":"$kind","revision":2,"payload":$payload}""")
    private fun invite(id: String, more: String = "") = """{"id":"$id","label":"Tablet link","createdAt":"$started",
        "expiresAt":"$expires","scopes":["orchestration:read"]$more}"""
    private fun watch(sessions: String = "$own,$tablet", links: String = "", devices: String = "") {
        mac.answers[AuthAccess.Stream] = { event("snapshot", """{"clientSessions":[$sessions],"pairingLinks":[$links],"connectDevices":[$devices]}""") }
    }

    private fun open(font: Float = 1f): ToolStage {
        screen = ToolStage("/${SettingsPages.Access}", computer, font = font)
        return screen
    }

    private fun visits(path: String) = mac.visits.filter { it.url.encodedPath == path }
    private fun reply(body: String) = MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").body(body).build()

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `confirm a sign out on just this computer and hide the current client from sign outs`() {
        watch()
        mac.pages[end] = {
            watch(own)
            reply("""{"revoked":true}""")
        }
        with(open()) {
            until("two clients") { row("Tablet") != null }
            if (System.getenv("VITA_PICTURES") != null) { page.turn(50); page.shot("sharing-clients") }
            touch("Tablet")
            touch("Sign out")
            assertEquals(0, visits(end).size)
            touch("Cancel")
            assertTrue(visits(end).isEmpty())
            touch("Tablet")
            touch("Sign out")
            touch("Sign out")
            until("sign out") { visits(end).isNotEmpty() && row("Tablet") == null && says("Pixel") }
            assertEquals(json("""{"sessionId":"tablet"}"""), json(visits(end).single().body!!.utf8()))
            assertFalse(says("Sign out other devices"))
            touch("Pixel")
            assertNull(row("Sign out"))
        }
    }

    @Test fun `aliases of this phone are protected even on another session`() {
        watch("$own,${session("same-again", "Other session", "same")}")
        with(open()) {
            until("a second session") { row("Other session") != null }
            assertFalse(says("Sign out other devices"))
            touch("Other session")
            assertTrue(says("Permissions"))
            assertNull(row("Sign out"))
        }
    }

    @Test fun `device search can find another page without offering a bulk sign out`() {
        val others = (1..55).map { session("tablet$it", "Tablet $it", "key$it") }
        watch((listOf(own) + others).joinToString(","))
        with(open()) {
            until("find") { field("Search signed-in devices") != null }
            type("Search signed-in devices", "tablet 54")
            until("filtered") { row("Tablet 54") != null && !says("Tablet 53") }
            assertNull(row("Sign out other devices"))
            if (System.getenv("VITA_PICTURES") != null) { page.turn(50); page.shot("sharing-search") }
        }
    }

    @Test fun `a pending approval cannot move to another device during confirmation`() {
        val link = invite("request", ""","connectDeviceRequest":{"verificationCode":"ABCD-9876"}""")
        watch(links = link)
        with(open()) {
            until("request") { row("Tablet link") != null }
            touch("Tablet link")
            assertTrue(says("ABCD-9876"))
            if (System.getenv("VITA_PICTURES") != null) page.shot("sharing-approve")
            touch("Approve device")
            mac.push(AuthAccess.Stream, event("pairingLinkRemoved", """{"id":"request"}"""))
            until("the request was withdrawn") { row("Tablet link") == null }
            touch("Codes match")
            until("no change") { Nowhere.said.any { "changed" in it } }
            assertTrue(visits(accept).isEmpty())
        }
    }

    @Test fun `only the confirmed pairing request may be approved`() {
        val link = invite("request", ""","connectDeviceRequest":{"verificationCode":"ABCD-9876"}""")
        watch(links = link)
        mac.pages[accept] = {
            watch()
            reply("""{"approved":true}""")
        }
        with(open()) {
            until("a request") { row("Tablet link") != null }
            touch("Tablet link")
            touch("Approve device")
            assertTrue(visits(accept).isEmpty())
            touch("Codes match")
            until("approved") { visits(accept).isNotEmpty() && !says("Tablet link") }
            assertEquals(json("""{"pairingLinkId":"request"}"""), json(visits(accept).single().body!!.utf8()))
        }
    }

    @Test fun `only read permission shows a list without sign out or creation`() {
        watch(links = invite("unused"))
        mac.scopes = listOf(Scope.AccessRead.wire)
        with(open(1.7f)) {
            until("listing") { row("Tablet") != null }
            assertNull(row("New pairing link"))
            assertNull(row("Sign out other devices"))
            touch("Tablet")
            assertNull(row("Sign out"))
            if (System.getenv("VITA_PICTURES") != null) page.shot("sharing-large")
        }
    }

    @Test fun `no subscription without access rights`() {
        mac.scopes = listOf(Scope.OrchestrationRead.wire)
        with(open()) {
            until("the reason") { says("doesn’t have permission") }
            assertNull(row("New pairing link"))
            assertTrue(mac.asked(AuthAccess.Stream).isEmpty())
        }
    }

    @Test fun `a one use link has exactly the selected access, disappears on use and leaves no secret in settings`() {
        watch(own)
        mac.scopes = listOf(Scope.AccessWrite.wire, Scope.OrchestrationRead.wire, Scope.TerminalRead.wire, Scope.TerminalOperate.wire)
        mac.pages[NewPairing.Path] = {
            mac.push(AuthAccess.Stream, event("pairingLinkUpserted", invite("issued")))
            reply("""{"id":"issued","credential":"VITA-DEMO","expiresAt":"$expires"}""")
        }
        with(open()) {
            until("ready") { row("New pairing link") != null }
            touch("New pairing link")
            assertNull(row("Start and stop agents"))
            assertNotNull(row("Use terminals"))
            touch("See terminals")
            type("Label (optional)", "Tablet")
            if (System.getenv("VITA_PICTURES") != null) page.shot("sharing-create")
            touch("Create link")
            until("only shown on issue") { says("VITA-DEMO") }
            val request = json(visits(NewPairing.Path).single().body!!.utf8())
            assertEquals("Tablet", request["label"].str())
            assertEquals(listOf("orchestration:read"), request["scopes"].arr()!!.map { it.str() })
            mac.push(AuthAccess.Stream, event("pairingLinkRemoved", """{"id":"issued"}"""))
            until("used") { !says("VITA-DEMO") && row("Create link") == null && !says("Tablet link") }
        }
    }

    @Test fun `only the other trusted device can be removed, including without a live session`() {
        val forget = "/api/auth/connect-devices/revoke"
        fun device(proof: String, name: String) = """{"proofKeyThumbprint":"$proof","verificationCode":"VITA-TEST","approvedAt":"$started","client":{"label":"$name"}}"""
        val ours = device("same", "Here")
        watch(own, devices = "$ours,${device("other", "Other phone")}")
        mac.pages[forget] = {
            watch(own, devices = ours)
            reply("""{"revoked":true}""")
        }
        with(open()) {
            until("device list") { row("Other phone") != null }
            assertNull(row("Here"))
            assertNotNull(row("Sign out other devices"))
            touch("Other phone")
            assertTrue(visits(forget).isEmpty())
            touch("Stop trusting device")
            until("removed") { visits(forget).isNotEmpty() && says("Here") && !says("Other phone") }
            assertNull(row("Sign out other devices"))
            assertEquals(json("""{"proofKeyThumbprint":"other"}"""), json(visits(forget).single().body!!.utf8()))
        }
    }

    @Test fun `a link with more access than requested is withdrawn without ever showing the code`() {
        watch(own)
        mac.scopes = listOf(Scope.AccessWrite.wire, Scope.OrchestrationRead.wire)
        mac.pages[NewPairing.Path] = {
            mac.push(AuthAccess.Stream, event("pairingLinkUpserted", invite("unexpected").replace("orchestration:read", "access:write")))
            reply("""{"id":"unexpected","credential":"NEVER-SHOW-THIS","expiresAt":"$expires"}""")
        }
        mac.pages[cancel] = {
            watch(own)
            reply("""{"revoked":true}""")
        }
        with(open()) {
            until("ready") { row("New pairing link") != null }
            touch("New pairing link")
            touch("Create link")
            until("revoked") { !says("NEVER-SHOW-THIS") && visits(cancel).isNotEmpty() && says("Couldn’t confirm the new link") }
            assertEquals(json("""{"id":"unexpected"}"""), json(visits(cancel).single().body!!.utf8()))
        }
    }

    @Test fun `a QR drawn on an Android screen pairs with the existing camera reader`() {
        val link = "https://studio.example:3773/pair#token=VITA-DEMO"
        val current = mutableStateOf(link)
        val label = "Pairing QR code"
        val page = StrandPage(font = 2f) {
            Box(Modifier.width(172.dp)) { QrCode(current.value, label) }
        }
        try {
            for (target in listOf(link, "$link-REPLACEMENT")) {
                current.value = target
                page.turn(2)
                page.awaitCode(label)
                assertFalse(page.says("VITA-DEMO"))
                val image = page.picture()
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                assertEquals(target, readQr(RGBLuminanceSource(image.width, image.height, pixels)))
            }
            // If no code can be made the previous secret must disappear, too.
            current.value = "x".repeat(4_000)
            page.turn(8)
            assertFalse(page.says(label))
        } finally {
            page.end()
        }
    }

    @Test fun `a change to who would be signed out invalidates a bulk confirmation`() {
        watch()
        with(open()) {
            until("other devices") { row("Sign out other devices") != null }
            touch("Sign out other devices")
            mac.push(AuthAccess.Stream, event("clientUpserted", session("new", "New device", "new")))
            until("someone else connected") { says("New device") }
            touch("Sign out")
            until("no change") { Nowhere.said.any { "changed" in it } }
            assertTrue(visits("/api/auth/clients/revoke-others").isEmpty())
        }
    }

    @Test fun `a failed subscription can be retried without leaving, and closes when the page is left`() {
        mac.answers[AuthAccess.Stream] = { json("{}") }
        with(open()) {
            until("could not load") { row("Try again") != null }
            watch()
            touch("Try again")
            until("back in business") { row("Tablet") != null }
            shown = false
            until("unsubscribed") { mac.followed(AuthAccess.Stream) == 0 }
        }
    }

    @Test fun `cancel an unclaimed link only after confirmation`() {
        watch(own, links = invite("link"))
        mac.pages[cancel] = {
            watch(own)
            reply("""{"revoked":true}""")
        }
        with(open()) {
            until("unused") { row("Tablet link") != null }
            touch("Tablet link")
            touch("Revoke link")
            assertTrue(visits(cancel).isEmpty())
            touch("Revoke link")
            until("revoked") { visits(cancel).isNotEmpty() && !says("Tablet link") }
            assertEquals(json("""{"id":"link"}"""), json(visits(cancel).single().body!!.utf8()))
        }
    }

    @Test fun `when the session check fails Try again repeats it and opens the device list`() {
        val path = "/api/auth/session"
        watch()
        mac.pages[path] = {
            if (visits(path).size <= 2) MockResponse.Builder().code(503).build()
            else reply("""{"authenticated":true,"permissions":["${Scope.AccessRead.wire}"]}""")
        }
        screen = ToolStage("/${SettingsPages.Access}", computer, font = 1.7f, waitForScopes = false)
        with(screen) {
            until("failed session check") { row("Try again") != null }
            assertFalse(says("doesn’t have permission"))
            assertTrue(says("Couldn’t check this phone’s permissions"))
            assertTrue(mac.asked(AuthAccess.Stream).isEmpty())
            page.shot("permissions-failed")
            touch("Try again")
            until("second failure") { visits(path).size == 2 && row("Try again") != null }
            touch("Try again")
            until("device list") { row("Tablet") != null && !says("Couldn’t check") }
            assertEquals(3, visits(path).size)
            assertEquals(1, mac.asked(AuthAccess.Stream).size)
            assertNull(row("New pairing link"))
        }
    }
}
