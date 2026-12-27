package dev.mako.vita.code.data

import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.RuntimeRequest
import dev.mako.vita.protocol.ThreadState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadSavesTest {
    @Test fun `reading an offline copy and connecting cost no write but history does`() {
        val saves = ThreadSaves()
        assertFalse(saves.changed(ThreadState()))
        val copy = ThreadState(sequence = 1, historyCursor = "older")
        saves.loaded(copy)
        assertFalse(saves.changed(copy))
        val online = copy.copy(live = true)
        assertFalse(saves.changed(online))
        assertTrue(saves.changed(online.copy(historyCursor = null)))
        assertTrue(saves.changed(online.copy(resumes = false)))
    }

    @Test fun `a continuous stream is saved within thirty seconds and leaving the app brings that forward`() {
        val saves = ThreadSaves()
        val running = ThreadState(sequence = 1, runs = listOf(Run("one", 1, "running", requestedAt = 0)))
        for (now in 0L..30_000L step 500L) {
            assertEquals(minOf(2_500L, 30_000L - now), saves.waitMs(running, now))
        }
        saves.written(running, 30_000L)
        assertEquals(29_000L, saves.waitMs(running, 31_000L))
        assertEquals(2_500L, saves.waitMs(running, 32_000L, awake = false))
        assertEquals(500L, saves.waitMs(running, 34_000L, awake = false))
        assertEquals(0L, saves.waitMs(running, 35_000L, awake = false))
    }

    @Test fun `short pauses in a run share a write and finishing stops the wait`() {
        val saves = ThreadSaves()
        val run = Run("one", 1, "running", requestedAt = 0)
        val first = ThreadState(sequence = 1, runs = listOf(run))
        assertEquals(2_500L, saves.waitMs(first, 0))
        saves.written(first, 2_500L)
        for (i in 1..10L) {
            val at = i * 3_000
            val next = first.copy(sequence = i + 1)
            assertEquals(32_500L, at + saves.waitMs(next, at))
            assertTrue("closing the chat must still flush", saves.changed(next))
        }
        val question = RuntimeRequest("q", "approval", "pending", createdAt = 1)
        assertEquals(2_500L, saves.waitMs(first.copy(requests = listOf(question)), 4_000))
        for (next in listOf(run.copy(status = "completed"), run.copy(status = "waiting"), run.copy(id = "two"))) {
            assertEquals(2_500L, saves.waitMs(first.copy(runs = listOf(next)), 4_000))
        }
    }
}
