package dev.mako.vita.code.composer

import android.view.MotionEvent
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.SavedPrompts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Session = """{"modelSelection":{"instanceId":"claude","model":"opus"},"providerInstanceId":"claude"}"""
private const val Earlier = StandInMac.Then
private const val AsksThree = "The export works now. Before I go on I have three questions:\n\n1. **Format**: should the export be CSV or JSON? JSON keeps nested fields, CSV opens in Excel.\n2. Do you want one file per customer, or everything in one?\n3. What about archived orders?"

/** Lets [ms] pass by the frames, which is what a held finger goes by. */
private fun Stage.draws(ms: Int) = repeat(ms / 16) { turn(1) }

/** A conversation that ended with [reply]. */
private fun rests(reply: String, id: String = "a1", more: String = "") =
    """{"runs":[{"id":"r1","ordinal":1,"status":"completed","userMessageId":"u1","requestedAt":"$Earlier","startedAt":"$Earlier","completedAt":"$Earlier"}],"messages":[{"id":"u1","role":"user","text":"Build the export","createdAt":"$Earlier","updatedAt":"$Earlier"},{"id":"$id","role":"assistant","runId":"r1","text":${JsonPrimitive(reply)},"createdAt":"$Earlier","updatedAt":"$Earlier"}]$more}"""

/** Several questions of the agent, each answered by itself. */
internal abstract class AnswerEachLook(look: String = "", private val name: String = "") : CardTest(look) {
    private val line get() = with(stage) { words().any { it.startsWith("3 ") && ("questions" in it || "Fragen" in it) } || words().any { "回答待ちの質問が3件" in it } }

    @Test
    fun `each question has its field, and all answers become one message`() = with(stage) {
        now.missed = false
        offer(Three); open(parts = rests(AsksThree)); until("the line") { line }; turn(500); shot("questions-line$name")
        val title = words().first { it.startsWith("3 ") || "3件" in it }
        val field = words().first { it.startsWith("Your answer") || it == title }
        strip("questions-open$name", 32) { touched(title) }; turn(700); shot("questions-card$name")
        assertTrue("${words()}", sees("Format: should the export be CSV or JSON?") && sees("JSON keeps nested fields, CSV opens in Excel") && sees("What about archived orders?"))
        assertTrue(field.isNotEmpty()); assertFalse("nothing is asked for by itself", asksForKeyboard)
        if (stage.looks.isNotEmpty()) return@with

        assertFalse("nothing to give yet", canTap("Done"))
        type("CSV", into = "should the export be CSV"); type("Leave them out", into = "What about archived orders"); turn(400); shot("questions-written")
        assertTrue("the message box is left alone", draft().string.isEmpty())
        // Closing it loses nothing.
        pressBack(); until("closed") { !sees("What about archived orders?") }; touched(title); until("again") { sees("Leave them out") }; turn(500)
        tap("Done"); until("one message") { draft().string.isNotEmpty() }
        assertEquals("1. Format: should the export be CSV or JSON?\n   CSV\n\n3. What about archived orders?\n   Leave them out", draft().string)
        turn(700); shot("questions-done"); assertTrue("it is not sent", mac.asked("message.dispatch").isEmpty()); assertFalse("the line gives way", line)

        // Once it is sent nobody asks any more, and the answers go.
        tap("Send"); until("sent") { mac.asked("message.dispatch").size == 1 }
        mac.thread("t", Session, "{${StandInMac.Running}}"); turn(700); assertFalse(line)
        until("nothing is kept") { graph.drafts.open(Drafts.question(host.id, "t", "a1", "0")).string.isEmpty() }
    }
}

internal class AnswerEachTest : AnswerEachLook()
internal class AnswerEachLightTest : AnswerEachLook("light,+w320dp-h640dp,2.0", "-small-large")
internal class AnswerEachGermanTest : AnswerEachLook("+de-w360dp-h640dp", "-de")
internal class AnswerEachJapaneseTest : AnswerEachLook("+ja", "-ja")

internal class AnswerRulesTest : CardTest() {
    @Test
    fun `it stays away beside T3's own questions, and once it was put aside`() = with(stage) {
        now.missed = false
        fun line() = sees("3 questions to answer")
        offer(Three); open(parts = rests(AsksThree)); until("the line") { line() }
        // The agent asks properly.
        mac.thread("t", Session, rests(AsksThree, more = ""","runtimeRequests":[{"id":"q","kind":"user_input","status":"pending","createdAt":"$Earlier","responseCapability":{"type":"live"}}],
            "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"iq","item":{"id":"iq","type":"user_input_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"$Earlier","requestId":"q","questions":[{"id":"q1","header":"Design","question":"Which design?","options":[{"label":"Plain"}]}]}}]"""))
        until("its own card") { sees("Which design?") }; turn(700); assertFalse(line())
        // One question, or none.
        mac.thread("t", Session, rests("Done. Should I commit this?", "a2")); until("the card is gone") { !sees("Which design?") }; turn(700); assertFalse(line())
        // Put aside it stays away, also when somebody comes back.
        mac.thread("t", Session, rests(AsksThree, "a3")); until("the line") { line() }; tap("Dismiss"); turn(700); assertFalse(line())
        thread(host, "t"); turn(900); assertFalse(line())
        // Whoever answers in their own words does not need it.
        mac.thread("t", Session, rests(AsksThree, "a4")); until("the line") { line() }; type("CSV, one file."); turn(700); assertFalse(line())
        type(""); until("back") { line() }
    }
}

/** Polish in English, and what it leaves to the user. */
internal class PolishChoicesTest : CardTest("+de") {
    private val key get() = "polish:" + Drafts.thread(host.id, "t")

    @Test
    fun `english is offered once, remembered for the project, and undone to the user's own words`() = with(stage) {
        offer(Three); open(); type(Own); until("Send") { canTap("Senden") }
        fun hold() { val at = place("Senden").center; finger(MotionEvent.ACTION_DOWN, at.x, at.y); draws(800); finger(MotionEvent.ACTION_UP, at.x, at.y); turn(200) }
        hold(); assertFalse("in their language unless they say so", smart.english)
        smart.finishes(key, "Bitte repariere die Anmeldung. Sie ist seit gestern kaputt."); until("the offer") { sees("Lieber auf Englisch?") }; turn(700); shot("english-offer")
        tap("Auf Englisch"); until("once more") { smart.english }
        assertEquals("from their own words, not from ours", Own, smart.asked.last().second)
        smart.finishes(key, "Please fix the login. It has been broken since yesterday."); until("english") { draft().string.startsWith("Please fix") }; turn(900); shot("english")
        assertFalse("asked once", sees("Lieber auf Englisch?"))
        tap("Rückgängig"); until("their own words") { draft().string == Own }; turn(700)

        // From now on by itself, until it is switched off where the plus is.
        hold(); assertTrue(smart.english); smart.finishes(key, "Please fix the login."); until("english") { draft().string == "Please fix the login." }; turn(900)
        tap("Fotos oder Dateien hinzufügen"); until("the row") { spoken().any { "Auf Englisch überarbeiten, An" in it } }; turn(500); shot("english-plus")
        tap("Auf Englisch überarbeiten, An"); turn(700); type(Own); hold(); assertFalse(smart.english); tap("Abbrechen"); turn(500)
        // Switched on it does at once what it says.
        tap("Fotos oder Dateien hinzufügen"); until("the row") { spoken().any { "Auf Englisch überarbeiten, Aus" in it } }; tap("Auf Englisch überarbeiten, Aus"); until("it writes") { smart.english && smart.polishes() }
        smart.finishes(key, "Please fix the login."); until("english") { draft().string == "Please fix the login." }
    }

    private fun PlayedSmart.polishes() = task(key).running

    private companion object { const val Own = "bitte die Anmeldung reparieren die ist seit gestern kaputt" }
}

/** Brackets of the user's own are left alone by polishing. */
internal class OwnBracketsTest : CardTest() {
    @Test
    fun `brackets of the user's own ask nothing`() = with(stage) {
        val key = "polish:" + Drafts.thread(host.id, "t"); val clear = "Rename the [Beta] label and use items[0] and names[1]."
        offer(Three); open(); type("rename the [Beta] label and items[0] pls"); val at = place("Send").center; finger(MotionEvent.ACTION_DOWN, at.x, at.y); draws(800); finger(MotionEvent.ACTION_UP, at.x, at.y); smart.finishes(key, clear); until("the new words") { draft().string == clear }; turn(900)
        until("it is over") { canTap("Undo") }; assertTrue(draft().gaps.isEmpty()); assertFalse(sees("Something else") || sees("Your answer"))
        // In English there is nothing to offer to somebody whose phone and app speak nothing else.
        assertFalse(sees("Would you like it in English?")); tap("Add photos or files"); turn(500); assertFalse(spoken().any { "Polish in English" in it }); assertTrue(spoken().any { "Save as prompt" in it }); shot("plus")
    }
}

/** The user's own prompts in the list that `/` opens. */
internal class PromptScenarioTest : CardTest() {
    private val all get() = stage.graph.prefs[SavedPrompts.all]

    @Test
    fun `saved from the box, found under slash, changed and removed there`() = with(stage) {
        offer(Three); open(); type("/"); until("commands") { sees("/model") }; assertFalse("no heading without any", sees("Your prompts")); shot("prompts-none")
        type("Run the tests and show me the output. Then commit."); tap("Add photos or files"); until("the plus") { spoken().any { "Save as prompt" in it } }; turn(400); tap("Save as prompt")
        assertEquals("Run the tests and show me the output…", all.single().name); assertTrue(toasts.any { "Type / to use it" in it })
        tap("Add photos or files"); turn(400); tap("Save as prompt"); assertEquals("once is enough", 1, all.size); assertTrue(toasts.last() == "You have this prompt already.")

        type("/"); until("the heading") { sees("Your prompts") && sees("Commands") }; turn(400); shot("prompts")
        // Its dots lead to the rest.
        tap("More for ${all.single().name}"); until("the menu") { sees("Edit") }; turn(500); shot("prompt-menu"); tap("Edit"); until("the sheet") { sees("Edit prompt") }; turn(700); shot("prompt-edit")
        type("Tests", into = "Name"); type("Run all tests.", into = "Prompt"); tap("Save"); until("changed") { all.single().name == "Tests" && all.single().text == "Run all tests." }; turn(700)

        // One touch puts it in, and nothing goes by itself.
        type("/te"); until("found") { sees("Tests") }; tap("Tests"); until("in the box") { draft().string == "Run all tests." }; assertTrue(mac.asked("message.dispatch").isEmpty())

        type("/"); until("there") { sees("Your prompts") }; tap("Tests", long = true); until("held") { sees("Remove") }; tap("Remove"); until("it asks") { sees("Remove this prompt?") }; tap("Remove"); until("gone") { all.isEmpty() }
    }
}
