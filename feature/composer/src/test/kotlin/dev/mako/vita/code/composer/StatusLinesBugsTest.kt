package dev.mako.vita.code.composer

import org.junit.Assert.assertTrue
import org.junit.Test

internal class StatusLinesBugsTest : StandInTest() {
    @Test
    fun `a long draft notice scrolls to the last line`() = with(stage) {
        val notice = (1..24).joinToString("\n") { "File $it failed" }
        draft().notice = notice
        thread(host, "t")
        until("the notice") { sees(notice) }
        turn(700)
        val top = lies(notice).top
        readCard()
        assertTrue("the notice scrolled", lies(notice).top < top)
        assertTrue("the last line is visible", place(notice).bottom >= lies(notice).bottom - 1)
    }
}
