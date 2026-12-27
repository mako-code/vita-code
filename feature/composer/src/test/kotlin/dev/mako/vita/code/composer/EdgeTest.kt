package dev.mako.vita.code.composer

import org.junit.Assert.assertTrue
import org.junit.Test

/** The box reaches to the sides of the screen, where Android takes a finger that moves a little for Back. */
internal class EdgeTest : CardTest() {
    @Test
    fun `a thumb that gives a little on Send or the plus does not leave the chat`() = with(stage) {
        offer(Three); open(); type("Fix the login"); turn(400)
        val kept = generateSequence(listOf(window())) { level -> level.flatMap { view -> (view as? android.view.ViewGroup)?.let { group -> List(group.childCount, group::getChildAt) }.orEmpty() }.ifEmpty { null } }.flatten().flatMap { it.systemGestureExclusionRects }.toList()
        for (name in listOf("Send", "Add photos or files")) {
            val button = place(name)
            assertTrue("$name at $button is Android's: $kept", kept.any { it.left <= button.left + 1 && it.right >= button.right - 1 && it.top <= button.top + 1 && it.bottom >= button.bottom - 1 })
        }
    }
}
