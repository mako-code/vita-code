package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextWindowTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!
    private fun summary(at: Long, after: Long) =
        TurnItem("c$at", "compaction", "t", ordinal = at, status = "completed", updatedAt = at, afterTokenCount = after)

    @Test
    fun `older history appended after a summary cannot replace its count`() {
        val turn = json("""{"providerThreadId":"p","tokenUsage":{"usedTokens":80,"maxTokens":100,"updatedAt":"1970-01-01T00:00:00.010Z"}}""")
        val state = ThreadState(thread = json("""{"activeProviderThreadId":"p"}"""), providerTurns = listOf(turn))
        val newer = summary(30, 0)
        val older = summary(20, 12).copy(completedAt = 20, updatedAt = 40)
        val history = TokenHistory()
        assertEquals(ContextWindow(80, 100), state.copy(items = listOf(summary(10, 5))).contextWindow(history))
        assertEquals(ContextWindow(0, 100), state.copy(items = listOf(newer, older)).contextWindow(history))
        assertEquals(ContextWindow(0, 100), state.copy(items = listOf(older, newer)).contextWindow())
    }

    @Test
    fun `only completed summaries with valid counts can replace a report`() {
        val invalid = listOf(
            summary(3, -1), summary(4, 4).copy(beforeTokenCount = -1), summary(5, 5).copy(afterTokenCount = null),
            summary(6, 6).copy(status = "failed"), summary(7, 7).copy(status = "waiting"), summary(8, 8).copy(type = "handoff"),
        )
        val state = ThreadState(thread = json("""{"activeProviderThreadId":"p"}"""), items = invalid)
        assertNull(state.contextWindow())
        val provider = json("""{"id":"p","contextUsage":{"usedTokens":70,"maxTokens":100}}""")
        assertEquals(ContextWindow(70, 100), state.copy(providerThreads = listOf(provider)).contextWindow())
        assertEquals(ContextWindow(15, null), state.copy(items = listOf(summary(2, 15)) + invalid).contextWindow())
    }

    @Test
    fun `rollback and switching provider invalidate summaries while unknown owners remain usable`() {
        val history = TokenHistory()
        val run = Run("r", 1, "completed", requestedAt = 0, providerThreadId = "p")
        val state = ThreadState(
            thread = json("""{"activeProviderThreadId":"p"}"""), runs = listOf(run),
            items = listOf(summary(1, 10), summary(2, 20).copy(providerThreadId = "q"), summary(3, 30).copy(runId = "r")),
        )
        assertEquals(30L, state.contextWindow(history)?.used)
        assertEquals(10L, state.copy(runs = listOf(run.copy(status = "rolled_back"))).contextWindow(history)?.used)
        assertEquals(20L, state.copy(thread = json("""{"activeProviderThreadId":"q"}""")).contextWindow(history)?.used)
        assertEquals(30L, state.contextWindow(history)?.used)
    }

    @Test
    fun `a summary belongs to its provider turn's conversation once that turn arrives`() {
        val history = TokenHistory()
        val current = json("""{"id":"one","providerThreadId":"p","tokenUsage":{"usedTokens":80,"maxTokens":100,"updatedAt":"1970-01-01T00:00:00.010Z"}}""")
        val other = json("""{"id":"two","providerThreadId":"q"}""")
        val state = ThreadState(
            thread = json("""{"activeProviderThreadId":"p"}"""), providerTurns = listOf(current),
            items = listOf(summary(20, 12).copy(providerTurnId = "two")),
        )
        assertEquals(ContextWindow(12, 100), state.contextWindow(history))
        val loaded = state.copy(providerTurns = listOf(current, other))
        assertEquals(ContextWindow(80, 100), loaded.contextWindow(history))
        assertEquals(ContextWindow(12, null), loaded.copy(thread = json("""{"activeProviderThreadId":"q"}""")).contextWindow(history))
    }

    @Test
    fun `rollback ignores usage linked only by the attempt's provider turn id`() {
        val history = TokenHistory()
        val run = Run("r", 1, "rolled_back", requestedAt = 0)
        val attempt = RunAttempt("a", "r", status = "completed")
        val state = ThreadState(
            thread = json("""{"activeProviderThreadId":"p"}"""), runs = listOf(run), attempts = listOf(attempt),
            providerTurns = listOf(
                json("""{"id":"one","providerThreadId":"p","tokenUsage":{"usedTokens":40,"updatedAt":"1970-01-01T00:00:00.010Z"}}"""),
                json("""{"id":"two","providerThreadId":"p","tokenUsage":{"usedTokens":80,"updatedAt":"1970-01-01T00:00:00.020Z"}}"""),
            ),
        )
        assertEquals(80L, state.contextWindow(history)?.used)
        val linked = state.copy(attempts = listOf(attempt.copy(providerTurnId = "two")))
        assertEquals(40L, linked.contextWindow(history)?.used)
        assertEquals(80L, linked.copy(runs = listOf(run.copy(status = "completed"))).contextWindow(history)?.used)
    }

    @Test
    fun `the composer stays busy through pending running and waiting compactions`() {
        val run = Run("r", 1, "starting", userMessageId = "m", requestedAt = 0)
        val state = ThreadState(runs = listOf(run))
        val command = state.copy(messages = listOf(Message("m", "user", "/compact", createdAt = 0, updatedAt = 0)))
        val item = summary(1, 10).copy(runId = run.id)
        assertTrue(command.control().compacting)
        for (status in listOf("pending", "running", "waiting")) {
            val items = listOf(item.copy(status = status))
            for (base in listOf(state, command)) {
                val control = base.copy(items = items).control()
                assertTrue(status, control.compacting)
                assertFalse(status, control.canSteer)
            }
        }
        for (status in listOf("completed", "failed", "cancelled", "interrupted")) {
            val control = command.copy(items = listOf(item.copy(status = status))).control()
            assertFalse(status, control.compacting)
            assertTrue(status, control.canSteer)
        }
    }
}
