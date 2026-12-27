package dev.mako.vita.code.composer.play

import dev.mako.vita.code.ui.play.Feeling
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which state of the message box gives which feeling. */
class FeelingsTest {
    @Test
    fun `every state has its feeling`() {
        val cases = listOf(
            BoxNow() to Feeling.Idle,
            BoxNow(writes = true) to Feeling.Listen,
            BoxNow(helps = true) to Feeling.Work,
            BoxNow(works = true) to Feeling.Work,
            BoxNow(asks = true) to Feeling.Ask,
            BoxNow(failed = true) to Feeling.Worry,
            BoxNow(rests = true) to Feeling.Sleep,
            BoxNow(online = false) to Feeling.Sleep,
        )
        for ((now, feeling) in cases) assertEquals("$now", feeling, feelingOf(now))
    }

    @Test
    fun `what needs the user comes before everything else`() {
        val all = BoxNow(asks = true, failed = true, rests = true, online = false, writes = true, helps = true, works = true)
        assertEquals(Feeling.Ask, feelingOf(all))
        assertEquals("whoever writes is looked at while the agent works", Feeling.Listen, feelingOf(all.copy(asks = false)))
        assertEquals("nothing is worked on where nobody answers", Feeling.Sleep, feelingOf(BoxNow(works = true, online = false)))
        assertEquals("a new turn makes up for the one that failed", Feeling.Work, feelingOf(BoxNow(works = true, failed = true)))
    }
}
