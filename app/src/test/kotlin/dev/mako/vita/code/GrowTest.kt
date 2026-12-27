package dev.mako.vita.code

import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A chat grows out of its row, and closes back into it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GrowTest {
    @Test
    fun `title, tile and bar go with it, there and back`() = workday().use { mac ->
        val answer = "Prices round half up now, in the cart, the invoice and the emails."
        with(Phone()) {
            join(mac)
            // Nobody asks, so the finished ones are in sight.
            mac.remove("allow"); mac.remove("ask")
            until("the list", 8_000) { sees("Round prices the same way everywhere") }; turn(700)
            val title = "Round prices the same way everywhere"
            repeat(2) { round ->
                tap(title, wait = 0)
                repeat(14) { turn(1); if (it % 2 == 1) shot("grow-$round-${it / 2}") }
                until("the chat", 8_000) { hears("Reply") || hears("Ask anything") }; turn(700)
                assertTrue("the title stands in the head: ${spoken().take(4)}", spoken().take(6).any { title in it })
                shot("grow-$round-9")
                holdBack(0.9f); shot("grow-$round-held"); cancelBack()
                assertTrue("a cancelled gesture leaves the chat open", hears("Ask anything"))
                back(wait = 0)
                repeat(12) { turn(1); if (it % 2 == 1) shot("shrink-$round-${it / 2}") }
                until("the row again", 8_000) { hears(title) && "New thread" in spoken() }; turn(500)
                assertTrue("and in the list it was opened from", on("Home"))
            }
            shot("grow-end")

            // One with a conversation. Seen before, it is uncovered with its words.
            mac.turn("long", "completed", System.currentTimeMillis() - 60_000, List(9) { "Paragraph ${it + 1}. The cart added the tax before it rounded, and the invoice did it the other way round, so both differed by a cent." }.joinToString("\n\n") + "\n\n" + answer)
            until("its row", 8_000) { sees("Task long") }; turn(700)
            tap("Task long"); until("the answer", 8_000) { sees(answer) }; turn(700)
            back(); until("the list again", 8_000) { on("Home") }; turn(500)
            tap("Task long", wait = 0)
            repeat(24) { turn(1); if (it % 2 == 1) shot("words-${(it / 2).toString().padStart(2, '0')}") }
            assertTrue("its last words are there", sees(answer))
            back(wait = 0)
            repeat(14) { turn(1); if (it % 2 == 1) shot("wordsback-${it / 2}") }
            end()
        }
    }
}
