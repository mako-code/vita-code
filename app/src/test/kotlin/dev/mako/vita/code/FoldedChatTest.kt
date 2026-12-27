package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.FoldTurns
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.get
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Yesterday = 26 * 3_600_000L

/** Eight answered questions. The answers of the first two are long enough for a summary. */
private fun Talk.answered() = apply { repeat(8) { turn("Question ${it + 1} about the list", "Answer ${it + 1}. " + "The list keeps its place while rows above it change their height. ".repeat(if (it < 2) 7 else 2)) } }

/** A chat of yesterday in the whole app, with a computer that searches it and writes its summaries. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldedChatTest {
    private fun Phone.up() = Hand(this).let { hand -> repeat(5) { hand.swipe(Offset(500f, 600f), Offset(500f, 1_500f)); turn(300) } }
    private fun Phone.folded(question: String) = stops().any { stop -> stop.says().contains(question) && stop.config.toString().contains("Folded") }

    @Test
    fun `yesterday's turns are rows, with a summary for those that stay in sight, and a search opens them`() = StandInMac().use { mac ->
        mac.config = json("""{"settings":{"textGenerationModelSelection":{"instanceId":"codex","model":"m"}},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}""")
        mac.texts.writes = { asked -> "<recap>Summed up: ${Regex("Question \\d").find(asked.material)?.value}.</recap>" }
        mac.answers["orchestration.searchThread"] = { asked ->
            val at = (asked["index"].long() ?: 0) % 2
            // The newest hit first, as the real one counts them.
            json("""{"totalMatches":2,"activeIndex":$at,"match":{"entryId":"${if (at == 0L) "mi6" else "mi4"}","runId":"${if (at == 0L) "r3" else "r2"}","occurrence":0}}""")
        }
        Talk(mac, "t", ago = Yesterday).answered().tell()
        with(Phone()) {
            val host = join(mac); until("Home") { sees("Smooth chats list") }; turn(600)
            follow("vitacode://threads/${host.id}/t"); until("the latest turn", 12_000) { sees("Answer 8.") }; until("rows") { folded("Question 7") }; turn(800); shot("app-1-folded")
            assertEquals("short answers need no model", 0, mac.texts.asked.count { "Answer 7" in it.material })
            up(); until("the first one") { folded("Question 1") }
            assertFalse("folded turns keep the answer behind the chevron", sees("Answer 1. The list keeps"))
            stops().filter { it.says().contains("Show reply preview") && it.clicks }
                .minBy { it.boundsInRoot.top }.config[SemanticsActions.OnClick].action!!()
            until("first answer preview") { folded("Question 1") && sees("Answer 1. The list keeps") }
            tap("Hide reply preview")
            until("preview closed") { !sees("Answer 1. The list keeps") }
            until("two summaries") { mac.texts.asked.count { "Question 1" in it.material || "Question 2" in it.material } == 2 }; turn(2_500)
            assertFalse("words on the screen do not change", sees("Summed up: Question 1."))
            assertEquals("nobody asked for the others", 2, mac.texts.asked.size)

            // The next look has them, and nobody is asked twice. It begins where the last one ended, at the first of them.
            back(); until("Home again") { !folded("Question 1") }; turn(500)
            follow("vitacode://threads/${host.id}/t"); until("the chat", 12_000) { folded("Question 1") }
            until("the summaries") { sees("Summed up: Question 1.") && sees("Summed up: Question 2.") }; turn(1_800); shot("app-2-summed-up")
            assertEquals(2, mac.texts.asked.size)

            // A search goes into them.
            tap("Smooth chats list"); turn(500); tap("Find"); turn(500); stops().first { "Find in this thread" in it.says() }.config[SemanticsActions.SetText].action!!(AnnotatedString("keeps its place"))
            until("the first hit") { sees("Answer 3.") && !folded("Question 3") }; turn(900); shot("app-3-found")
            assertTrue("only that one opened", folded("Question 4"))
            tap("Next"); until("the next hit") { sees("Answer 2.") && !folded("Question 2") && !sees("Summed up: Question 2.") }
            back(); turn(400)

            // A link from outside to a message leads into its turn.
            back(); turn(700)
            workspace.fromList.open(Route.Thread(host.id, "t", itemId = "mi10"), null, 0f); until("the message of the link", 12_000) { sees("Answer 5.") && !folded("Question 5") }
            turn(900); shot("app-4-link"); assertTrue("no other opened: ${stops().map { it.says() }}", folded("Question 6"))
            back(); turn(700)

            // Never means never.
            graph.prefs[DevicePrefs.foldTurns] = FoldTurns.Never
            follow("vitacode://threads/${host.id}/t"); until("the chat, where it was left", 12_000) { sees("Answer 5.") }; turn(900); assertFalse(folded("Question 6"))
            tap("Jump to latest"); until("its end", 12_000) { sees("Answer 8.") }; turn(900)
            assertFalse(folded("Question 7")); assertTrue(sees("Answer 7."))
            end()
        }
    }
}

/** A pet hears of a turn that was read, and not of the rows that stand for those before it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldedReadTest {
    @Test
    fun `the last turn counts as read once, and unfolding an older one counts nothing`() = StandInMac().use { mac ->
        Talk(mac, "t", ago = Yesterday).answered().tell(row = ""","latestRunCompletedAt":"${java.time.Instant.now().minusSeconds(300)}"""")
        with(Phone()) {
            graph.prefs[PlayPrefs.pet] = Pet.Nook
            fun reads() = graph.growth.growth.value[Count.Reads]
            fun folded(question: String) = stops().any { stop -> question in stop.says() && stop.config.toString().contains("Folded") }
            val host = join(mac); until("Home") { sees("Smooth chats list") }; turn(600)
            follow("vitacode://threads/${host.id}/t"); until("rows, and the latest turn", 12_000) { folded("Question 7") && sees("Answer 8.") }
            until("the pet stands beside them", 12_000) { hears("Nook") }; turn(1_500); shot("folded-pet")
            until("it was read") { turn(300); reads() == 1 }
            val row = stops().last { "Question 7" in it.says() && it.config.getOrNull(SemanticsActions.OnClick) != null }
            row.config[SemanticsActions.OnClick].action!!(); until("it is open") { !folded("Question 7") }; turn(6_000); shot("folded-pet-open")
            scroll(4_000f); turn(6_000)
            assertEquals(1, reads())
            end()
        }
    }
}

/** From a chat to the one beside it and back, while something goes on in the first. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldedReturnTest {
    @Test
    fun `whoever comes back to a chat is where they had read, however old that turn is by now`() = workday().use { mac ->
        val talk = Talk(mac, "t", ago = Yesterday).answered().apply { turn("The long one", (1..40).joinToString("\n\n") { "Paragraph $it of the long answer." }); tell() }
        with(Phone()) {
            val host = join(mac); until("Home") { sees("Write tests for refunds") }; turn(600)
            follow("vitacode://threads/${host.id}/t"); until("the long answer", 12_000) { sees("Paragraph 40 of") }; turn(900)
            val hand = Hand(this); hand.swipe(Offset(500f, 700f), Offset(500f, 1_300f)); turn(1_200)
            fun top() = (1..40).flatMap { places("Paragraph $it of") }.filter { it.top > 300f }.minOf { it.top }
            fun first() = (1..40).first { n -> places("Paragraph $n of").any { it.top == top() } }
            val read = first(); val place = top()
            fun way(name: String) = stops().firstNotNullOf { stop -> stop.config.getOrNull(SemanticsActions.CustomActions)?.find { it.label == name } }.action()
            way("Next chat"); turn(1_500); assertFalse("another chat", sees("Paragraph $read of"))
            // Two more turns, of the same day, so the long one is neither the latest nor new.
            talk.apply { turn("And then?", "Then nothing."); turn("Fine", "Good."); tell() }; turn(900)
            way("Previous chat"); until("the chat again", 12_000) { sees("Paragraph $read of") }; turn(1_500)
            assertEquals("the same words", read, first()); assertEquals("in the same place", place, top(), 30f * activity.resources.displayMetrics.density)
            assertFalse("nothing was put before it", sees("Fold this turn"))

            // The same on a row, which is no reason to open it.
            fun folded(question: String) = stops().any { stop -> question in stop.says() && stop.config.toString().contains("Folded") }
            repeat(9) { hand.swipe(Offset(500f, 600f), Offset(500f, 1_500f)); turn(250) }; until("the rows") { folded("Question 2") }; turn(900)
            val rows = (1..8).filter { folded("Question $it") }
            way("Next chat"); turn(1_500); way("Previous chat"); until("the rows again", 12_000) { folded("Question 2") }; turn(1_500)
            assertEquals("all of them are rows still", rows, (1..8).filter { folded("Question $it") })
            end()
        }
    }
}
