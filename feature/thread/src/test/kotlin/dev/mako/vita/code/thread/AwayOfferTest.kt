package dev.mako.vita.code.thread

import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ThreadShell
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AwayOfferTest {
    private val hour = 3_600_000L
    private val now = 100 * hour
    private val thread = ThreadShell("t", "p", "x", ModelSelection("i", "m"), createdAt = 0, itemCount = 80, lastVisitedAt = now - 5 * hour, latestRunCompletedAt = now - hour)

    @Test
    fun `it is offered after hours away from a long thread in which something happened`() {
        assertTrue(missedMuch(thread, now))
        assertFalse("just here", missedMuch(thread.copy(lastVisitedAt = now - 2 * hour), now))
        assertFalse("nothing new", missedMuch(thread.copy(latestRunCompletedAt = now - 6 * hour), now))
        assertFalse("short", missedMuch(thread.copy(itemCount = 12), now))
        assertFalse("never seen", missedMuch(thread.copy(lastVisitedAt = null), now))
    }
}
