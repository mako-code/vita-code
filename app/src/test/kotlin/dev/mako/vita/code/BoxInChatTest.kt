package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.str
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun Talk.history() = apply { repeat(8) { turn("Question ${it + 1} about the list", "Answer ${it + 1}. " + "The list keeps its place while rows above it change their height. ".repeat(6)) } }

/** The message box under a real conversation, while somebody reads and an agent works. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BoxInChatTest {

    /** How high the box stands, in dp, in each of [frames] pictures. */
    private fun Phone.heights(frames: Int = 90): List<Float> = List(frames) { frame(); workspace.dockTaken / activity.resources.displayMetrics.density }

    private fun turns(way: List<Float>): Int {
        var turns = 0; var going = 0; var far = way.first()
        for (at in way) {
            val by = at - far
            if (going == 0 || by * going < 0) { if (abs(by) > 2f) { if (going != 0) turns++; going = if (by > 0) 1 else -1; far = at } } else far = at
        }
        return turns
    }

    @Test
    fun `the box says what happens only while the end is out of sight`() = StandInMac().use { mac ->
        val talk = Talk(mac, "t").history().apply { starts(); said("Go on"); answers("I look at the list first."); ran("rg stutter", "in_progress"); tell() }
        with(Phone()) {
            val host = join(mac); until("Home") { sees("Smooth chats list") }; turn(600)
            follow("vitacode://threads/${host.id}/t"); until("the conversation", 12_000) { sees("I look at the list first.") }; until("the box", 12_000) { hears("Add something while it works") }
            // It has just come. Counted in pictures, for a busy computer draws few of them in a second.
            heights(200)
            shot("chat-1-end")
            fun field() = stops().single { it.says().startsWith("Add something while it works") }.boundsInRoot
            val open = field()
            // An agent that takes its steps does not move the box.
            var steps = emptyList<Float>()
            for (step in 1..4) { talk.ran("step $step", "in_progress"); talk.tell(); steps = steps + heights(40) }
            assertTrue("the box moved: $steps", steps.max() - steps.min() < 0.5f); assertEquals(open, field())

            // Up in the conversation the bar is low and says it.
            val hand = Hand(this)
            val seen = arrayListOf<Float>()
            repeat(4) { hand.swipe(Offset(500f, 700f), Offset(500f, 1_500f)); seen += heights(40) }
            assertEquals("on the way up: $seen", 0, turns(seen)); assertTrue(seen.last() < seen.first() - 30f); shot("chat-2-reads")
            assertTrue("${spoken()}", stops().any { "step 4" in it.says() || "Running" in it.says() || "Thinking" in it.says() })

            // And back at the end it leaves in one movement with the box.
            val back = arrayListOf<Float>()
            val film = Film(this, "chat-back", from = 0.45f)
            var tries = 0
            while (back.isEmpty() || back.last() < seen.first() - 1f) { hand.swipe(Offset(500f, 1_500f), Offset(500f, 500f)); repeat(40) { back += heights(1); if (it % 3 == 0) film.shot("$tries.$it") }; assertTrue("the end was never reached", tries++ < 12) }
            back += heights(60); film.save(); shot("chat-3-back")
            assertEquals("on the way back: $back", 0, turns(back))

            // Near the end it stays as it is, however little somebody moves there.
            val near = arrayListOf<Float>()
            for (by in listOf(60f, 140f, -90f, 220f, -120f, 40f)) { hand.swipe(Offset(500f, 1_000f), Offset(500f, 1_000f + by), steps = 6); near += heights(50) }
            val still = heights(240)
            assertTrue("it never comes to rest: ${still.map { it.toInt() }}", still.max() - still.min() < 1f); assertTrue("turned ${turns(near)} times: ${near.map { it.toInt() }}", turns(near) <= 2)
            end()
        }
    }

}

/** What was written, with the app killed and the computer out of reach. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WordsOutliveTest {
    @Test
    fun `words outlive the app, and what is sent out of reach goes once`() = StandInMac().use { mac ->
        Talk(mac, "t").history().tell()
        with(Phone()) {
            val host = join(mac); until("Home") { sees("Smooth chats list") }
            follow("vitacode://threads/${host.id}/t"); until("the conversation", 12_000) { sees("Answer 8.") }; turn(700)
            type("Half a thought"); turn(600)
            kill(); until("the words are there again", 12_000) { graph.drafts.open(Drafts.thread(host.id, "t")).string == "Half a thought" }

            follow("vitacode://threads/${host.id}/t"); until("the box", 12_000) { hears("Half a thought") }
            mac.away = true; until("out of reach", 20_000) { host.link.value != Link.Online }; turn(1_500); shot("chat-4-away")
            tap("Queue"); until("it waits") { graph.outbox.entries.value.size == 1 }; turn(500); shot("chat-5-waits")
            assertTrue("the box is empty for the next one", graph.drafts.open(Drafts.thread(host.id, "t")).blank)
            assertFalse("said twice: ${spoken()}", spoken().count { "Half a thought" in it } > 1)
            type("And another one")
            mac.away = false; host.wake(); until("it goes", 30_000) { mac.asked("message.dispatch").isNotEmpty() }; turn(1_500)
            assertEquals(listOf("Half a thought"), mac.asked("message.dispatch").map { it["text"].str() })
            assertEquals("And another one", graph.drafts.open(Drafts.thread(host.id, "t")).string)
            end()
        }
    }
}
