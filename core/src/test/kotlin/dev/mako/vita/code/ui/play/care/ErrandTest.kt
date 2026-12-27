package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.protocol.play.FindId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Treats, walks and habits without a screen. */
class ErrandTest {
    private val each = 1f / 60f

    private fun life(pet: Pet = Pet.Soot) = PetLife(false, pet).apply { mood.rise = 1f }

    @Test
    fun `whoever is called away from a treat or a find looks ahead again and then needs no frame`() {
        val cut = listOf<Pair<Float, (PetLife) -> Errand>>(
            0.6f to { Toss(it, Prop.Fish, -240f, 24f, 34f) { } },
            0.1f to { Toss(it, Prop.Fish, -240f, 24f, 0f) { } },
            3.6f to { Homecoming(it, -250f, FindId("whelk"), 30f, -40f) { } },
        )
        for ((after, what) in cut) for (pet in listOf(Pet.Husk, Pet.Tod, Pet.Soot)) {
            val life = life(pet)
            fun runs(seconds: Float) = repeat((seconds * 60).toInt()) { life.mood.step(each); if (life.going?.step(each) == false) life.begin(null) }
            life.begin(what(life))
            runs(after)
            assertTrue("$pet looks at it after $after s", life.mood.watches != 0f)
            life.begin(Homeward(life))
            runs(15f)
            assertEquals("$pet after $after s", 0f, life.mood.watches, 0f)
            assertTrue("$pet rests, called away after $after s", life.mood.still)
        }
    }

    @Test
    fun `every pet has two or three habits, comes home and leaves nothing of them behind`() {
        for (pet in Pet.entries) {
            val habits = pet.nature.habits
            assertTrue("$pet", habits.size in 2..3 && habits.map { it.on }.toSet().size == habits.size)
            for (habit in habits) {
                val life = life(pet)
                life.mood.begin(habit)
                repeat(900) { life.mood.step(each) }
                assertTrue("$pet rests after ${habit.on}", life.mood.still)
                assertTrue("$pet stands straight", abs(life.mood.lean) < 0.01f && abs(life.mood.press) < 0.01f && life.mood.aside == 0f)
            }
        }
    }

    @Test
    fun `a pet comes home from any end of the edge and then needs no frame`() {
        for (from in listOf(-250f, 120f)) {
            val life = life(Pet.Husk)
            var laid = 0
            val walk = Homecoming(life, from, FindId("whelk"), 30f, -40f) { laid++ }
            var frames = 0
            while (walk.step(each) && frames < 900) { life.mood.step(each); frames++ }
            repeat(900) { life.mood.step(each) }
            assertEquals(1, laid)
            assertEquals(0f, life.mood.x, 0f)
            assertTrue(life.mood.still)
        }
    }

    @Test
    fun `a treat is caught once`() {
        val life = life(Pet.Kelp)
        var eaten = 0
        val toss = Toss(life, Prop.Fish, -240f, 24f, 34f) { eaten++ }
        var frames = 0
        while (toss.step(each) && frames < 900) { life.mood.step(each); frames++ }
        assertEquals(1, eaten)
        assertEquals(0f, life.mood.x, 0f)
    }
}
