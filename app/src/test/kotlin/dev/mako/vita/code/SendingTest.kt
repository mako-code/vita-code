package dev.mako.vita.code

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What was written leaves the bar and stands in the conversation. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendingTest {
    @Test
    fun `a message is in the conversation at once, and the field is empty for the next one`() = workday().use { mac ->
        with(Phone()) {
            val host = join(mac)
            follow("vitacode://threads/${host.id}/done")
            until("the message box", 8_000) { hears("Ask anything") }; turn(500)
            type("Now the same for the settings page, and measure it on the phone")
            turn(300); shot("send-0")
            tap("Send", wait = 0)
            repeat(12) { turn(16); if (it % 2 == 0) shot("send-${1 + it / 2}") }
            until("the message", 8_000) { spoken().any { "Now the same for the settings page" in it } && hears("Ask anything") || hears("Reply") }
            turn(900); shot("send-9")
            assertEquals("once, and not in the field any more: ${spoken()}", 1, spoken().count { "Now the same for the settings page" in it })
            assertTrue("it went to the computer", mac.calls.any { "message.dispatch" in it.method || "message.dispatch" in it.payload.toString() } || graph.outbox.entries.value.isNotEmpty())
            end()
        }
    }
}
