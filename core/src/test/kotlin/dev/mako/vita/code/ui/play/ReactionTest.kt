package dev.mako.vita.code.ui.play

import dev.mako.vita.code.ui.play.care.nature
import dev.mako.vita.protocol.play.WearId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReactionTest {
    @Test
    fun `all pets have three replies and a different one for the third quick tap`() {
        for (pet in Pet.entries) for (form in 0..3) {
            val look = Look(form)
            val taps = Reactions(pet)
            val normal = List(3) { taps.choose(it * 900L, Feeling.Idle, look) }
            assertEquals(pet.title, 3, normal.distinct().size)
            assertTrue(taps.choose(2_000, Feeling.Idle, look) in normal)
            assertFalse(taps.choose(2_200, Feeling.Idle, look) in normal)
            assertEquals(null, taps.choose(2_360, Feeling.Idle, look))
            var last: Reaction? = null
            repeat(100) {
                val answer = taps.choose(4_000 + it * 465L, Feeling.entries[it % Feeling.entries.size], Look(it % 4, setOf(WearId("scarf"))))
                assertNotEquals(last, answer)
                last = answer
            }
        }
    }

    @Test
    fun `every pet has four different acts with independently moving parts`() {
        val acts = Pet.entries.flatMap { Reactions(it).choices }
        assertEquals(Pet.entries.size * 4, acts.size)
        assertEquals(Reaction.entries.toSet(), acts.toSet())
        assertEquals(acts.size, acts.distinct().size)
        for (act in acts) {
            val answer = Answer()
            assertTrue(act.duration in 0.8f..1.6f)
            assertTrue(act.readAt in 0.1f..0.9f)
            answer.begin(act, false)
            var held = 0
            repeat(260) {
                answer.step(1f / 240)
                if (Part.entries.any { part -> answer.parts[part] > 0.85f }) held++
            }
            assertTrue("$act held for $held steps", held >= 42)
            val before = Part.entries.map { answer.parts[it] }
            answer.begin(Reaction.Arch, false)
            assertEquals(before, Part.entries.map { answer.parts[it] })
            repeat(580) { answer.step(1f / 240) }
            assertFalse(answer.moving)
        }
    }

    @Test
    fun `a hand redirects each answer without a jump then relaxes to the same rest`() {
        for (pet in Pet.entries) for (reaction in Reactions(pet).choices) with(Mood(pet.nature, pet.turns)) {
            repeat(240) { step(1f / 120) }
            answer(reaction, false)
            repeat(39) { step(1f / 120) }
            val was = lean
            stroke(0.65f, 0.9f, 0.8f)
            assertEquals(was, lean, 0f)
            repeat(390) { step(1f / 120) }
            assertTrue(stroked && comfort > 0.9f)
            leave()
            repeat(600) { step(1f / 120) }
            assertTrue("$pet $reaction", still)
        }
    }

    @Test
    fun `without motion every answer is a different still pose`() {
        for (pet in Pet.entries) {
            val mood = Mood(pet.nature, pet.turns)
            val states = Reactions(pet).choices.map {
                mood.answer(it, true)
                mood.settle()
                listOf(mood.lean, mood.press, mood.gx, mood.gy, mood.lid) + Part.entries.map { part -> mood[part] }
            }
            assertEquals(pet.title, 4, states.distinct().size)
        }
    }
}
