package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.Refusal
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w320dp-h568dp-port-420dpi")
internal class QueueProblemBugsTest : StandInTest() {
    @Test
    fun `a long refusal leaves the message reachable`() = with(stage) {
        mac.thread("t", parts = line(Waiting("r2", "Check the changes")))
        mac.answers["queued-run.cancel"] = { throw Refusal("OrchestrationDispatchError", "Cannot remove this message. ".repeat(60)) }
        openQueue(host, 1)
        tap("Check the changes", long = true); until("the menu") { canTap("Remove") }; turn(500); tap("Remove")
        until("the refusal") { sees("Cannot remove") }; turn(500); readCard()
        assertTrue(place("Check the changes").height > 0 && whole("Check the changes"))
    }
}
