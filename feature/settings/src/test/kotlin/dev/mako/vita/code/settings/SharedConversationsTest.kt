package dev.mako.vita.code.settings

import dev.mako.vita.code.data.EnvironmentConnection.PermissionCheck
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.str
import java.time.Instant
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
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h1600dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SharedConversationsTest {
    private val computer = ToolMac()
    private val main = computer.mac
    private val other = StandInMac(id = "shop-laptop", label = "Laptop")
    private lateinit var screen: ToolStage
    private val list = "guestShare.list"
    private val close = "thread.guest-share.close"

    private fun share(thread: String, id: String, title: String, guest: String? = null, more: String = ""","expiresAt":"2099-03-19T13:00:00.000Z"""") =
        """{"threadId":"$thread","shareId":"$id","title":"$title","guestName":${guest?.let { "\"$it\"" }}$more}"""

    private fun lists(machine: StandInMac, vararg shares: String) {
        machine.answers[list] = { json("""{"shares":[${shares.joinToString(",")}]}""") }
    }

    private fun serve(machine: StandInMac, vararg shares: String, supported: Boolean = true) {
        machine.scopes = listOf(Scope.OrchestrationRead.wire, Scope.OrchestrationOperate.wire)
        machine.config = JsonObject(machine.config + json("""{"environment":{"capabilities":{"guestShareList":$supported}}}"""))
        lists(machine, *shares)
    }

    private fun open(both: Boolean = false): ToolStage {
        screen = ToolStage("/${SettingsPages.Access}", computer, environmentId = if (both) null else main.id, more = {
            if (both) follows(other, "Laptop", append = true)
        })
        return screen
    }

    @After fun end() {
        if (::screen.isInitialized) screen.end()
        computer.close()
        other.close()
    }

    @Test fun `links of all computers stand together, and only the confirmed one is closed`() {
        serve(main, share("t1", "one", "Fix the login", "Ana"))
        serve(other, share("t2", "two", "Write the docs"))
        other.answers[close] = { lists(other); other.receipt() }
        with(open(both = true)) {
            until("both links") { row("Fix the login") != null && row("Write the docs") != null }
            assertTrue(says("Ana is a guest") && says("Guest link not used yet"))
            page.shot("shared-overview")
            touch("Write the docs")
            touch("Stop sharing")
            assertTrue("the question names both", says("“Write the docs” on Laptop"))
            touch("Cancel")
            assertTrue(other.asked(close).isEmpty())
            touch("Write the docs")
            touch("Stop sharing")
            touch("Stop sharing")
            until("closed") { row("Write the docs") == null && "Sharing stopped" in Nowhere.said }
            val sent = other.asked(close).single()
            assertEquals("t2" to "two", sent["threadId"].str() to sent["shareId"].str())
            assertTrue(main.asked(close).isEmpty())
            assertNotNull(row("Fix the login"))
        }
    }

    @Test fun `a link that was replaced while confirming is left alone`() {
        serve(main, share("t1", "one", "Fix the login"))
        with(open()) {
            until("the link") { row("Fix the login") != null }
            touch("Fix the login")
            touch("Stop sharing")
            val before = main.asked(list).size
            page.away { lists(main, share("t1", "newer", "Fix the login", "Ben")) }
            until("the new link") { main.asked(list).size > before && says("Ben is a guest") }
            touch("Stop sharing")
            until("told") { Nowhere.said.any { "nothing was stopped" in it } }
            assertTrue(main.asked(close).isEmpty())
            assertNotNull(row("Fix the login"))
        }
    }

    @Test fun `a phone that lost the right while confirming sends nothing`() {
        serve(main, share("t1", "one", "Fix the login"))
        with(open()) {
            until("the link") { row("Fix the login") != null }
            touch("Fix the login")
            touch("Stop sharing")
            main.config = JsonObject(main.config + json("""{"environment":{"capabilities":{}}}"""))
            until("the list is gone") { !says("Shared conversations") && row("Fix the login") == null }
            touch("Stop sharing")
            until("told") { Nowhere.said.any { "nothing was stopped" in it } }
            assertTrue(main.asked(close).isEmpty())
        }
    }

    @Test fun `a refused stop keeps the link and says so`() {
        serve(main, share("t1", "one", "Fix the login"))
        main.answers[close] = { throw Refusal("OrchestrationDispatchError", "No") }
        with(open()) {
            until("the link") { row("Fix the login") != null }
            touch("Fix the login")
            touch("Stop sharing")
            touch("Stop sharing")
            until("the problem") { says("Couldn’t confirm that sharing “Fix the login”") }
            assertNotNull(row("Fix the login"))
            assertEquals("never sent again by itself", 1, main.asked(close).size)
            assertFalse("Sharing stopped" in Nowhere.said)
        }
    }

    @Test fun `a stop whose answer was lost counts once the list confirms it`() {
        serve(main, share("t1", "one", "Fix the login"))
        main.answers[close] = { lists(main); throw Refusal("OrchestrationDispatchError", "Lost") }
        with(open()) {
            until("the link") { row("Fix the login") != null }
            touch("Fix the login")
            touch("Stop sharing")
            touch("Stop sharing")
            until("closed") { "Sharing stopped" in Nowhere.said && says("No guest links are open") }
            assertFalse(says("Couldn’t confirm"))
        }
    }

    @Test fun `a list that cannot be read is no empty list, and can be tried again`() {
        serve(main)
        main.answers[list] = { throw Refusal("OrchestrationV2GetShellSnapshotError", "Failed to load shared threads") }
        with(open()) {
            until("the failure") { row(StandInMac.Label) != null && says("Couldn’t load shared conversations") }
            assertFalse(says("No guest links are open"))
            lists(main)
            touch(StandInMac.Label)
            until("empty") { says("No guest links are open") && !says("Couldn’t load") }
        }
    }

    @Test fun `an older computer is named and never asked`() {
        serve(main)
        serve(other, share("t2", "two", "Write the docs"), supported = false)
        with(open(both = true)) {
            until("both states") { says("No guest links are open") && says("Update T3 Code to see guest links: Laptop") }
            assertTrue(other.asked(list).isEmpty())
            assertFalse(says("Write the docs"))
        }
    }

    @Test fun `without the right to read nothing is asked, and without the right to act nothing can be stopped`() {
        serve(main, share("t1", "one", "Fix the login"))
        serve(other, share("t2", "two", "Write the docs"))
        main.scopes = listOf(Scope.OrchestrationRead.wire)
        other.scopes = listOf(Scope.AccessRead.wire)
        with(open(both = true)) {
            until("both states") { row("Fix the login") != null && says("This phone can’t see conversations on: Laptop") }
            assertTrue(other.asked(list).isEmpty())
            touch("Fix the login")
            assertNull(row("Stop sharing"))
            assertTrue(says("This phone can’t stop sharing"))
            touch("Open conversation")
            assertEquals(Route.Thread(main.id, "t1", "Fix the login"), Nowhere.opened.last())
        }
    }

    @Test fun `each reason not to ask has its own state`() {
        serve(main)
        with(open()) {
            until("read") { says("No guest links are open") }
            val machine = SettingsScope.of(page.graph).state.value.machines.single()
            assertEquals(SharedState.Readable, machine.sharedState(PermissionCheck.Idle))
            assertEquals(SharedState.Offline, machine.copy(link = Link.Off).sharedState(PermissionCheck.Idle))
            assertEquals(SharedState.Checking, machine.copy(link = Link.Connecting).sharedState(PermissionCheck.Idle))
            assertEquals(SharedState.Checking, machine.copy(granted = null).sharedState(PermissionCheck.Idle))
            assertEquals(SharedState.Unchecked, machine.copy(granted = null).sharedState(PermissionCheck.Failed))
            assertEquals(SharedState.Denied, machine.copy(granted = emptySet()).sharedState(PermissionCheck.Idle))
        }
    }

    @Test fun `times follow this phone, and an entry without its ids fails the list`() {
        val end = Instant.parse("2099-03-19T13:00:00.000Z").toEpochMilli()
        val read = readShares(json("""{"shares":[${share("t", "s", "A", "Ana")},${share("u", "r", "", more = "")}]}"""), ahead = 5_000)
        assertEquals(listOf(end - 5_000, null), read.map { it.endsAt })
        assertEquals(listOf("Ana", null), read.map { it.guest })
        assertTrue(runCatching { readShares(json("{}"), 0) }.isFailure)
        assertTrue(runCatching { readShares(json("""{"shares":[{"threadId":"t","title":"A"}]}"""), 0) }.isFailure)
    }
}
