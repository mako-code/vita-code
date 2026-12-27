package dev.mako.vita.code.ui.play.grow

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The way of the light under a pet, frame by frame. */
class ClimbTest {
    private val each = 1f / 60f

    /** All that can be seen of it: each light with how much of its point is there. */
    private data class Seen(val shine: Float, val at: Float, val point: Float, val anew: Float, val anewPoint: Float, val awake: Float)
    private fun Climb.seen() = Seen(shine, at, point, if (shine < 0f) 0f else anew, if (shine < 0f) 0f else anewPoint, awake)

    /** Every frame until it rests, each held to what one may change. [during] may say something new before a frame. */
    private fun Climb.frames(during: (Int) -> Unit = {}): List<Seen> {
        val all = arrayListOf(seen())
        var over = false
        while (!over) {
            during(all.size)
            over = step(each)
            val now = seen()
            val before = all.last()
            val frame = "frame ${all.size}: $before, $now"
            assertTrue("it never rests", all.size < 400)
            if (before.shine >= 0f && now.shine < 0f) {
                assertEquals("$frame: the light behind the shine is the one that stays", before.anew, now.at, Most)
                assertEquals(frame, before.anewPoint, now.point, 0.12f)
            } else {
                assertTrue("$frame: the light", now.at >= before.at - 0.0001f && now.at - before.at < Most)
                assertTrue("$frame: the next light", now.anew - before.anew < Most)
                assertEquals("$frame: its point", before.point, now.point, 0.12f)
                assertEquals("$frame: the next point", before.anewPoint, now.anewPoint, 0.12f)
                if (now.shine >= 0f && before.shine >= 0f) assertTrue("$frame: the shine", now.shine - before.shine in 0f..0.03f)
            }
            assertEquals("$frame: the line", before.awake, now.awake, 0.12f)
            if (now.shine >= 0f) assertTrue("$frame: behind the shine", now.anew <= now.shine)
            all += now
        }
        return all
    }

    @Test
    fun `a gain moves the light there and no further`() {
        val climb = Climb(0.2f)
        climb.goes(0.6f, climbs = false)
        val way = climb.frames()
        assertEquals(0.6f, way.last().at, 0f)
        assertTrue("${way.size} frames", way.size in 30..90)
        assertTrue(way.none { it.shine >= 0f } && climb.tops == 0)
    }

    @Test
    fun `a level is one movement of about a second and a half, from wherever it begins`() {
        for (from in listOf(0f, 0.02f, 0.5f, 0.997f)) for (to in listOf(0f, 0.01f, 0.4f, 0.95f)) {
            val climb = Climb(from)
            climb.goes(to, climbs = true)
            val way = climb.frames()
            val shone = way.count { it.shine >= 0f }
            // What is left after that is less than anybody sees.
            val seconds = way.indexOfLast { it.shine >= 0f || kotlin.math.abs(it.at - to) > 0.01f } * each
            assertTrue("$from to $to: $seconds s", seconds in 0.6f..1.9f)
            assertTrue("one shine of $shone frames", shone in 35..45 && climb.tops == 1)
            assertEquals(1f, way.first { it.shine >= 0f }.at, 0f)
            assertEquals(to, way.last().at, 0f)
            assertEquals(if (to > 0f) 1f else 0f, way.last().point, 0f)
        }
    }

    @Test
    fun `what comes on the way only changes where it goes`() {
        val climb = Climb(0.7f)
        climb.goes(0.1f, climbs = true)
        climb.frames { if (it == 5) climb.goes(0.3f, climbs = true) else if (it == 40) climb.goes(0.5f, climbs = false) }
        assertEquals("two levels, one moment", 1, climb.tops)
        assertEquals(0.5f, climb.at, 0f)
    }

    @Test
    fun `a level that comes while the last one shines follows it without a jump`() {
        val climb = Climb(0.9f)
        climb.goes(0.8f, climbs = true)
        climb.frames { if (climb.shine > 0.5f && climb.tops == 1 && !climb.rises) climb.goes(0.2f, climbs = true) }
        assertEquals(2, climb.tops)
        assertEquals(0.2f, climb.at, 0f)
    }

    @Test
    fun `at the last level the line stays lit to its end`() {
        val climb = Climb(0.8f)
        climb.goes(1f, climbs = true)
        val way = climb.frames()
        assertTrue(way.filter { it.shine >= 0f }.all { it.anewPoint == 0f })
        assertEquals(1f, climb.at, 0f)
        assertEquals("without a point", 0f, climb.point, 0f)
    }

    @Test
    fun `it can be at its place at once`() {
        val climb = Climb(0.8f)
        climb.goes(0.1f, climbs = true)
        climb.step(each)
        climb.show(0.1f)
        assertEquals(Seen(-1f, 0.1f, 1f, 0f, 0f, 1f), climb.seen())
        assertFalse(climb.rises)
        assertTrue(climb.step(each))
    }

    private companion object {
        /** So much of the line at the most goes by in one frame. */
        const val Most = 0.056f
    }
}
