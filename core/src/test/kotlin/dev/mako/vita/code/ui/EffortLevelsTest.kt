package dev.mako.vita.code.ui

import dev.mako.vita.code.ui.effort.EffortLevel
import dev.mako.vita.code.ui.effort.LeastEnergy
import dev.mako.vita.code.ui.effort.energyAt
import dev.mako.vita.code.ui.effort.giveWay
import dev.mako.vita.code.ui.effort.nearest
import dev.mako.vita.code.ui.effort.endlessAt
import dev.mako.vita.code.ui.effort.shareAt
import dev.mako.vita.code.ui.effort.shareOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EffortLevelsTest {
    private fun levels(count: Int, endless: Boolean = false) = List(count) { EffortLevel("$it", "Level $it") } + if (endless) listOf(EffortLevel("on", "Keep going", endless = true)) else emptyList()

    @Test
    fun `strength rises evenly from calm to full, for two levels and for eight`() {
        for (count in listOf(2, 5, 8)) {
            val levels = levels(count)
            val steps = levels.indices.map { levels.energyAt(it.toFloat()) }
            assertEquals(LeastEnergy, steps.first(), 0.001f)
            assertEquals(1f, steps.last(), 0.001f)
            assertTrue("$steps", steps.zipWithNext().all { (a, b) -> b > a })
        }
    }

    @Test
    fun `the endless level is a ring at full strength, and no other one is`() {
        val levels = levels(5, endless = true)
        assertEquals(1f, levels.energyAt(4f), 0.001f)
        assertEquals(1f, levels.energyAt(5f), 0.001f)
        assertEquals(0f, levels.endlessAt(4f), 0.001f)
        assertEquals(1f, levels.endlessAt(5f), 0.001f)
        assertTrue(levels.endlessAt(4.5f) in 0.3f..0.7f)
        assertEquals(0f, levels(8).endlessAt(7f), 0.001f)
    }

    @Test
    fun `one level or none is no slider and no crash`() {
        assertEquals(0, emptyList<EffortLevel>().nearest(0.7f))
        assertEquals(0, levels(1).nearest(1f))
        assertTrue(levels(1).energyAt(0f) in 0.4f..0.7f)
        assertTrue(emptyList<EffortLevel>().energyAt(0f).isFinite())
        assertEquals(0f, emptyList<EffortLevel>().endlessAt(0f), 0f)
    }

    @Test
    fun `a finger finds the nearest level, from the other side in right-to-left`() {
        val levels = levels(5)
        fun at(x: Float, rtl: Boolean) = levels.nearest(shareAt(x, 500f, 50f, rtl))
        assertEquals(listOf(0, 0, 1, 2, 4, 4), listOf(-20f, 50f, 160f, 250f, 450f, 700f).map { at(it, rtl = false) })
        assertEquals(listOf(4, 4, 3, 2, 0, 0), listOf(-20f, 50f, 160f, 250f, 450f, 700f).map { at(it, rtl = true) })
    }

    @Test
    fun `each level feels firmer than the one below`() {
        for (count in listOf(2, 3, 5, 8)) {
            val levels = levels(count, endless = true)
            val weights = levels.indices.map { index -> Haptics.levelBeats(levels.shareOf(index), levels[index].endless).sumOf { (it.strength * it.grain.weight).toDouble() } }
            assertTrue("$weights", weights.dropLast(1).zipWithNext().all { (a, b) -> b > a })
            assertTrue("the highest is clearly stronger than the lowest: $weights", weights[count - 1] > weights[0] * 4)
        }
    }

    @Test
    fun `the bar holds on to a level and is half way where the finger is`() {
        val way = (0..200).map { giveWay(it / 100f) }
        assertTrue(way.zipWithNext().all { (a, b) -> b > a })
        assertEquals(listOf(0f, 0.5f, 1f, 1.5f, 2f), listOf(0f, 0.5f, 1f, 1.5f, 2f).map(::giveWay))
        assertTrue(giveWay(1.2f) < 1.15f && giveWay(1.8f) > 1.85f)
    }
}
