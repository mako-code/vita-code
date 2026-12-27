package dev.mako.vita.code.composer

import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class QueueBugsTest : StandInTest() {
    @Test
    fun `a long paused queue leaves room to resume`() = with(stage) {
        val messages = (2..13).map { Waiting("r$it", "Message $it") }
        mac.thread("t", parts = line(*messages.toTypedArray(), runs = false, held = true))
        thread(host, "t"); until("the paused queue") { sees("Queue paused") }; tap("Show"); turn(700)
        assertTrue("Resume queue is visible", place("Resume queue").height > 0 && whole("Resume queue"))
        readCard()
        assertTrue(whole("Message 13") && whole("Resume queue"))
    }
}
