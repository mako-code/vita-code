package dev.mako.vita.protocol.play

import dev.mako.vita.protocol.WireJson
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Hour = 60 * 60_000L
private const val Minute = 60_000L

class GrowthTest {
    /** A phone with a clock that can be moved and one that cannot. */
    private class Phone(var growth: Growth = Growth(), var pet: String? = "nook") {
        var real = LocalDate.of(2026, 3, 2).toEpochDay() * 24 * Hour + 9 * Hour
        var moved = 0L
        var zone = 0L
        var boot = 1
        var booted = real - Hour
        val news = ArrayList<News>()
        private var next = 0

        val clock get() = real + moved
        val day get() = Math.floorDiv(clock + zone, 24 * Hour)

        fun did(deed: Deed, key: String = "k${next++}", how: Set<How> = emptySet(), words: Int? = null): Int {
            val grown = growth.after(Did(deed, key, clock, day, how, real - booted, words, boot), pet)
            growth = grown.growth
            news += grown.news
            return grown.gained
        }

        fun pass(ms: Long) { real += ms }
        fun sleep(days: Int = 1) { real = (real / (24 * Hour) + days) * 24 * Hour + 9 * Hour }
        fun restart() { boot++; booted = real }

        /** Wishes would blur what a deed alone brings. */
        fun plain(deed: Deed, many: Int): List<Int> = List(many) { pass(Minute); growth = growth.copy(today = growth.today?.copy(wishes = emptyList())); did(deed) }
    }

    @Test
    fun `a day flattens as the table says`() {
        val phone = Phone()
        phone.did(Deed.Snooze) // Opens the day without granting a first-day wish.
        assertEquals(listOf(30) + List(4) { 10 } + List(10) { 6 } + List(15) { 3 } + List(5) { 0 }, phone.plain(Deed.Message, 35))
        assertEquals(listOf(8, 2, 2, 2, 2, 0), phone.plain(Deed.Answer, 6))
        assertEquals(listOf(8, 2, 2, 0), phone.plain(Deed.Read, 4))
        assertEquals(listOf(5, 5, 0), phone.plain(Deed.Care, 3))
        assertEquals(listOf(20, 20, 0), phone.plain(Deed.Merge, 3))
        assertEquals(listOf(20, 20, 0), phone.plain(Deed.Review, 3))
        assertEquals(293L, phone.growth.of("nook").total)
    }

    @Test
    fun `no day brings more than its most, however rested`() {
        val phone = Phone()
        phone.did(Deed.Snooze)
        phone.sleep(3)
        phone.did(Deed.Snooze)
        listOf(Deed.Message, Deed.Answer, Deed.Read, Deed.Merge, Deed.Review, Deed.Care).forEach { phone.plain(it, 40) }
        assertEquals(DayMost, phone.growth.today!!.experience)
        assertEquals(DayMost.toLong(), phone.growth.of("nook").total)
    }

    @Test
    fun `the same thing counts once, also after a restart of the app`() {
        val phone = Phone()
        assertTrue(phone.did(Deed.Message, "m1") > 0)
        val saved = WireJson.encodeToString(Growth.serializer(), phone.growth)
        phone.growth = WireJson.decodeFromString(Growth.serializer(), saved)
        phone.pass(Hour)
        val before = phone.growth
        assertEquals(0, phone.did(Deed.Message, "m1"))
        assertEquals(before, phone.growth)
        phone.sleep()
        assertEquals(0, phone.did(Deed.Message, "m1"))
        assertEquals(before, phone.growth)
    }

    @Test
    fun `without a pet nothing is counted`() {
        val phone = Phone(pet = null)
        assertEquals(0, phone.did(Deed.Message))
        assertEquals(Growth(), phone.growth)
    }

    @Test
    fun `messages in a row are one, and the same words again are none`() {
        val phone = Phone()
        phone.did(Deed.Message, words = 1)
        phone.pass(19_000)
        assertEquals(0, phone.did(Deed.Message, words = 2))
        phone.pass(2_000)
        assertTrue(phone.did(Deed.Message, words = 3) > 0)
        phone.pass(Hour)
        assertEquals(0, phone.did(Deed.Message, words = 3))
        assertEquals(2, phone.growth[Count.Messages])
        assertEquals(1, phone.growth.badge(BadgeId("echo")).step)
    }

    @Test
    fun `nothing that could be read is saved`() {
        val phone = Phone()
        phone.did(Deed.Merge, "https://example.com/secret/pull/1")
        phone.did(Deed.Message, "message-id", words = "secret words".hashCode())
        val saved = WireJson.encodeToString(Growth.serializer(), phone.growth)
        assertFalse(saved, "secret" in saved || "example" in saved || "message-id" in saved || "${"secret words".hashCode()}" in saved)
    }

    @Test
    fun `a day off rests the pet and takes nothing`() {
        val phone = Phone()
        phone.plain(Deed.Message, 5)
        phone.sleep()
        phone.did(Deed.Settle)
        assertEquals(0, phone.growth.today!!.rested)
        val total = phone.growth.of("nook").total
        phone.sleep(5)
        // Nobody wishes for what was never done, so this only opens the day.
        phone.did(Deed.Snooze)
        assertEquals(total, phone.growth.of("nook").total)
        assertEquals(1, phone.growth[Count.Returns])
        // 100 plain ones are 150: 30, 10, 10, 10, 10, 6, 6, 6, 6 and 6, of which all are rested.
        assertEquals(150, phone.plain(Deed.Message, 10).sum())
        assertEquals(6, phone.plain(Deed.Message, 1).sum())
    }

    @Test
    fun `a clock that is moved on opens no day`() {
        val phone = Phone()
        phone.plain(Deed.Message, 30)
        repeat(20) {
            phone.moved += 24 * Hour
            phone.pass(Minute)
            assertEquals(0, phone.did(Deed.Message))
        }
        assertEquals(1, phone.growth[Count.Days])
        assertEquals(1, phone.growth[Count.ClockMoves])
        assertEquals(0, phone.growth.badge(BadgeId("clock")).step)
        // Put right again, the next day is a day as any other.
        phone.moved = 0
        phone.sleep()
        assertTrue(phone.did(Deed.Message) >= 30)
        assertEquals(2, phone.growth[Count.Days])
    }

    @Test
    fun `a clock that is moved back opens no day either`() {
        val phone = Phone()
        phone.did(Deed.Message)
        phone.sleep()
        phone.did(Deed.Message)
        phone.moved = -24 * Hour
        phone.pass(Minute)
        assertEquals(10, phone.plain(Deed.Message, 1).sum())
        phone.moved = 0
        phone.pass(Minute)
        assertEquals(10, phone.plain(Deed.Message, 1).sum())
        assertEquals(2, phone.growth[Count.Days])
    }

    @Test
    fun `a day that a restart let begin too early is not given again`() {
        val phone = Phone()
        phone.did(Deed.Message)
        phone.restart()
        phone.moved = 24 * Hour
        phone.did(Deed.Message)
        assertEquals(2, phone.growth[Count.Days])
        phone.moved = 0
        phone.restart()
        phone.did(Deed.Message)
        phone.sleep()
        phone.did(Deed.Message)
        assertEquals(2, phone.growth[Count.Days])
        phone.sleep()
        phone.did(Deed.Message)
        assertEquals(3, phone.growth[Count.Days])
    }

    @Test
    fun `a clock that was years ahead does not stop growth`() {
        val phone = Phone()
        phone.moved = 4000 * 24 * Hour
        phone.did(Deed.Message)
        phone.moved = 0
        phone.pass(Minute)
        phone.did(Deed.Message)
        phone.sleep()
        assertTrue(phone.did(Deed.Message) >= 30)
        assertEquals(2, phone.growth[Count.Days])
    }

    @Test
    fun `travelling gives no day twice`() {
        val phone = Phone()
        phone.did(Deed.Message)
        // Far enough east for the next date, and back.
        phone.zone = 16 * Hour
        phone.pass(Hour)
        phone.did(Deed.Message)
        phone.zone = -10 * Hour
        phone.pass(Hour)
        phone.did(Deed.Message)
        phone.zone = 0
        phone.sleep()
        phone.did(Deed.Message)
        assertEquals(2, phone.growth[Count.Days])
    }

    @Test
    fun `what was written at a computer before the phone started has its own day`() {
        val phone = Phone()
        phone.did(Deed.Message)
        phone.sleep(2)
        phone.growth = phone.growth.after(Did(Deed.Message, "computer", phone.clock - 20 * Hour, phone.day - 1), "nook").growth
        phone.did(Deed.Message)
        assertEquals(3, phone.growth[Count.Days])
        assertEquals(0, phone.growth[Count.Returns])
    }

    @Test
    fun `levels take what was promised`() {
        assertEquals(0L, experienceOf(1))
        for (level in 1 until LastLevel) assertEquals(30L + 30 * level, experienceOf(level + 1) - experienceOf(level))
        for (level in 1..LastLevel) {
            assertEquals(level, levelOf(experienceOf(level)))
            if (level > 1) assertEquals(level - 1, levelOf(experienceOf(level) - 1))
        }
        assertEquals(LastLevel, levelOf(Long.MAX_VALUE))
        assertEquals(listOf(0, 0, 1, 1, 2, 2, 3), listOf(1, 9, 10, 24, 25, 49, 50).map(::stageOf))
        val last = Growth(pets = mapOf("nook" to Kept(total = 1_000_000))).of("nook")
        assertEquals(0 to 0, last.into to last.needs)
    }

    @Test
    fun `a level, a form and what comes with it are told once and in order`() {
        val phone = Phone(Growth(pets = mapOf("nook" to Kept(total = experienceOf(9) - 1))))
        phone.did(Deed.Message)
        assertEquals(listOf(News.Level("nook", 9), News.Wear(WearId("beanie"))), phone.news.filter { it is News.Level || it is News.Wear })
        phone.growth = phone.growth.change("nook") { it.copy(total = experienceOf(10) - 1) }
        phone.news.clear()
        phone.pass(Hour)
        phone.did(Deed.Message)
        assertEquals(listOf(News.Level("nook", 10), News.Form("nook", 1)), phone.news.filter { it is News.Level || it is News.Form })
        // Another pet begins at its own level, and what fits one fits all.
        phone.pet = "kelp"
        phone.pass(Hour)
        phone.did(Deed.Message)
        assertEquals(1, phone.growth.of("kelp").level)
        assertEquals(listOf("scarf", "glasses", "cushion", "beanie"), phone.growth.wears().map { it.id.key })
        assertFalse(phone.news.any { it is News.Wear })
    }

    @Test
    fun `one thing is worn at each place, and only what is there`() {
        var growth = Growth(pets = mapOf("nook" to Kept(total = experienceOf(15))))
        growth = growth.worn("nook", WearId("scarf")).worn("nook", WearId("beanie"))
        assertEquals(setOf(WearId("scarf"), WearId("beanie")), growth.of("nook").wear)
        assertEquals("glasses go with a hat", 3, growth.worn("nook", WearId("glasses")).of("nook").wear.size)
        growth = growth.worn("nook", WearId("bell"))
        assertEquals(setOf(WearId("beanie"), WearId("bell")), growth.of("nook").wear)
        assertEquals(growth, growth.worn("nook", WearId("cape")))
        assertEquals(setOf(WearId("beanie")), growth.worn("nook", WearId("bell")).of("nook").wear)
        assertEquals(emptySet<WearId>(), growth.worn("nook", null).of("nook").wear)
        assertEquals("Otto", growth.named("nook", "  Otto ").of("nook").name)
        assertNull(growth.named("nook", " ").of("nook").name)
    }

    @Test
    fun `a wish is granted once, and three of them are a full day`() {
        val phone = Phone()
        phone.did(Deed.Snooze) // Opens the day without granting a first-day wish.
        val three = listOf("stroke", "read", "allcare").map(::WishId)
        phone.growth = phone.growth.copy(today = phone.growth.today!!.copy(wishes = three, granted = emptyList(), counts = emptyMap()))
        assertEquals(8 + 10, phone.did(Deed.Read))
        assertEquals(5 + 10, phone.did(Deed.Care, how = setOf(How.Stroke)))
        assertEquals(5, phone.did(Deed.Care, how = setOf(How.Stroke)))
        assertEquals(10, phone.did(Deed.Care, how = setOf(How.Treat)))
        assertEquals(three.toSet(), phone.news.filterIsInstance<News.Wished>().map { it.wish }.toSet())
        assertEquals(1, phone.growth.badge(BadgeId("allwishes")).step)
        assertTrue(phone.growth.wish(Wishes.of(WishId("allcare"))!!, phone.day).granted)
    }

    @Test
    fun `wishes stay the same all day and never ask for what was never done`() {
        val phone = Phone()
        repeat(200) {
            val before = Wishes.of(phone.day, phone.growth)
            assertEquals(WishesADay, before.map { it.count }.distinct().size)
            assertTrue(before.all { it.needs == null || phone.growth[it.needs!!] > 0 })
            listOf(Deed.Message, Deed.Read, Deed.Settle).forEach { deed ->
                phone.pass(Hour)
                phone.did(deed)
                assertEquals(before, Wishes.of(phone.day, phone.growth))
            }
            phone.sleep()
        }
        assertEquals(0, phone.growth[Count.Reviews])
    }

    @Test
    fun `at most one find a day, never one twice, and all of them in the end`() {
        val phone = Phone()
        repeat(400) { round ->
            phone.sleep(if (round % 6 == 5) 3 else 1)
            phone.news.clear()
            phone.did(Deed.Message)
            assertTrue(phone.news.count { it is News.Found } <= 1)
            phone.pass(Hour)
            phone.did(Deed.Message)
            assertTrue(phone.news.count { it is News.Found } <= 1)
        }
        assertEquals(Finds.all.map { it.id }.toSet(), phone.growth.finds.keys)
        assertEquals(1, phone.growth.badge(BadgeId("sock")).step)
    }

    @Test
    fun `the nearest achievements come first, and the latest are the last ones earned`() {
        val beginning = Growth().nearest(3)
        assertEquals(listOf("firstwords", "answers", "reader"), beginning.map { it.id.key })
        assertEquals(emptyList<Badge>(), Growth().latest(3))
        val growth = Growth(
            counts = mapOf("Messages" to 480, "Answers" to 2, "Reads" to 99, "Plans" to 45, "Tickled" to 0),
            earned = mapOf(BadgeId("firstwords") to listOf(10L), BadgeId("conversation") to listOf(30L), BadgeId("reader") to listOf(12L), BadgeId("planner") to listOf(20L, 21L), BadgeId("answers") to listOf(9L), BadgeId("later one") to listOf(99L)),
        )
        assertEquals(listOf("reader", "conversation", "planner"), growth.nearest(3).map { it.id.key })
        assertEquals("from 100 to 500", 0.95f, growth.badge(BadgeId("conversation")).share, 0.001f)
        assertEquals(listOf("conversation", "planner", "reader"), growth.latest(3).map { it.id.key })
        assertTrue("a secret is never given away", Growth(counts = mapOf("Messages" to 1023)).nearest(80).none { it.hidden })
    }

    @Test
    fun `the registries hold together`() {
        assertTrue(Badges.all.size >= 60)
        assertEquals(Badges.all.size, Badges.all.map { it.id }.distinct().size)
        assertTrue(Badges.all.count { it.hidden } >= 5)
        for (badge in Badges.all) assertTrue(badge.id.key, badge.steps.size in 1..4 && badge.steps == badge.steps.sorted().distinct() && badge.steps.first() > 0)
        assertEquals(40, Finds.all.map { it.id }.distinct().size)
        assertTrue(Wishes.all.map { it.id }.distinct().size >= 20)
        val levels = Wears.all.map { it.level }
        assertEquals(3, levels.first())
        assertTrue("something new at least every third level", levels.zipWithNext().all { (one, next) -> next - one in 1..3 })
        assertTrue("a new form is enough for its level", levels.none { it in FormLevels })
        assertEquals(Wears.all.size, Wears.all.map { it.id }.distinct().size)
        assertEquals(How.entries.toSet(), Hows.keys)
        assertEquals(Deed.entries.toSet(), Worths.keys)
    }

    @Test
    fun `the sky is right`() {
        for (full in listOf(LocalDate.of(2024, 9, 18), LocalDate.of(2025, 10, 7), LocalDate.of(2026, 3, 3), LocalDate.of(2026, 12, 24)))
            assertTrue("$full", (-1L..1L).any { full.plusDays(it).fullMoon() })
        assertEquals(12, (0L until 354).count { LocalDate.of(2026, 1, 1).plusDays(it).fullMoon() })
        val phone = Phone()
        phone.did(Deed.Message)
        phone.sleep(367)
        phone.did(Deed.Message)
        phone.sleep()
        phone.did(Deed.Message)
        assertEquals(1, phone.growth[Count.Birthdays])
    }

    @Test
    fun `a saved state from a later version is read and kept`() {
        val later = """{"version":2,"pets":{"nook":{"total":500,"hat":"x"}},"counts":{"Messages":7,"Unknown":3},"earned":{"unheard":[1]},"new":{}}"""
        val growth = WireJson.decodeFromString(Growth.serializer(), later).after(Did(Deed.Message, "a", 0, 0), "nook").growth
        assertEquals(8, growth[Count.Messages])
        assertEquals(3, growth.counts["Unknown"])
        assertEquals(listOf(1L), growth.earned[BadgeId("unheard")])
    }

    @Test
    fun `it stays small`() {
        val phone = Phone()
        repeat(500) {
            Deed.entries.forEach { deed -> repeat(12) { phone.pass(Minute); phone.did(deed) } }
            phone.sleep()
        }
        val size = WireJson.encodeToString(Growth.serializer(), phone.growth).length
        assertTrue("$size", size < 40_000)
    }

    @Test
    fun `retired and extra seasonal steps remain in the album only for those who earned them`() {
        val dates = mapOf(BadgeId("leapday") to listOf(11L), BadgeId("solstice") to listOf(10L, 20L, 40L))
        val kept = Growth(earned = dates)
        assertFalse(Badges.all.any { it.id.key in setOf("clock", "leapday", "friday", "power") })
        for ((id, days) in dates) {
            assertEquals(days, kept.badge(id).days)
            assertEquals(days.size, Badges.album(kept).single { it.id == id }.steps.size)
            assertNull(kept.badge(id).next)
        }
        assertEquals(365, Badges.of(BadgeId("together"))!!.steps.last())
    }

    @Test
    fun `three distinct wishes are possible even if there are no treats yet`() {
        for (day in 1L..365L) {
            val first = Wishes.of(day, Growth())
            assertEquals(1, first.count { it.kind == Wish.Kind.Pet })
            assertTrue(first.any { it.count == Count.Strokes })
            val later = Wishes.of(day, Growth(counts = mapOf("Wishes" to 3)))
            assertEquals(1, later.count { it.kind == Wish.Kind.Pet })
            assertEquals(3, later.map { it.count }.distinct().size)
            assertFalse(later.any { it.id.key == "play" || it.id.key == "romp" })
        }
    }

    @Test
    fun `a returned pet can complete its collection without taking a day off`() {
        val phone = Phone()
        repeat(365) { phone.sleep(); phone.did(Deed.Care, how = setOf(How.Stroke)) }
        assertEquals(Finds.all.map { it.id }.toSet(), phone.growth.finds.keys)
    }
}
