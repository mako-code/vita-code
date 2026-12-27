package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConnectClockTest {
    @Test
    fun `clocks that agree stay equal and others are corrected`() {
        val clock = ServerClock()
        assertEquals(500, clock.at(500))
        clock.record(server = 1_050, asked = 1_000, received = 1_100)
        assertEquals(0L, clock.offset)
        clock.record(9_000, 1_000, 1_100)
        assertEquals(7_900L, clock.offset)
        clock.record(200, 1_000, 1_100)
        assertEquals(-800L, clock.offset)
        assertEquals(1_200, clock.at(2_000))
    }

    @Test
    fun `a later stamp raises a stale offset and never lowers it`() {
        val clock = ServerClock()
        clock.observe(9_000, 1_000)
        assertNull("nothing to correct yet", clock.offset)
        clock.record(200, 1_000, 1_100)
        clock.observe(1_900, 2_000)
        assertEquals(-100L, clock.offset)
        clock.observe(1_000, 3_000)
        assertEquals(-100L, clock.offset)
    }
}
