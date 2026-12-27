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
    fun `beside words it keeps to the free side with all that it needs`() {
        for (pet in Pet.entries) {
            val after = seat(pet, 24f, from = 180f, to = wide, line = 24f)
            assertEquals(pet.title, 1f, after.rise)
            assertTrue(pet.title, after.x - pet.left >= 180f && after.x + pet.right <= wide)
            // The user's own message lies on the right.
            val before = seat(pet, 24f, from = 0f, to = 210f, line = 48f)
            assertEquals(pet.title, 1f, before.rise)
            assertTrue(pet.title, before.x - pet.left >= 0f && before.x + pet.right <= 210f)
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
