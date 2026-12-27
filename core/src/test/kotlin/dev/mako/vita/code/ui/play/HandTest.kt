package dev.mako.vita.code.ui.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a finger on the pet means, and above all what it does not. */
class HandTest {
    private fun hand(calm: Boolean = true) = Hand().apply { down(20f, 15f, calm) }

    @Test
    fun `a scroll that begins on the pet is a scroll`() {
        for ((x, y) in listOf(0f to -12f, 5f to -12f, -6f to 10f, 9f to 9f)) with(hand()) {
            assertFalse("$x $y", move(20f + x, 15f + y))
            assertFalse("and stays one, wherever it goes", move(80f, 15f + y))
            assertFalse(rests())
            assertFalse(up())
        }
    }

    @Test
    fun `a way to the side strokes, and may go up and down a little then`() = with(hand()) {
        assertFalse("not from the first trembling", move(24f, 16f))
        assertTrue(move(31f, 17f))
        assertTrue(move(5f, 45f))
        assertFalse("a hand that strokes opens nothing", up())
    }

    @Test
    fun `a hand that leaves the pet far behind goes back to the page`() = with(hand()) {
        assertTrue(move(31f, 17f))
        assertFalse(move(31f, -70f))
        assertEquals(Hand.Does.Nothing, does)
    }

    @Test
    fun `only a short touch asks for a reaction, and a page that moves is only stopped`() {
        assertTrue(hand().up())
        assertFalse("a second lift cannot answer twice", hand().run { up(); up() })
        assertFalse(hand(calm = false).up())
        assertFalse(hand(calm = false).rests())
        assertFalse(hand(calm = false).move(50f, 15f))
    }

    @Test
    fun `a hand that rests pets once and never taps`() = with(hand()) {
        assertTrue(rests())
        assertFalse(rests())
        assertEquals(Hand.Does.Held, does)
        assertTrue("the page does not scroll below it", move(20f, 90f))
        assertFalse(up())
    }
}
