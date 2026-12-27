package dev.mako.vita.code.ui.play.care

import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.play.BadgeId
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.Today
import dev.mako.vita.protocol.play.WishId
import java.time.LocalDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** When a pet does what, and what of its growth is new. */
class OccasionsTest {
    @Test
    fun `friday evening is not monday morning`() {
        assertEquals(listOf(Occasion.Monday, Occasion.Morning, Occasion.Winter), occasionsAt(LocalDateTime.of(2026, 12, 21, 8, 0)))
        assertEquals(listOf(Occasion.Friday, Occasion.Winter), occasionsAt(LocalDateTime.of(2026, 12, 18, 18, 0)))
        assertEquals(listOf(Occasion.Night, Occasion.Summer), occasionsAt(LocalDateTime.of(2026, 7, 1, 23, 0)))
        val habits = Habits()
        assertEquals(Act.Nod, habits.next(Pet.Nook, occasionsAt(LocalDateTime.of(2026, 12, 21, 8, 0)), 0)?.act)
        assertNull("not twice in a row", habits.next(Pet.Nook, listOf(Occasion.Monday), 60_000))
        assertEquals("the next day again", Act.Nod, habits.next(Pet.Nook, listOf(Occasion.Monday), 86_400_000)?.act)
    }

    @Test
    fun `each wish brings one treat, however often it is seen`() {
        fun day(day: Long, wishes: Int, before: Int = 0) = Growth(today = Today(day, 0, granted = List(wishes) { WishId("$it") }), counts = mapOf("Wishes" to before + wishes))
        val one = Treats().earned(day(5, 1))
        assertEquals(1, one.left)
        assertEquals(one, one.earned(day(5, 1)))
        val later = one.copy(left = 0).earned(day(5, 3))
        assertEquals(2, later.left)
        assertEquals("they stay over night", 3, later.earned(day(6, 1, before = 3)).left)
        assertEquals("nobody opened a chat before the next day began", 3, one.earned(day(6, 0, before = 3)).left)
        assertEquals("nor on the day after that", 4, one.earned(day(8, 1, before = 3)).left)
        assertEquals("what is not read yet takes nothing away", later, later.earned(Growth()))
        assertEquals("one that had to begin anew brings some again", 4, later.copy(left = 3).earned(day(9, 1)).left)

        assertEquals("the first ones ever, on a day before any chat was opened", 2, Treats().earned(day(6, 0, before = 2)).left)

        // Saved by a version that knew only the day.
        val saved = WireJson.decodeFromString(Treats.serializer(), """{"day":5,"counted":1,"left":1}""")
        assertEquals("old wishes bring none", 1, saved.earned(day(5, 1, before = 40)).left)
        assertEquals(2, saved.earned(day(5, 2, before = 40)).left)
        assertEquals(2, saved.earned(day(6, 1, before = 41)).left)
        assertEquals("and from then on none is lost", 3, saved.earned(day(5, 1, before = 40)).earned(day(7, 0, before = 43)).left)
    }

    @Test
    fun `a walk brings what was found today, once`() {
        val growth = Growth(finds = mapOf(FindId("cork") to 4L, FindId("moss") to 5L))
        assertEquals(FindId("moss"), growth.carriedHome(5, 4, 5))
        assertNull(growth.carriedHome(5, 5, 5))
        assertNull("nothing was found today", growth.carriedHome(6, 5, 6))
        assertNull("it was there all the time", growth.carriedHome(5, 4, 4))
    }

    @Test
    fun `only hours without it are a walk`() {
        val hour = 60 * 60_000L
        // Midnight goes by, and somebody was there an hour before.
        assertEquals(1, Visit(23 * hour, 1).comes(25 * hour, 2).back)
        val later = Visit(23 * hour, 1).comes(25 * hour, 2).leaves(26 * hour)
        assertEquals(2, later.comes(33 * hour, 2).back)
        assertEquals("a look in between does not undo it", 2, later.comes(33 * hour, 2).leaves(34 * hour).comes(35 * hour, 2).back)
    }

    @Test
    fun `news is told once, also what came while no chat was open`() {
        val growth = Growth(pets = mapOf("nook" to Kept(total = 5_000)), earned = mapOf(BadgeId("firstwords") to listOf(3L)))
        val news = growth.untold(Pet.Nook, emptyMap())
        assertEquals(listOf(News.Level::class, News.Form::class, News.Earned::class), news.map { it::class })
        assertEquals(emptyList<News>(), growth.untold(Pet.Nook, told(emptyMap(), news)))
        assertEquals("a new pet has no news", emptyList<News>(), Growth().untold(Pet.Kelp, emptyMap()))
    }
}
