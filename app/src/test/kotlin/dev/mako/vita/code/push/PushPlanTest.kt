package dev.mako.vita.code.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushPlanTest {
    private val minute = 60_000L
    private val day = 24 * 60 * minute
    private val now = 1_000 * day
    private val all = newsWanted(whenNeeded = true, onlyWhenNeeded = false)
    private fun computer(asked: Long = now, word: String = "w", trouble: PushTrouble? = null, since: Long = now) =
        PushComputer(word, "s", "me", "https://r/u", "https://r/c", asked + AddressLivesMs, "t", now + 30 * day, all.associate { it.name to it.urgent }, asked, trouble, since)

    @Test
    fun `only what leads to an alert wakes a phone that sleeps`() {
        fun urgent(whenNeeded: Boolean, onlyWhenNeeded: Boolean) = newsWanted(whenNeeded, onlyWhenNeeded).filter { it.urgent }.map { it.name }
        assertEquals(listOf("thread.needs_input", "thread.run_settled"), urgent(whenNeeded = true, onlyWhenNeeded = false))
        assertEquals(listOf("thread.needs_input"), urgent(whenNeeded = true, onlyWhenNeeded = true))
        assertEquals(listOf("thread.run_settled"), urgent(whenNeeded = false, onlyWhenNeeded = false))
        assertTrue("a turn that failed is told in any case", newsWanted(whenNeeded = true, onlyWhenNeeded = true).any { it.name == "thread.run_settled" })
    }

    @Test
    fun `the latest an alarm can come is before a computer stops telling`() {
        // What was asked for just before an alarm is left alone by it, so the next one has to be in time for that too.
        val leftAlone = (0..60).map { it * minute }.filter { !computer(asked = now - it).due(now, all, "me") }.max()
        val latest = leftAlone + RenewEveryMs + RenewEveryMs * 3 / 4
        assertTrue("$latest", latest < LeaseMs)
        assertTrue(computer(asked = now - RenewEveryMs).due(now, all, "me"))
    }

    @Test
    fun `a computer reaches the phone for an hour, and a changed clock proves nothing`() {
        assertTrue(computer().reaches(now + LeaseMs - 1))
        assertFalse(computer().reaches(now + LeaseMs))
        assertFalse("set back", computer().reaches(now - day))
        assertTrue("and is asked again", computer().due(now - day, all, "me"))
        assertFalse("nothing was asked yet", computer().copy(held = emptyMap()).reaches(now))
    }

    @Test
    fun `another wish, another name or another relay is told at once`() {
        assertFalse(computer().due(now, all, "me"))
        assertTrue(computer().due(now, newsWanted(whenNeeded = true, onlyWhenNeeded = true), "me"))
        assertTrue(computer().due(now, all, "somebody else"))
    }

    @Test
    fun `who refused is left alone, and what may get better is tried again`() {
        assertFalse(computer(trouble = PushTrouble.Refused).due(now + 300 * day, all, "me"))
        assertFalse(computer(trouble = PushTrouble.TooOld).due(now + 60 * minute, all, "me"))
        assertTrue(computer(trouble = PushTrouble.TooOld).due(now + day, all, "me"))
        assertTrue(computer(trouble = PushTrouble.NoWay).due(now + RenewEveryMs, all, "me"))
        assertFalse(computer(trouble = PushTrouble.NoWay).reaches(now))
    }

    @Test
    fun `the sign-in is made anew before it ends`() {
        assertFalse(computer().needsSignIn(now + 26 * day))
        assertTrue(computer().needsSignIn(now + 28 * day))
        assertTrue(computer().copy(token = null).needsSignIn(now))
    }

    @Test
    fun `a push is owed since the first one, and a word nobody gave out is nothing`() {
        val book = PushBook("me", mapOf("a" to computer(word = "one"), "b" to computer(word = "two")))
        assertEquals(book, book.heard("three", now))
        val owed = book.heard("one", now + 5).heard("one", now + 3).heard("one", now + 9).owed
        assertEquals(mapOf("a" to now + 3), owed.mapValues { it.value.since })
        assertEquals(setOf("a", "b"), book.heardAny(now).owed.keys)
    }

    @Test
    fun `an address is made anew long before it ends, and one of a wrong clock at once`() {
        assertFalse(computer().needsSeal(now + 23 * 60 * minute))
        assertTrue(computer().needsSeal(now + 25 * 60 * minute))
        assertTrue(computer().sealed(now + 3 * day - 1))
        assertFalse(computer().sealed(now + 3 * day))
        assertTrue("made while the clock went ahead", computer().needsSeal(now - day))
        assertFalse("nobody is relied on past the end", computer().copy(sealedUntil = now + 5).reaches(now + 5))
    }

    /** Has a push come every [every] and looks whenever that is allowed. Answers after how many seconds each look was. */
    private fun looks(every: Long, hours: Long, found: Boolean): List<Long> {
        var book = PushBook("me", mapOf("a" to computer(word = "one")))
        return buildList {
            for (at in now..now + hours * 60 * minute step every) {
                book = book.heard("one", at)
                val turn = book.toLookAt(at)
                if (turn.isEmpty()) continue
                add((at - now) / 1_000)
                val before = book.owed
                book = book.looking(turn, at).lookedFor(before, turn)
                if (found) book = book.spared("a")
            }
        }
    }

    @Test
    fun `ten looks for nothing go through at once and then one in five minutes, whatever keeps asking for them`() {
        val flood = looks(every = 1_000, hours = 24, found = false)
        assertEquals(listOf(0L, 5, 10, 15, 20, 25, 30, 35, 40, 45, 300, 600, 900), flood.take(13))
        assertEquals("a day of it", 10 + 288, flood.size)
        assertEquals("ten in ten minutes wait for nothing", (0L..9).map { it * 60 }, looks(every = minute, hours = 1, found = false).take(10))
        assertEquals("nor does one every five minutes, all day", 24 * 12 + 1, looks(every = 5 * minute, hours = 24, found = false).size)
        assertEquals("one that finds something is never held back", 7_201, looks(every = 1_000, hours = 2, found = true).size)
    }

    @Test
    fun `a computer that wastes looks takes none from another`() {
        var book = PushBook("me", mapOf("a" to computer(word = "one"), "b" to computer(word = "two")))
        repeat(20) { book = book.heard("one", now).looking(setOf("a"), now) }
        assertEquals(LookBackMs, book.nextLook(now))
        assertEquals(setOf("b"), book.heard("two", now).toLookAt(now))
    }

    @Test
    fun `a clock that was set back holds no look up, and the next one counts by the new time`() {
        val ahead = Looks().begun(now + day).begun(now + day)
        assertEquals(0L, ahead.wait(now))
        val after = ahead.begun(now)
        assertTrue(after.wait(now + 5_000) <= LookBackMs)
        assertEquals("all are back as soon as after any ten", 0L, after.wait(now + 10 * LookBackMs))
    }

    @Test
    fun `what was looked for is not due again until something new comes`() {
        val heard = PushBook("me", mapOf("a" to computer(word = "one"))).heard("one", now)
        val looked = heard.looking(setOf("a"), now).lookedFor(heard.owed, setOf("a"))
        assertNull(looked.nextLook(now + day))
        assertTrue(looked.owed.getValue("a").said)
        assertEquals(setOf("a"), looked.heard("one", now).toLookAt(now + day))
        assertEquals("nor when the computer answers again", setOf("a"), looked.answers("a").toLookAt(now + day))
        val meanwhile = heard.looking(setOf("a"), now).heard("one", now + 1).lookedFor(heard.owed, emptySet())
        assertTrue("a push during the look is due after it", meanwhile.owed.getValue("a").due)
    }

    @Test
    fun `whoever was given an address takes the name with it, however it goes`() {
        val book = PushBook("me", mapOf("a" to computer(word = "one"), "b" to computer(word = "two")))
        assertTrue("removed", book.without(setOf("a")).leaving)
        assertTrue("switched off", book.takenBack("b").leaving)
        assertEquals("and still known until it was told", setOf("a", "b"), book.takenBack("b").computers.keys)
        assertTrue("switched off, forgotten, and removed afterwards", book.takenBack("b").with("b", null).without(setOf("a")).leaving)
        val renamed = book.takenBack("b").left().copy(installation = "another")
        assertFalse("once the name is gone nothing is left to take back", renamed.takenBack("b").without(setOf("a")).leaving)
        val never = PushBook("me", mapOf("a" to computer(word = "one"), "c" to PushComputer("", "", "", "", "", trouble = PushTrouble.TooOld)))
        assertFalse("one that never got an address costs no name", never.takenBack("c").without(setOf("a")).leaving)
    }

    @Test
    fun `no wait is longer than five minutes, a second push never makes one longer, and what is found costs nothing`() {
        var book = PushBook("me", mapOf("a" to computer(word = "one"), "b" to computer(word = "two")))
        var at = now
        val waits = ArrayList<Long>()
        repeat(14) {
            book = book.heard("one", at)
            val wait = book.nextLook(at)!!
            waits += wait / 1_000
            // More pushes come while it waits. Each looks like the one before it.
            for (later in listOf(wait / 3, wait - 1).filter { it > 0 }) assertEquals(wait - later, book.heard("one", at + later).heard("one", at + later).nextLook(at + later))
            at += wait
            val before = book.owed
            book = book.looking(book.toLookAt(at), at).lookedFor(before, emptySet())
        }
        assertEquals(listOf(0L) + List(9) { 5L } + listOf(255L, 300L, 300L, 300L), waits)
        // A second later the computer has real news. Its push looks like every one before it.
        at += 1_000
        book = book.heard("one", at)
        assertEquals(LookBackMs - 1_000, book.nextLook(at))
        assertEquals("another computer is not held back", setOf("b"), book.heard("two", at).toLookAt(at))
        // The look that was the last one had found something after all, as the list says that is read now.
        assertEquals(0L, book.spared("a").nextLook(at))
        assertEquals("and that is said only once", book.spared("a"), book.spared("a").spared("a"))
    }

    @Test
    fun `the next end is the first one`() {
        val book = PushBook("me", mapOf("a" to computer(asked = now - 20 * minute), "b" to computer(asked = now), "c" to computer(trouble = PushTrouble.TooOld)))
        assertEquals(now + 40 * minute, book.nextEnd(now))
        assertEquals(setOf("a", "b"), book.reaching(now))
        assertNull(book.nextEnd(now + day))
    }
}
