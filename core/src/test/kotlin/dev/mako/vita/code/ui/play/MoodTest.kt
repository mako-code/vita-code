package dev.mako.vita.code.ui.play

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When a pet moves, and that it does not when nothing happens. */
class MoodTest {
    private fun Mood.runs(seconds: Float) = repeat((seconds * 60).toInt()) { step(1f / 60f) }

    /** Seconds until no frame is needed any more. */
    private fun Mood.rests(most: Float = 30f): Float {
        var gone = 0f
        while (!still && gone < most) { step(1f / 60f); gone += 1f / 60f }
        return gone
    }

    @Test
    fun `everything but work comes to rest by itself`() {
        for (feeling in Feeling.entries - Feeling.Work) {
            val mood = Mood().apply { runs(2f); feel(feeling) }
            assertTrue("$feeling", mood.rests() < 10f)
        }
        assertEquals("work goes on", 30f, Mood().apply { feel(Feeling.Work) }.rests(), 0.1f)
    }

    @Test
    fun `asleep it never wakes by itself, and at rest it looks around now and then`() {
        assertNull(Mood().apply { feel(Feeling.Sleep) }.rests(0.5f))
        assertNotNull(Mood().rests(0.5f))
        val mood = Mood().apply { rests() }
        mood.nudge()
        assertFalse(mood.still)
        assertTrue("a glance is short", mood.rests() < 4f)
    }

    @Test
    fun `any feeling turns into any other without leaving its bounds`() {
        for (one in Feeling.entries) for (other in Feeling.entries) {
            val mood = Mood().apply { feel(one, 1f); runs(0.3f); feel(other, 0f) }
            repeat(180) {
                mood.step(1f / 60f)
                for (value in listOf(mood.ask, mood.glad, mood.poke, mood.work, mood.sleep, mood.worry, mood.listen, mood.out)) assertTrue("$one to $other: $value", value > -0.4f && value < 1.4f)
            }
        }
    }

    @Test
    fun `it works faster the harder the model thinks`() {
        fun far(effort: Float) = Mood().apply { feel(Feeling.Work, effort); runs(4f) }.phase
        assertTrue(far(1f) > far(0.1f) * 1.8f)
    }

    @Test
    fun `without animations it stands in its pose at once`() {
        for (feeling in Feeling.entries) assertTrue("$feeling", Mood().apply { feel(feeling); settle() }.let { it.out == 1f && (feeling == Feeling.Work || it.st > 0.8f) })
    }

    @Test
    fun `a long pause does not throw it`() {
        val mood = Mood().apply { feel(Feeling.Ask); step(5f) }
        assertTrue(mood.ask in -0.4f..1.4f)
    }
}
