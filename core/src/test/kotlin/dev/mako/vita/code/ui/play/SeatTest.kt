package dev.mako.vita.code.ui.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a pet may sit. It never covers words. */
class SeatTest {
    private val wide = 388f

    private fun seat(pet: Pet, gap: Float, from: Float = 0f, to: Float = 0f, line: Float = 0f, rtl: Boolean = false, wide: Float = this.wide) =
        seatOf(wide, gap, from, to, line, pet.left, pet.right, pet.high, rtl)

    @Test
    fun `it stands over the buttons where nothing is above the bar`() {
        for (pet in Pet.entries) seat(pet, 200f).let { assertEquals(pet.title, 1f, it.rise); assertTrue(pet.title, it.x > wide / 2) }
        for (pet in Pet.entries) assertTrue("${pet.title} from right to left", seat(pet, 200f, rtl = true).x < wide / 2)
    }

    @Test
    fun `the last message or a tool time can lower the pet but never move it across the composer`() {
        for (pet in Pet.entries) for (width in listOf(296f, wide, 640f)) for (rtl in listOf(false, true)) {
            val home = seat(pet, 200f, rtl = rtl, wide = width)
            fun beside(from: Float, to: Float) = seat(pet, 24f, from, to, 48f, rtl, width)
            val space = if (rtl) beside(0f, 180f) else beside(width - 180f, width)
            assertEquals("${pet.title} has space above the buttons", home, space)
            // A short sent bubble or a trailing time leaves plenty of room on the other side.
            for (end in listOf(width * 0.55f, width - 72f)) {
                val blocked = if (rtl) beside(width - end, width) else beside(0f, end)
                assertEquals("${pet.title} stays at home", home.x, blocked.x)
                assertEquals("${pet.title} peeks below the text", peeking(pet.high), blocked.rise)
            }
        }
    }

    @Test
    fun `it only looks over the edge where it has no place to stand, and goes where words lie behind the bar`() {
        for (pet in Pet.entries) {
            val full = seat(pet, 24f, from = 340f, to = wide, line = 24f)
            assertTrue("${pet.title} is not higher than the strip that is always free", pet.high - (1f - full.rise) * Sinks <= Peeks + 0.01f && !full.away)
            assertTrue(pet.title, seat(pet, -40f, from = 100f, to = wide, line = 24f).away)
            assertTrue(pet.title, seat(pet, 8f).away)
        }
    }

    @Test
    fun `the line before the last one is not covered either`() {
        val low = Pet.entries.first { it.high > 40f }
        assertFalse("16 and 20 dp are not enough to stand", seat(low, 20f, from = 100f, to = wide, line = 16f).rise == 1f)
    }

    @Test
    fun `there is a place on a small phone`() {
        for (pet in Pet.entries) assertFalse(pet.title, seat(pet, 200f, wide = 296f).away)
    }
}
