package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.AuthAccess
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h1160dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharingControlsTest {
    private val computer = ToolMac()
    private val main = computer.mac
    private val other = StandInMac(id = "shop-laptop", label = "Laptop")
    private lateinit var screen: ToolStage
    private val settings = "server.updateSettings"
    private val link = "/api/connect/link-state"
    private val preview = "Preview tunnels"
    @Volatile private var refuses = false
    @Volatile private var active = true

    private fun serve(machine: StandInMac, on: Boolean, tunnel: Boolean = false) {
        machine.scopes = listOf(Scope.SettingsWrite, Scope.AccessRead, Scope.OrchestrationRead)
            .map { it.wire } + if (tunnel) listOf(Scope.RelayRead.wire, Scope.RelayWrite.wire) else emptyList()
        machine.config = JsonObject(machine.config + json("""{"settings":{"enablePreviewTunnel":$on,"requireConnectDeviceApproval":true},
            "environment":{"capabilities":{"previewTunnelSetting":true}}}"""))
        machine.answers[AuthAccess.Stream] = {
            json("""{"version":1,"type":"snapshot","revision":1,"payload":{"clientSessions":[],"pairingLinks":[],"connectDevices":[]}}""")
        }
        machine.answers[settings] = { request ->
            if (refuses && machine === other) throw Refusal("ServerSettingsError", "Not allowed")
            val current = machine.config["settings"].obj()!!
            val update = JsonObject(current + request["patch"].obj()!!)
            machine.config = JsonObject(machine.config + ("settings" to update))
            update
        }
        machine.pages[link] = {
            MockResponse.Builder().code(200).body("""{"linked":true,"cloudUserId":"other","relayUrl":"https://relay.t3.codes",
                "managedTunnelActive":$active,"publishAgentActivity":true,"holdWebhooksWhileOffline":false}""").build()
        }
    }

    private fun open(both: Boolean = false, size: Float = 1f): ToolStage {
        screen = ToolStage("/${SettingsPages.Access}", computer, font = size, environmentId = if (both) null else main.id, more = {
            if (both) follows(other, "Laptop", append = true)
        })
        return screen
    }

    private fun changes(machine: StandInMac) = machine.asked(settings).map { it["patch"].obj() }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
        other.close()
    }

    @Test fun `a local preview change needs no relay or account credentials`() {
        serve(main, false)
        with(open()) {
            until("preview off") { state(preview) == "Off" }
            touch(preview)
            until("target named") { says("Applies to ${StandInMac.Label}") && row("Turn on") != null }
            assertTrue(changes(main).isEmpty())
            touch("Turn on")
            until("subscribed value") { state(preview) == "On" }
            assertEquals(listOf(json("""{"enablePreviewTunnel":true}""")), changes(main))
            assertTrue(main.visits.none { it.url.encodedPath.startsWith("/api/connect/") })
        }
    }

    @Test fun `a mixed change lists only the computers it will alter`() {
        serve(main, true)
        serve(other, false)
        with(open(both = true)) {
            until("the two computers") { state(preview) == "Mixed" && says("Laptop") && says(StandInMac.Label) }
            if (System.getenv("VITA_PICTURES") != null) page.shot("sharing-overview")
            touch(preview)
            until("each direction") { row("Turn on") != null && row("Turn off") != null }
            touch("Turn on")
            until("only the laptop") { says("Applies to Laptop") && !says("Applies to ${StandInMac.Label}") }
            assertTrue(changes(other).isEmpty())
            touch("Turn on")
            until("both on") { state(preview) == "On" }
            assertTrue(changes(main).isEmpty())
            assertEquals(listOf(json("""{"enablePreviewTunnel":true}""")), changes(other))
        }
    }

    @Test fun `partial success lets someone retry only the failed computer`() {
        serve(main, false)
        serve(other, false)
        refuses = true
        with(open(both = true)) {
            until("both off") { state(preview) == "Off" }
            touch(preview)
            until("named together") { says("Applies to ${StandInMac.Label}, Laptop") }
            touch("Turn on")
            until("partial result") { says("Couldn’t confirm the change on Laptop") && state(preview) == "Mixed" }
            if (System.getenv("VITA_PICTURES") != null) page.shot("sharing-partial")
            refuses = false
            touch("Try again")
            until("retry one") { says("Applies to Laptop") }
            touch("Turn on")
            until("saved") { state(preview) == "On" }
            assertEquals(1, changes(main).size)
            assertEquals(2, changes(other).size)
        }
    }

    @Test fun `a local switch becomes read only if the computer withdraws consent while confirming`() {
        serve(main, false)
        with(open()) {
            until("the switch") { state(preview) == "Off" }
            touch(preview)
            until("the confirmation") { row("Turn on") != null }
            main.config = JsonObject(main.config + ("environment" to json("""{"capabilities":{}}""")))
            until("capability withdrawn") { state(preview) == null }
            touch("Turn on")
            until("not sent") { says("Couldn’t confirm") }
            assertTrue(changes(main).isEmpty())
        }
    }

    @Test fun `approval depends on a fresh device list and tunnel, and signed out phones get a way to sign in`() {
        serve(main, true, tunnel = true)
        with(open()) {
            until("linked") { state("Require device approval") == "On" && says("Sign in") && says("T3 Connect tunnel") }
            if (System.getenv("VITA_PICTURES") != null) page.shot("sharing-signed-out")
            assertFalse(says("Agent activity"))
            touch("Require device approval")
            until("confirmation") { row("Turn off") != null }
            active = false
            touch("Turn off")
            until("state changed") { says("Couldn’t confirm") && !says("Require device approval") }
            assertTrue(changes(main).isEmpty())
            assertTrue(main.visits.none { it.url.encodedPath == "/api/connect/preferences" })
        }
    }

    @Test fun `a phone with read permission can see the switch but cannot send it`() {
        serve(main, false)
        main.scopes = main.scopes - Scope.SettingsWrite.wire
        with(open(size = 2f)) {
            until("why it is unavailable") { says("This phone can’t change this setting") }
            if (System.getenv("VITA_PICTURES") != null) page.shot("sharing-read-only-large")
            assertTrue(changes(main).isEmpty())
        }
    }

    @Test fun `computers with identical names stay distinguishable through confirmation`() {
        serve(main, false)
        serve(other, false)
        other.descriptor = JsonObject(other.descriptor + json("""{"label":"${StandInMac.Label}"}"""))
        with(open(both = true)) {
            val first = "${StandInMac.Label} · ${main.id.takeLast(8)}"
            val second = "${StandInMac.Label} · ${other.id.takeLast(8)}"
            until("distinct names") { says(first) && says(second) }
            touch(preview)
            until("both named explicitly") { says("Applies to $first, $second") }
            touch("Cancel")
            assertTrue(changes(main).isEmpty() && changes(other).isEmpty())
        }
    }

    @Test fun `changing one computer does not include an unsupported peer`() {
        serve(main, false)
        serve(other, false)
        other.config = JsonObject(other.config - "environment")
        with(open(both = true)) {
            until("just one supported") { says("Applies to ${StandInMac.Label}") && says("Laptop") }
            touch(preview)
            until("turn on") { row("Turn on") != null }
            touch("Turn on")
            until("change") { state(preview) == "On" }
            assertEquals(1, changes(main).size)
            assertTrue(changes(other).isEmpty())
        }
    }

    @Test fun `the shared page retries just the computer with the failed permission check`() {
        serve(main, false)
        serve(other, true)
        val path = "/api/auth/session"
        main.pages[path] = {
            MockResponse.Builder().code(200).body("""{"authenticated":true,"permissions":["${Scope.AccessRead.wire}"]}""").build()
        }
        other.pages[path] = {
            if (other.visits.count { it.url.encodedPath == path } == 1) MockResponse.Builder().code(500).build()
            else MockResponse.Builder().code(200).body("""{"authenticated":true,"permissions":[]}""").build()
        }
        screen = ToolStage("/${SettingsPages.Access}", computer, environmentId = null, more = {
            follows(other, "Laptop", append = true, waitForScopes = false)
        })
        with(screen) {
            until("one session failed") { row("Try again") != null && says("permissions on Laptop") }
            page.shot("permissions-multiple")
            touch("Try again")
            until("response received") {
                page.graph.environments.find(other.id)?.scopes?.value == emptySet<String>() && row("Try again") == null
            }
            assertEquals(1, main.visits.count { it.url.encodedPath == path })
            assertEquals(2, other.visits.count { it.url.encodedPath == path })
            assertTrue(other.asked(AuthAccess.Stream).isEmpty())
            assertTrue(changes(other).isEmpty())
        }
    }
}
