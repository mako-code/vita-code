package dev.mako.vita.code.home

import org.junit.Assert.assertEquals
import org.junit.Test

/** A list that moves while a finger is already on its way. */
class AimTest {
    private val calm = Calm()
    private val touched = mutableListOf<String>()
    private val before = listOf(Lies("board:Working", 0, 40), Lies("a", 40, 140), Lies("b", 140, 240), Lies("c", 240, 340))
    private val after = listOf(Lies("board:Working", 0, 40), Lies("a", 40, 140), Lies("c", 140, 240), Lies("b", 240, 340))

    init { calm.touch = { key -> if (key.startsWith("board:")) null else ({ touched += key }) } }

    /** Whom a finger was meant for, or null for whatever it lands on. */
    private fun at(y: Float, time: Long): String? {
        touched.clear()
        calm.meant(y, time)?.invoke()
        return touched.singleOrNull()
    }

    @Test
    fun `a touch goes to what lay there when the hand set out`() {
        calm.lies(before, 10_000)
        calm.lies(after, 11_000)
        assertEquals("b lay there until a moment ago", "b", at(200f, 11_120))
        assertEquals("nothing has changed there, so its buttons work", null, at(60f, 11_120))
        assertEquals("a heading is nobody's thread", null, at(20f, 11_120))
        assertEquals("they have seen it since", null, at(200f, 11_700))
        calm.covers = { key, _ -> key == "a" }
        assertEquals("one that passes over it is not meant", "a", at(60f, 11_120))
    }

    @Test
    fun `a list that moves twice in a row is remembered from before the first time`() {
        calm.lies(before, 10_000)
        calm.lies(after, 11_000)
        calm.lies(after.map { Lies(it.key, it.top, it.bottom + 1) }, 11_080)
        assertEquals("b", at(200f, 11_200))
        assertEquals("seen by now", null, at(200f, 11_600))
    }

    @Test
    fun `scrolling and what the user moved themselves are no reason to doubt a touch`() {
        calm.lies(before, 10_000)
        calm.lies(null, 10_100)
        calm.lies(after, 11_000)
        assertEquals("scrolled", null, at(200f, 11_050))
        calm.hand(true, 12_000)
        calm.hand(false, 12_050)
        calm.lies(before, 12_200)
        assertEquals("a touch opened something", null, at(200f, 12_300))
        calm.lies(after, 14_000)
        assertEquals("b", at(200f, 14_100))
    }
}
