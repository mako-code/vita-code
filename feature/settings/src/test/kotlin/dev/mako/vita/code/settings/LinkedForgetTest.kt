package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LinkedForgetTest {
    private val computer = ToolMac()
    private val mac = computer.mac
    private lateinit var screen: ToolStage
    private val list = "peerLinks.list"
    private val unlink = "peerLinks.unlink"

    /** This phone does not know the office computer, so its row connects and its dots lead to the link. */
    private val dots = "Details for Office Mac"

    private fun link(at: String = "2026-12-01T09:00:00.000Z", status: String = "reachable") =
        """{"environmentId":"office","label":"Office Mac","urls":["https://office.example:3773"],"access":"read-only","linkedAt":"$at",
            "expiresAt":"2099-12-01T09:00:00.000Z","lastReachedAt":null,"lastError":null,"status":"$status"}"""

    private fun lists(vararg links: String) {
        mac.answers[list] = { json("""{"links":[${links.joinToString(",")}]}""") }
    }

    private fun open(vararg links: String = arrayOf(link())): ToolStage {
        mac.config = JsonObject(mac.config + json("""{"environment":{"capabilities":{"peerLinks":true}}}"""))
        lists(*links)
        screen = ToolStage("/${SettingsPages.Computer}${mac.id}#${Spot.MachineLinked.name}", computer)
        return screen
    }

    @After fun end() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `a link is forgotten only after the question`() {
        mac.answers[unlink] = { lists(); json("""{"removed":true,"endedThere":true}""") }
        with(open()) {
            until("the link") { row(dots) != null }
            touch(dots)
            assertTrue(says("https://office.example:3773"))
            assertTrue(nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) == "Read only" })
            page.shot("linked-details")
            touch("Forget")
            assertTrue(says("Forget Office Mac?"))
            touch("Cancel")
            assertTrue(mac.asked(unlink).isEmpty())
            touch(dots)
            touch("Forget")
            touch("Forget")
            until("gone") { row(dots) == null && "Link to Office Mac forgotten" in Nowhere.said }
            assertEquals(listOf(json("""{"environmentId":"office"}""")), mac.asked(unlink))
        }
    }

    @Test fun `it says where the session may still be open`() {
        // Older computers leave the second answer out.
        mac.answers[unlink] = { lists(); json("""{"removed":true}""") }
        with(open()) {
            until("the link") { row(dots) != null }
            touch(dots)
            touch("Forget")
            touch("Forget")
            until("the notice") { says("Office Mac didn’t confirm") }
            assertNull(row(dots))
        }
    }

    @Test fun `a refusal keeps the link and gives the reason`() {
        mac.answers[unlink] = { throw Refusal("PeerLinkError", "The link could not be changed.") }
        with(open()) {
            until("the link") { row(dots) != null }
            touch(dots)
            touch("Forget")
            touch("Forget")
            until("the problem") { says("Couldn’t confirm that the link to Office Mac") && says("The link could not be changed.") }
            until("read again") { row(dots) != null }
            assertEquals(1, mac.asked(unlink).size)
        }
    }

    @Test fun `a link made anew while confirming is another one`() {
        with(open()) {
            until("the link") { row(dots) != null }
            touch(dots)
            touch("Forget")
            // The page stays in the foreground and still has the original list.
            lists(link(at = "2026-12-30T09:00:00.000Z"))
            touch("Forget")
            until("told") { Nowhere.said.any { "nothing was forgotten" in it } }
            assertTrue(mac.asked(unlink).isEmpty())
        }
    }

    @Test fun `a failed refresh cannot unlink from stale details`() {
        with(open()) {
            until("listed") { row(dots) != null }
            touch(dots)
            touch("Forget")
            mac.answers[list] = { throw Refusal("PeerLinkError", "Offline") }
            touch("Forget")
            until("explained") { Nowhere.said.any { "nothing was forgotten" in it } }
            assertTrue(mac.asked(unlink).isEmpty())
        }
    }

    @Test fun `a phone that may only look cannot forget`() {
        mac.scopes = listOf(Scope.OrchestrationRead.wire, Scope.AccessRead.wire)
        with(open()) {
            until("the link") { row(dots) != null }
            touch(dots)
            assertTrue(says("Reachable"))
            assertNull(row("Forget"))
        }
    }

    @Test fun `an expired link can be forgotten from its row`() {
        with(open(link(status = "expired"))) {
            until("the link") { row("Office Mac") != null }
            assertNull(row(dots))
            touch("Office Mac")
            assertNotNull(row("Forget"))
        }
    }

    @Test fun `links that cannot be read can be tried again`() {
        val stage = open()
        mac.answers[list] = { throw Refusal("PeerLinkError", "Storage") }
        with(stage) {
            page.away { }
            until("the failure") { row("Couldn’t load linked computers") != null }
            lists(link())
            touch("Couldn’t load linked computers")
            until("the link") { row(dots) != null && !says("Couldn’t load linked computers") }
            assertFalse(says("Couldn’t confirm"))
        }
    }
}
