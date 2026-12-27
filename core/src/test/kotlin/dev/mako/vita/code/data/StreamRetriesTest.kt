package dev.mako.vita.code.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamRetriesTest {
    private var now = 5L

    @Test fun `a stream that keeps ending is asked for less and less often`() {
        val pauses = StreamPauses { now }
        val waits = List(9) { pauses.began(); now += 40; pauses.next() }
        assertEquals(listOf(250L, 500L, 1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 16_000L, 16_000L), waits)
        pauses.began(); now += StreamPauses.LastedMs
        assertEquals("one that lasted begins anew", 250L, pauses.next())
    }

    @Test fun `gaps in short order turn parts off and never loop without a pause`() {
        val gaps = TextGaps { now }
        assertTrue(gaps.deltas)
        assertEquals(0L, gaps.missed()); assertTrue(gaps.deltas)
        assertEquals(0L, gaps.missed()); assertFalse(gaps.deltas)
        assertEquals(listOf(250L, 500L, 1_000L, 2_000L, 4_000L, 8_000L, 16_000L, 16_000L), List(8) { gaps.missed() })
        now += TextGaps.ForgottenMs
        assertTrue("forgotten after a quiet minute", gaps.deltas)
        assertEquals(0L, gaps.missed()); assertTrue(gaps.deltas)
    }

    @Test fun `gaps far apart never turn parts off`() {
        val gaps = TextGaps { now }
        repeat(5) { assertEquals(0L, gaps.missed()); assertTrue(gaps.deltas); now += TextGaps.ForgottenMs }
    }
}
