package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a message leaves to the user, from Home on, over the end of the app and a phone that is turned. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapKeptTest {
    private val raw = "Go with [CSV | Which format? | JSON] and send it to [which customer? | Miller | Novak]."

    @Test
    fun `it is still there tomorrow, and answered it stays answered`() = writer().use { mac ->
        val talk = Talk(mac, "t", "Export of the orders").apply { turn("Build an export", "The export works. CSV or JSON, and for which customer?")
            // It has just ended, and nobody has looked at it since.
            val now = java.time.Instant.now().minusSeconds(120); tell(row = ""","latestRunRequestedAt":"$now","latestRunStartedAt":"$now","latestRunCompletedAt":"$now","latestUserMessageAt":"$now","updatedAt":"$now","lastVisitedAt":"${now.minusSeconds(9_000)}"""")
        }
        with(Phone()) {
            val host = join(mac); until("Home") { sees("Export of the orders") }; turn(900)
            val key = Drafts.thread(host.id, talk.id)
            fun draft() = graph.drafts.open(key)
            fun stands() = draft().gaps.map { draft().string.substring(it.start, it.end) to it.answered }

            // Asked for on Home, it opens the chat, and the card comes there.
            mac.texts.writes = { Thread.sleep(300); raw }
            until("the card on Home") { sees("Draft a reply") }; tap("Draft a reply", wait = 900)
            until("the card") { sees("1 of 2") && sees("Which format?") }; turn(900); shot("kept-1-from-home")
            assertEquals("Go with CSV and send it to which customer?.", draft().string)
            assertEquals("what the model was asked is the thread's own", 1, mac.texts.asked.count { "CSV or JSON, and for which customer?" in it.material })
            assertTrue("${wrongs()}", wrongs().isEmpty())

            // Turned on its side with the card open, and back.
            fold("w891dp-h411dp-land-420dpi"); turn(1_200); shot("kept-2-turned"); sameWidth(); assertEquals(listOf("CSV" to false, "which customer?" to false), stands())
            fold("w411dp-h891dp-port-420dpi"); turn(1_200)
            if (!sees("1 of 2")) tap("Which format? CSV")
            until("the card") { sees("1 of 2") && sees("JSON") }
            // A touch can publish the draft change synchronously inside the click.
            Hand(this).tap(stops().last { it.says() == "JSON" }.boundsInRoot.center)
            turn(1_500)
            assertTrue("the next question stays open", sees("2 of 2") && sees("Novak"))
            assertEquals(listOf("JSON" to true, "which customer?" to false), stands())

            // The app ends in the middle of it, before the second one is answered.
            kill(); until("the words are there again", 12_000) { draft().string == "Go with JSON and send it to which customer?." }
            follow("vitacode://threads/${host.id}/${talk.id}"); until("the box", 12_000) { hears("Go with JSON") }; turn(900); shot("kept-3-again")
            assertFalse("nothing comes up by itself the second time", sees("2 of 2")); assertEquals(listOf("JSON" to true, "which customer?" to false), stands())
            tap("Which customer? Not answered yet"); until("with all that was offered") { sees("Miller") && sees("Novak") }; tap("Novak"); until("it goes") { !sees("2 of 2") }; turn(900)
            assertTrue(draft().gaps.isEmpty())

            Film(this, "kept-sends", from = 0.4f).let { film -> film.shot("before"); tap("Send", wait = 0); film.roll(60, each = 2); film.save() }
            until("sent") { mac.asked("message.dispatch").size == 1 }; assertEquals("Go with JSON and send it to Novak.", mac.asked("message.dispatch").single()["text"].str())
            end()
        }
    }
}

/** The card stands on the box, and both end at the same two lines. */
private fun Phone.sameWidth() {
    val dp = activity.resources.displayMetrics.density
    val card = stops().last { it.config.getOrNull(SemanticsProperties.PaneTitle) == "Which format?" }.boundsInRoot
    // The first and the last thing in the box, each as far from its side.
    val plus = stops().last { it.says() == "Add photos or files" }.boundsInRoot
    val send = stops().last { it.says() == "Send" }.boundsInRoot
    assertEquals("$card, $plus", plus.left - 4 * dp, card.left, 2 * dp)
    assertEquals("$card, $send", send.right + 4 * dp, card.right, 2 * dp)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GapHandTest {
    @Test
    fun `it stays away from a hand that moves the chat`() = writer().use { mac ->
        val talk = Talk(mac, "t", "Export of the orders").apply { repeat(9) { turn("Question ${it + 1}", "Answer ${it + 1}. " + "The list keeps its place while rows above it change their height. ".repeat(6)) }; tell() }
        with(Phone()) {
            val host = join(mac); until("Home") { sees("Export of the orders") }; turn(700)
            follow("vitacode://threads/${host.id}/${talk.id}"); until("the conversation", 12_000) { sees("Answer 9.") }; turn(1_200)
            val hand = Hand(this); val key = Drafts.thread(host.id, talk.id); val draft = graph.drafts.open(key)
            mac.texts.writes = { "Go with [CSV | Which format? | JSON] and send it to [which customer? | Miller | Novak]." }
            // A finger pulls the chat to and fro at its end, for as long as the words take to come.
            var at = 0
            fun pulls(times: Int) = repeat(times) { at++; hand.move(Offset(500f, 900f + kotlin.math.abs(at % 80 - 40) * 4f)) }
            hand.down(Offset(500f, 900f)); pulls(30); val before = places("Answer 9.").first().top; pulls(17); assertTrue("it moves", places("Answer 9.").first().top != before)
            graph.smart.draftReply(key, dev.mako.vita.code.data.ThreadKey(host.id, talk.id)); until("the draft") { pulls(1); draft.string.isNotEmpty() }
            pulls(140); assertFalse(sees("1 of 2"))
            hand.up(Offset(500f, 900f)); turn(1_500)
            assertFalse(sees("1 of 2")); assertTrue("the marks say it", hears("Which format? CSV")); end()
        }
    }
}
