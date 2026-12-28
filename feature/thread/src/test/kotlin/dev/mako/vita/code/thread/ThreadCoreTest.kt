package dev.mako.vita.code.thread

import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnItem
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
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

    @Test
    fun `a streaming reply keeps the completion index until a linked result changes`() {
        fun result(id: String, kind: String = "delegated_task") = TurnItem(
            "notice-$id", "notification", "t", "r", ordinal = 1, updatedAt = 1, status = "completed",
            outcome = "completed", source = buildJsonObject { put("kind", kind); put("childThreadId", id) },
        )
        val first = result("one")
        val second = result("two", "subagent")
        val other = result("three", "background")
        val state = ThreadState(sequence = 1, items = listOf(first, other, second))
        val core = ThreadCore().next(state)
        assertEquals(mapOf("one" to first, "two" to second), core.notices)

        val streaming = state.copy(
            items = state.items + first.copy(type = "assistant_message", text = "Reading…"),
            runs = listOf(Run("r", 1, "running", requestedAt = 1)),
        )
        val next = core.next(streaming)
        assertSame(core.notices, next.notices)
        val changed = first.copy(id = "retry", outcome = "failed", updatedAt = 3)
        val retry = next.next(streaming.copy(items = streaming.items + changed))
        assertEquals(mapOf("one" to changed, "two" to second), retry.notices)
        assertEquals(mapOf("two" to second), retry.next(state.copy(items = listOf(second))).notices)
        assertTrue(core.next(state.copy(items = listOf(other))).notices.isEmpty())
    }
}
