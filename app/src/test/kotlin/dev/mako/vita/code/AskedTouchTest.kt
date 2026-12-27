package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Px = 2.625f

/** The line below the name of a chat, while somebody reads further up. */
class AskedTouchTest : SendStays() {
    @Test fun `a touch on what was asked leads there, and one on the name or the picture still opens the menu`() = phone { mac, _ ->
        Talk(mac, "read", "Faster settings page").apply {
            repeat(5) { turn("Question ${it + 1}", (1..14).joinToString("\n\n") { line -> "Answer ${it + 1}, line $line. Two rows of the list were drawn again for every new message." }) }
            tell()
        }
        follow("vitacode://threads/${mac.id}/read"); until("the chat") { sees("Answer 5, line 14") }; turn(1_200)
        val hand = Hand(this)
        fun line() = stops().single { it.says().startsWith("You asked: ") }
        fun menu() = stops().any { it.says().startsWith("Archive") || it.says().startsWith("Find") }
        scroll(-1_500f); elapsed(1_200)
        val asked = line().says().removePrefix("You asked: ")
        assertTrue(asked, asked.startsWith("Question ")); assertFalse("the question itself is out of sight", bubbles(asked) > 0)

        // The name is right above the line, and the picture before it.
        val name = places("Faster settings page").minBy { it.top }; val at = line().boundsInRoot
        assertTrue("$name above $at", name.bottom <= at.top + 1f)
        for (place in listOf(Offset(name.center.x, name.bottom - 3f), Offset(name.left - 30 * Px, name.center.y))) {
            hand.tap(place); turn(900); assertTrue("a menu from $place: ${spoken()}", menu()); assertEquals(0, bubbles(asked)); back(900)
        }

        // A finger that pushes the header aside means no touch.
        hand.swipe(at.center, at.center + Offset(-60 * Px, 0f)); turn(1_200)
        assertEquals("still where it was", 0, bubbles(asked)); assertFalse(menu())

        hand.tap(line().boundsInRoot.center); turn(1_800)
        assertFalse("and no menu", menu()); assertEquals(1, bubbles(asked))
        val there = places(asked).filter { it.top > 200f }.minOf { it.top }
        assertTrue("its question stands in the upper part: $there", there < activity.window.decorView.height * 0.45f)
        assertFalse("nothing says it twice", stops().any { it.says() == "You asked: $asked" })

        // A screen reader is told what a touch does.
        scroll(900f); turn(1_200)
        assertEquals("Go to your question", line().config.getOrNull(SemanticsActions.OnClick)?.label)
    }
}
