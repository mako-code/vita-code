package dev.mako.vita.code.composer

import dev.mako.vita.protocol.Checkpoint
import dev.mako.vita.protocol.CheckpointFile
import dev.mako.vita.protocol.LatestMessage
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadFactsTest {
    private val thread = ThreadShell("t", "p", "Totals", ModelSelection("codex", "one"), createdAt = 0)

    @Test fun `an idle summary follows the account across model changes`() {
        val facts = ThreadFacts(shell = thread, compactTokens = 300_000)
        assertEquals(300_000L, facts.compactTokensFor(ModelSelection("codex", "two")))
        assertNull(facts.compactTokensFor(ModelSelection("other", "one")))
        assertNull(facts.compactTokensFor(null))
    }

    @Test fun `sidebar previews leave typing alone but changes to the task are observed`() {
        val active = thread.copy(activeRunId = "run", status = "running")
        val more = active.copy(updatedAt = 10, itemCount = 7, latestVisibleMessage = LatestMessage("a", "assistant", "Checking", 10))
        assertTrue(sameWritingState(active, more))
        assertFalse(sameWritingState(active, more.copy(modelSelection = ModelSelection("codex", "two"))))
        assertFalse(sameWritingState(active, more.copy(runtimeMode = "approval-required")))
        assertFalse(sameWritingState(active, more.copy(activeRunId = null, status = "completed")))
        assertFalse(sameWritingState(active, null))
        assertFalse(sameWritingState(active.copy(snoozedUntil = 42), more.copy(snoozedUntil = 42)))
    }

    private fun answer(label: String) = ThreadState(
        runs = listOf(Run("r", 1, "completed", requestedAt = 1)),
        messages = listOf(Message("a1", "assistant",
            "Before I go on I have two questions:\n\n1. Should the export use $label?\n2. Do you want a file per customer?",
            createdAt = 1, updatedAt = 2)),
    )

    @Test
    fun `a different answer can have the same message ID, length and timestamp`() {
        val first = answer("CSV")
        val second = answer("XML")
        assertEquals(first.messages.single().text.length, second.messages.single().text.length)
        val reader = ComposerHistory()
        val a = factsOf(first, thread, null, 2, reader).asked!!.questions.first().text
        val b = factsOf(second, thread, null, 2, reader).asked!!.questions.first().text
        assertNotEquals("answer choices must belong to this conversation", a, b)
        assertEquals(a.replace("CSV", "XML"), b)
    }

    @Test
    fun `streaming reuses history while edits, deleted messages and a change of author invalidate it`() {
        val history = ComposerHistory()
        fun read(messages: List<Message>) = factsOf(ThreadState(messages = messages), thread, null, 2, history)
        val prompts = List(48) { Message("m$it", "user", "prompt $it", createdAt = 1, updatedAt = 1) }
        val tail = Message("reply", "assistant", "a", streaming = true, createdAt = 2, updatedAt = 2)
        val first = read(prompts + tail)
        assertEquals((47 downTo 18).map { "prompt $it" }, first.history)
        val more = read(prompts + tail.copy(text = "abc"))
        assertSame(first.history, more.history)
        val older = prompts.toMutableList()
        older[17] = older[17].copy(text = "outside the last thirty")
        assertSame(first.history, read(older + tail).history)
        older[18] = older[18].copy(text = "prompt 19")
        assertEquals("outside the last thirty", read(older + tail).history.last())
        val edited = read(prompts.dropLast(1) + prompts.last().copy(text = "new") + tail)
        assertEquals("new", edited.history.first())
        assertEquals("prompt 47", first.history.first())
        val changed = read(listOf(tail.copy(role = "user", streaming = false)))
        assertEquals(listOf("a"), changed.history)
        assertTrue(read(listOf(tail)).history.isEmpty())
        assertFalse(read(emptyList()).canCompact)
    }

    @Test
    fun `file suggestions follow checkpoint replacement and rollback`() {
        val history = ComposerHistory()
        fun read(vararg names: String) = factsOf(ThreadState(checkpoints = names.mapIndexed { i, file ->
            Checkpoint("c$i", "scope", status = "completed", files = listOf(CheckpointFile(file)), capturedAt = 1)
        }), thread, null, 2, history).changed
        assertEquals(listOf("today", "tomorrow"), read("today", "tomorrow", "today"))
        assertEquals(listOf("yesterday"), read("yesterday"))
        assertTrue(read().isEmpty())
    }

    @Test
    fun `a restored thread keeps the most recent copy of a prompt and ignores delegated or automated messages`() {
        val original = Message("a", "user", "first", createdAt = 1, updatedAt = 1)
        val messages = listOf(original, original.copy(id = "b", text = "second"), original.copy(id = "c"),
            original.copy(id = "d", senderThreadId = "other", text = "a delegation"),
            original.copy(id = "e", text = "   "))
        val read = factsOf(ThreadState(messages = messages), thread, null, 2)
        assertEquals(listOf("first", "second"), read.history)
        assertTrue(read.canCompact)
    }
}
