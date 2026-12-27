package dev.mako.vita.code

import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DoubledMessageTest : SendStays() {
    @Test fun `a message that a computer tells twice stands in its chat once, and the report says so`() = phone { _, talks ->
        val host = graph.environments.connections.value!!.first()
        val talk = talks.talk("d", "Told twice").apply { turn("Before", "Yes."); tell() }
        follow("vitacode://threads/${host.id}/d"); until("the chat") { hears("Yes.") }; turn(900)
        // Two entries that carry one message, as after a steer that was told anew.
        synchronized(talk) { talk.starts(); talk.said("The same words", "m-same"); talk.said("The same words", "m-same", "steer"); talk.answers("Only once."); talk.ends(); talk.tell() }
        until("the answer") { hears("Only once.") }; turn(1_500)
        assertEquals("d", (workspace.front as? Route.Thread)?.threadId); assertEquals("${spoken()}", 1, bubbles("The same words"))
        // The computer told of the message twice, and of its place in the chat, too.
        val kept = CrashLog.read(app).filter { "DoubledKey" in it.message }
        assertEquals(setOf("DoubledKey: Two of the lines of a chat had the same key, so one was left out" to "", "DoubledKey: Two of the messages had the same key, so one was left out" to ""), kept.map { it.message to it.wentOn }.toSet())
        assertTrue("nothing of what was written is in it: $kept", "same words" !in "$kept" && "m-same" !in "$kept")
    }
}
