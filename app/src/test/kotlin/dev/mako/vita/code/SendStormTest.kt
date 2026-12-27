package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Fifty messages in a row with a real finger, in new and in open chats, while the line comes and goes. Whoever presses Send sees the chat it went to, and the message there once. */
abstract class SendStorm(one: Int) : SendStays() {
    /** VITA_SEED tries other chances, three with each. */
    private val seed = one + 3 * ((System.getenv("VITA_SEED")?.toInt() ?: 1) - 1)
    protected fun storm() = phone { mac, talks ->
        val dice = Random(seed); println("STORM seed $seed")
        val host = graph.environments.connections.value!!.first()
        val hand = Hand(this)
        val chats = mutableListOf("t")
        val sent = LinkedHashMap<String, String>()
        fun drops() { mac.away = true; until("the line is gone") { host.link.value != Link.Online } }
        fun returns() { mac.away = false; host.wake() }
        repeat(50) { round ->
            talks.slow = dice.nextLong(20, 900)
            val text = "Message number ${100 + round}"
            val fresh = dice.nextInt(3) == 0
            keyboard(0)
            if (fresh) { workspace.fromOutside.open(Route.NewThread()); until("the box") { hears("What should happen?") } }
            else { val id = chats.random(dice); if (app.watch.openThread?.second != id) workspace.fromOutside.open(Route.Thread(host.id, id)); until("the chat") { app.watch.openThread?.second == id && sendable() } }
            animate(700); keyboard(1_000); animate(200)
            type(text)
            val line = dice.nextInt(6)
            if (line == 0 && !mac.away) drops()
            if (line == 1 && mac.away) returns()
            until("Send can be pressed for $text") { sendButton() != null }; animate(150)
            val how = dice.nextInt(4); val at = onSend()
            println("STORM $round ${if (fresh) "new" else app.watch.openThread?.second} line $line away ${mac.away} touch $how slow ${talks.slow}")
            when (how) {
                0 -> { hand.tap(at); hand.tap(at) }
                1 -> hand.swipe(at, at + Offset(0f, 40f), steps = 3)
                2 -> { hand.tap(at); repeat(8) { keyboard(1_000 - 125 * (it + 1)); frame(16) }; hand.tap(at) }
                else -> hand.tap(at)
            }
            if (line == 2 && !mac.away) drops()
            var seen: Route? = null
            repeat(60) { picture ->
                frame(16)
                if (picture == 20 && line == 3) if (mac.away) returns() else drops()
                val front = workspace.front
                assertTrue("seed $seed, message $round, picture $picture: Home is in front", front != null)
                if (front is Route.Thread) { assertTrue("seed $seed, message $round: from $seen to $front", seen == null || seen == front); seen = front }
            }
            until("$text is in its chat (seed $seed, message $round)", 12_000) { bubbles(text) == 1 }
            val chat = app.watch.openThread!!.second
            if (fresh) chats += chat else assertEquals(seen, workspace.front)
            sent[text] = chat
        }
        returns()
        until("all has gone out", 60_000) { graph.outbox.entries.value.isEmpty() }; turn(1_500)
        val arrived = mac.asked("orchestration.launchThread").distinctBy { it["commandId"].str() }.map { it["initialMessage"].obj()!!["text"].str()!! to it["threadId"].str()!! } +
            mac.asked("message.dispatch").distinctBy { it["commandId"].str() }.map { it["text"].str()!! to it["threadId"].str()!! }
        assertEquals("each once, and where it was sent (seed $seed)", sent.toList().sortedBy { it.first }, arrived.sortedBy { it.first })
    }

    private fun Phone.sendable() = hears("Add photos or files")
}

class SendStormOneTest : SendStorm(1) { @Test fun `fifty messages, first chances`() = storm() }
class SendStormTwoTest : SendStorm(2) { @Test fun `fifty messages, second chances`() = storm() }
class SendStormThreeTest : SendStorm(3) { @Test fun `fifty messages, third chances`() = storm() }
