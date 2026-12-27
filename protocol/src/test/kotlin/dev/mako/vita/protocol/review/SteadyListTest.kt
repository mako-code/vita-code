package dev.mako.vita.protocol.review

import org.junit.Assert.assertEquals
import org.junit.Test

class SteadyListTest {
    private fun rows(before: String, now: String) = steady(before.map(Char::toString), now.map(Char::toString)) { it }.joinToString("")

    @Test
    fun `what is read stays in its place, and news come in where they belong`() {
        assertEquals("the last one changed and does not jump to the top", "abcd", rows("abcd", "dabc"))
        assertEquals("a new one comes in on top", "xabcd", rows("abcd", "xdabc"))
        assertEquals("one that is gone leaves no hole", "acd", rows("abcd", "dac"))
        assertEquals("older ones go on below", "abcdef", rows("abcd", "dabcef"))
        assertEquals("a list asked for anew is in its own order", "dabc", rows("", "dabc"))
    }

    @Test
    fun `nothing is said to be empty when not everything could be read`() {
        val answered = listOf(SourceState.Answered)
        assertEquals(ListClaim.Nothing, listClaim(0, false, answered))
        assertEquals(ListClaim.Unsure, listClaim(0, false, answered, gaps = true))
        assertEquals(ListClaim.AtLeast, listClaim(4, false, answered, gaps = true))
        assertEquals(ListClaim.Exactly, listClaim(4, false, answered))
    }
}
