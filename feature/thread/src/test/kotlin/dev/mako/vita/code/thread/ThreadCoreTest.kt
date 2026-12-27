package dev.mako.vita.code.thread

import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.ThreadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class ThreadCoreTest {
    @Test
    fun `streaming and message edits keep the sent times while an import or a deletion updates them`() {
        val first = Message("q", "user", "Which file?", createdAt = 1, updatedAt = 1)
        val reply = Message("a", "assistant", "Main", streaming = true, createdAt = 2, updatedAt = 2)
        val state = ThreadState(sequence = 1, messages = listOf(first, reply))
        val core = ThreadCore().next(state)
        assertEquals(mapOf("q" to 1L), core.sent)
        assertSame(core, core.next(state.copy(messages = listOf(first, reply.copy(text = "Main.kt")))))
        assertSame(core, core.next(state.copy(messages = listOf(first.copy(text = "Which?"), reply))))
        val run = Run("r", 1, "completed", requestedAt = 1)
        val done = core.next(state.copy(runs = listOf(run)))
        assertSame(core.sent, done.sent)
        assertEquals(listOf(run), done.runs)
        assertEquals(mapOf("q" to 3L), done.next(state.copy(messages = listOf(first.copy(createdAt = 3)))).sent)
        assertEquals(mapOf("q" to 1L, "a" to 2L), done.next(state.copy(messages = listOf(first, reply.copy(role = "user")))).sent)
        assertEquals(emptyMap<String, Long>(), done.next(state.copy(messages = listOf(reply))).sent)
    }
}
