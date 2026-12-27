package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.ui.play.Mood
import dev.mako.vita.code.ui.play.Pet
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The steps of every pet, without a picture: what stands on the edge does not slide, and nothing about them leaps. */
class WayTest {
    private fun mood(pet: Pet) = Mood(pet.nature, pet.turns).apply { rise = 1f; repeat(80) { step(Each) } }

    /** A foot, seen from the bar. */
    private fun Mood.stands(i: Int) = x + (habit?.act?.x(come) ?: 0f) + foot(i) * side

    /** Sends it here and there as a finger does, and shows every frame. */
    private fun Mood.wanders(most: Float, each: (Int) -> Unit) = repeat(480) { frame ->
        when (frame) {
            in 10 until 60 -> heads(-230f, most, Each)
            in 90 until 103 -> heads(0f, most, Each)
            in 103 until 111 -> heads(-230f, most, Each)
            in 111 until 150 -> heads(0f, most, Each)
            in 200 until 260 -> heads(-40f, most, Each)
        }
        step(Each)
        each(frame)
    }

    @Test
    fun `a foot that is down stays where it is, at any speed and through every turn`() {
        val wrong = ArrayList<String>()
        for (pet in Pet.entries) for (most in listOf(60f, 160f, 380f, 520f)) {
            val mood = mood(pet)
            val feet = pet.nature.gait.feet.size
            val stood = FloatArray(feet) { Float.NaN }
            var steps = 0
            mood.wanders(most) { frame ->
                for (i in 0 until feet) {
                    val down = mood.lift(i) == 0f && mood.way.go > 0f
                    val now = mood.stands(i)
                    if (down && !stood[i].isNaN() && abs(now - stood[i]) > 0.15f) {
                        // It may have been up between two frames, and then it has gone on by a step.
                        if (abs(now - stood[i]) < 1f) wrong += "$pet at $most slides on foot $i by ${now - stood[i]} in $frame"
                    }
                    if (down && !stood[i].isNaN() && abs(now - stood[i]) < 0.01f) steps++
                    stood[i] = if (down) now else Float.NaN
                }
            }
            if (feet > 0) assertTrue("$pet at $most stands on its feet: $steps", steps > 60)
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `no foot is left far behind, and all of them stand as they should in the end`() {
        for (pet in Pet.entries) for (most in listOf(60f, 380f)) {
            val mood = mood(pet)
            val gait = pet.nature.gait
            mood.wanders(most) { frame -> for (i in gait.feet.indices) assertTrue("$pet $most foot $i is ${mood.foot(i)} away in $frame", abs(mood.foot(i) - gait.feet[i]) < gait.run * gait.springs + 28f) }
            assertTrue("$pet has come to rest", mood.way.still)
            for (i in gait.feet.indices) assertEquals("$pet foot $i", gait.feet[i], mood.foot(i), 1.3f)
        }
    }

    @Test
    fun `it begins, brakes and turns without a leap`() {
        for (pet in Pet.entries) {
            val mood = mood(pet)
            var x = mood.x
            var speed = 0f
            var body = mood.body * mood.side
            var head = mood.head * mood.side
            var go = 0f
            mood.wanders(380f) { frame ->
                val now = (mood.x - x) / Each
                assertTrue("$pet goes from $speed to $now in $frame", abs(now - speed) < 160f)
                assertTrue("$pet $frame", abs(mood.body * mood.side - body) < 0.4f && abs(mood.head * mood.side - head) < 0.5f && abs(mood.go - go) < 0.3f)
                x = mood.x; speed = now; body = mood.body * mood.side; head = mood.head * mood.side; go = mood.go
            }
        }
    }

    @Test
    fun `all of them are equally fast, so that nobody wins by the choice of a pet`() {
        fun frames(pet: Pet): Int { val mood = mood(pet); return generateSequence(0) { it + 1 }.first { mood.heads(-200f, 380f, Each).also { mood.step(Each) } } }
        val all = Pet.entries.associateWith(::frames)
        assertTrue("$all", all.values.max() - all.values.min() <= 1 && all.values.max() < 66)
    }

    @Test
    fun `whoever lets go lets it come to a stand and not freeze`() {
        val mood = mood(Pet.Soot)
        repeat(30) { mood.heads(-900f, 380f, Each); mood.step(Each) }
        val at = mood.x
        repeat(240) { mood.step(Each) }
        assertTrue("${at - mood.x}", at - mood.x in 8f..50f)
        assertTrue(mood.way.still)
    }

    @Test
    fun `a habit that paces takes steps as well`() {
        val mood = mood(Pet.Dunlin)
        mood.begin(Habit(Occasion.Morning, Act.Pace))
        var most = 0f
        repeat(150) { mood.step(Each); most = maxOf(most, mood.lift(0)) }
        assertTrue("$most", most > 1f)
        repeat(240) { mood.step(Each) }
        assertTrue(mood.way.still)
    }

    private companion object { const val Each = 1f / 60f }
}
