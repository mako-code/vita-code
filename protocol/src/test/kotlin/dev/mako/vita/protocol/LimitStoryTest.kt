package dev.mako.vita.protocol

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LimitStoryTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val opened = Instant.parse("2026-12-19T00:00:00Z").toEpochMilli()
    private val resets = opened + 7 * day

    private fun account(name: String, used: Double, checked: Long, reset: Long? = resets, minutes: Long? = 7 * 1440, kind: String = "weekly") = LimitAccount(
        name, "codex", name, null, null, null, emptyList(), null, null,
        LimitReport(Instant.ofEpochMilli(checked).toString(), listOf(LimitWindow("w", kind, "Weekly", used, reset?.let { Instant.ofEpochMilli(it).toString() }, minutes))),
    )

    private fun story(now: Long, vararg accounts: LimitAccount, readings: List<LimitReading> = emptyList(), tokens: List<TokenSlot> = emptyList()) =
        LimitStory.of(collectLimitPools(accounts.toList(), now).single().windows.single(), now, { readings }, tokens)

    private fun LimitForecast.width() = best - worst

    @Test
    fun `with only today's value the line runs evenly from a full limit and the pace goes on`() {
        val now = opened + 2 * day
        val story = story(now, account("a", 20.0, now))!!
        assertEquals(1.0, story.leftAt(opened)!!.left, 1e-9)
        assertEquals(0.9, story.leftAt(opened + day)!!.left, 1e-9)
        assertFalse("between two known values it is a guess", story.leftAt(opened + day)!!.sure)
        assertTrue(story.leftAt(now)!!.sure)
        assertNull("the line ends with the last value", story.leftAt(now + hour))
        // 10 % a day for 5 more days.
        assertEquals(0.3, story.forecast!!.end, 1e-9)
        assertEquals(0.5, story.forecast!!.leftAt(now + 3 * day), 1e-9)
        assertNull(story.forecast!!.runsOut)
        assertEquals(1.0 to 0.0, story.even)
    }

    @Test
    fun `what the phone read is on the line and token counts say when the rest went`() {
        val now = opened + 3 * day
        val readings = listOf(LimitReading(opened + 2 * day, 10.0, resets + 60_000), LimitReading(opened + day, 90.0, resets - 7 * day))
        val tokens = listOf(TokenSlot(opened, opened + day, 0), TokenSlot(opened + day, opened + 2 * day, 500), TokenSlot(opened + 2 * day, opened + 3 * day, 900))
        val story = story(now, account("a", 40.0, now), readings = readings, tokens = tokens)!!
        assertEquals("a reading of the window before does not count", 1.0, story.leftAt(opened + day)!!.left, 1e-9)
        assertEquals(0.95, story.leftAt(opened + 36 * hour)!!.left, 1e-9)
        assertEquals(0.9, story.leftAt(opened + 2 * day)!!.left, 1e-9)
        assertTrue(story.leftAt(opened + 2 * day)!!.sure)
        assertEquals(0.6, story.left, 1e-9)
        assertTrue("it never rises", story.points.zipWithNext().all { (a, b) -> b.left <= a.left + 1e-9 && b.at > a.at })
    }

    @Test
    fun `the fan narrows with even use and with time, and is wide at first`() {
        fun even(days: Int) = (0 until days * 2).map { TokenSlot(opened + it * day / 2, opened + (it + 1) * day / 2, 100) }
        fun after(days: Int, tokens: List<TokenSlot>) = story(opened + days * day, account("a", 8.0 * days, opened + days * day), tokens = tokens)!!.forecast!!
        val early = after(1, emptyList())
        val steady = after(4, even(4))
        val bursts = after(4, even(4).mapIndexed { i, it -> it.copy(tokens = if (i == 1) 800 else 0) })
        assertTrue("one day says little: ${early.width()}", early.width() > 0.4)
        assertTrue("${steady.width()} < ${bursts.width()}", steady.width() < bursts.width() * 0.6)
        assertTrue(steady.width() < 0.25)
        assertTrue("the pace lies inside", early.end in early.worst..early.best && early.best < early.left)
        assertTrue("later is surer", after(6, even(6)).width() < steady.width())
    }

    @Test
    fun `it says when nothing will be left`() {
        val now = opened + 2 * day
        val forecast = story(now, account("a", 60.0, now))!!.forecast!!
        assertEquals(0.0, forecast.end, 1e-9)
        // 30 % a day and 40 % left.
        assertEquals((now + 32 * hour).toDouble(), forecast.runsOut!!.toDouble(), 1_000.0)
        assertEquals(0.0, forecast.leftAt(resets - hour), 1e-9)
        assertTrue("some ways last longer", forecast.endOf(1.0) > forecast.endOf(0.0))
    }

    @Test
    fun `without use, time or a reset there is no fan`() {
        val now = opened + 2 * day
        assertNull(story(now, account("a", 0.0, now))!!.forecast)
        assertNull("minutes after the reset", story(opened + 20 * 60_000, account("a", 1.0, opened + 20 * 60_000))!!.forecast)
        assertNull(story(now, account("a", 20.0, now, reset = null)))
        assertNull(story(now, account("a", 20.0, now, minutes = null, kind = "other")))
        assertNotNull("a week is a week long", story(now, account("a", 20.0, now, minutes = null)))
        assertNull("its reset is past", story(resets + hour, account("a", 20.0, now)))
    }

    @Test
    fun `an old value ends the line where it was read`() {
        val now = opened + 3 * day
        val story = story(now, account("a", 20.0, opened + 2 * day))!!
        assertEquals(opened + 2 * day, story.at)
        assertEquals(0.3, story.forecast!!.end, 1e-9)
    }

    @Test
    fun `several accounts are one line from when all are open to the first reset`() {
        val now = opened + 3 * day
        val story = story(now, account("a", 30.0, now), account("b", 10.0, now, reset = resets + day))!!
        assertEquals(opened + day, story.from)
        assertEquals(resets, story.until)
        assertEquals(0.8, story.left, 1e-9)
        assertEquals("one opened a day before", (6 / 7.0 + 1) / 2, story.even.first, 1e-9)
        assertEquals(1 / 14.0, story.even.second, 1e-9)
        // 10 % a day of one and 5 % a day of the other, each half of the pool, for four days.
        assertEquals(0.5, story.forecast!!.end, 1e-9)
    }
}
