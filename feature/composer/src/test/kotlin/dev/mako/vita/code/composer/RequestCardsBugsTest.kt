package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertTrue
import org.junit.Test

internal class RequestCardsBugsTest : WritingTest() {
    @Test
    fun `a long error still lets me decline the move`() = with(stage) {
        mac.answers["threadHandoff.options"] = { throw Refusal("OrchestrationDispatchError", "Cannot move this thread.\n".repeat(32) + "Try again later.") }
        mac.answers["threadHandoff.cancel"] = { json("{}") }
        val item = """{"id":"h1","type":"handoff_request","threadId":"v","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","handoffStatus":"pending"}"""
        mac.thread("v", parts = """{${StandInMac.Running},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"v","sourceItemId":"h1","item":$item}]}""")
        thread(host, "v"); until("the error") { sees("Try again later.") }; turn(700)
        assertTrue("the error scrolls", lies("Try again later.").height > place("Try again later.").height)
        readCard()
        assertTrue("the end is visible", lies("Try again later.").bottom <= place("Try again later.").bottom + 1)
        assertTrue(whole("Stay here") && whole("Move"))
        tap("Stay here"); until("the move is declined") { mac.asked("threadHandoff.cancel").size == 1 }
    }
}

internal class LinkRequestCardsBugsTest : WritingTest() {
    @Test
    fun `a link request follows the other computer going offline and returning`() = with(stage) {
        StandInMac(id = "stand-in-2").use { other ->
            val peer = connect(other)
            val item = """{"id":"l1","type":"link_request","linkStatus":"pending","threadId":"v","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","environmentId":"${peer.id}"}"""
            mac.thread("v", parts = """{${StandInMac.Running},"visibleTurnItems":[{"visibility":"local","sourceThreadId":"v","sourceItemId":"l1","item":$item}]}""")
            thread(host, "v"); until("the local address") { sees("Has no address other computers can reach") }; turn(700)
            pretend<Link>(peer, "_link") { Link.Off }
            assertTrue(sees("Not connected"))
            pretend<Link>(peer, "_link") { Link.Online }
            assertTrue(sees("Has no address other computers can reach"))
        }
    }
}
