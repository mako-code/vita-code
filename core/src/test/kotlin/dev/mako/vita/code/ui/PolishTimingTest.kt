package dev.mako.vita.code.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PolishTimingTest {
    @Test
    fun `lines form one after the other, never backwards, and all are there at the end`() {
        for (lines in listOf(1, 2, 5, 40)) {
            for (line in 0 until lines) {
                val way = (0..100).map { PolishTiming.formed(it / 100f, line, lines) }
                assertEquals(0f, way.first(), 0.001f)
                assertEquals(1f, way.last(), 0f)
                assertTrue("line $line of $lines", way.zipWithNext().all { (a, b) -> b >= a })
            }
            for (step in 0..100) {
                val shown = List(lines) { PolishTiming.formed(step / 100f, it, lines) }
                assertTrue("from top to bottom", shown.zipWithNext().all { (above, below) -> above >= below })
            }
        }
    }

    @Test
    fun `the whole answer takes about 900 ms, and a long one hardly more`() {
        val short = PolishTiming.Out + PolishTiming.arrival(3)
        val long = PolishTiming.Out + PolishTiming.arrival(200)
        assertTrue("$short", short in 750f..950f)
        assertTrue("$long", long in short..1_200f)
        assertEquals(300f, PolishTiming.UndoOut + PolishTiming.UndoIn, 0f)
    }

    @Test
    fun `no pass of light looks like the one before`() {
        val passes = List(50) { PolishTiming.light(it) }
        assertTrue(passes.zipWithNext().all { (a, b) -> a.endFirst != b.endFirst && kotlin.math.abs(a.wide - b.wide) > 0.03f && kotlin.math.abs(a.slant - b.slant) > 0.02f })
        assertTrue(passes.all { it.wide in 0.5f..1f && it.slant in 0.1f..0.45f })
    }
}
