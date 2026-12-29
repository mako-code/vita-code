package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

class ComputerAddressTest {
    private val first = SavedRoute("lan", "http://192.0.2.9:3773")
    private val active = SavedRoute("other", "https://user:example@computer.example/path?option=yes#fragment")
    private val relay = "https://relay.example/path?q=example"

    @Test fun `a connected relay wins over the active address and no route material is copied`() {
        val routes = listOf(first, active)
        assertEquals("https://relay.example/mcp", mcpAddress(routes + SavedRoute.Relay, active.id, relay))
        assertEquals("https://computer.example/mcp", mcpAddress(routes, active.id, relay))
        assertEquals("http://192.0.2.9:3773/mcp", mcpAddress(routes, null, null))
        assertNull(mcpAddress(listOf(SavedRoute.Relay, SavedRoute("old", "ssh://example.org")), null, "invalid"))
    }

    @Test fun `reset and long names respect the computer limit without half a character`() {
        assertEquals("", computerName("   "))
        assertEquals("Studio", computerName("  Studio "))
        val start = "A".repeat(63)
        assertEquals(start, computerName(start + "🌱"))
        assertEquals(start + "B", computerName(start + "BC"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h1600dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComputerIdentityTest {
    private val computer = ToolMac(more = """{"environmentName":"","environmentIcon":null}""")
    private val mac = computer.mac
    private val update = "server.updateSettings"
    private lateinit var screen: ToolStage

    private fun open(write: Boolean = true): ToolStage {
        if (!write) mac.scopes = listOf(Scope.OrchestrationRead.wire)
        mac.config = JsonObject(mac.config + json("""{"environment":{"capabilities":{"environmentName":true,"environmentIcon":true}}}"""))
        mac.answers[update] = { params ->
            val next = JsonObject(mac.config["settings"].obj()!! + params["patch"].obj()!!)
            mac.config = JsonObject(mac.config + ("settings" to next))
            next
        }
        screen = ToolStage("/${SettingsPages.Computer}${mac.id}#${Spot.MachineName.name}", computer)
        return screen
    }

    @After fun end() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `editing is explicit, trims, and saves only the name`() {
        with(open()) {
            until("name") { row("Computer name") != null }
            touch("Computer name")
            type("Computer name", "   Upstairs   ")
            assertTrue(mac.asked(update).isEmpty())
            touch("Save")
            until("saved") { mac.asked(update).isNotEmpty() && field("Computer name") == null }
            assertEquals(listOf(json("""{"patch":{"environmentName":"Upstairs"}}""")), mac.asked(update))
        }
    }

    @Test fun `a new policy closes editing before the draft can go out`() {
        with(open()) {
            until("name") { row("Computer name") != null }
            touch("Computer name")
            type("Computer name", "New")
            mac.config = JsonObject(mac.config + json("""{"managedPolicy":{"organization":"Studio","lockedSettings":["environmentName"]}}"""))
            until("locked") { says("Managed by Studio") && field("Computer name") == null }
            assertTrue(mac.asked(update).isEmpty())
        }
    }

    @Test fun `a read only phone can still see the name and icon`() {
        with(open(false)) {
            until("read only") { says("This phone can’t change settings") }
            assertTrue(says("Computer name") && says("Computer icon"))
            assertNull(field("Computer name"))
            assertTrue(mac.asked(update).isEmpty())
        }
    }
}
