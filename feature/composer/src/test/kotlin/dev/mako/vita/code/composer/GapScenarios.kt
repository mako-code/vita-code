package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.dock.FieldWords
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.readGaps
import dev.mako.vita.protocol.str
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A chat for which a message is written that leaves something to the user. */
internal abstract class GapTest(look: String = "") : CardTest(look) {
    val reply get() = Drafts.thread(host.id, "t")

    /** The words that every gap stands for now. */
    fun stands() = with(stage) { draft().gaps.map { draft().string.substring(it.start, it.end) } }

    fun chat() { offer(Three); open(parts = "{${StandInMac.Finished}}") }

    /** Has [raw] written by the model, and waits until it is there and the card stands. */
    fun drafted(raw: String) = with(stage) {
        draft().clear(); turn(700)
        smart.draftReply(reply, ThreadKey(host.id, "t")); turn(300); smart.finishes(reply, raw)
        until("the draft") { draft().string.isNotEmpty() }; turn(1_600)
    }
}

/** From right to left, where the words of the message, their marks and the card turn round. */
internal class GapRtlTest : GapTest("rtl") {
    @Test
    fun `right to left`() = with(stage) {
        chat()
        drafted("استخدم [CSV | أي صيغة تريد؟ | JSON]، وأضف اختبارًا يصدّر سجلًا فيه بيانات متداخلة، ثم أرسله إلى [أي عميل؟ | Miller | Novak] اليوم.")
        assertEquals(listOf("CSV", "أي عميل؟"), stands()); shot("rtl-1-two-gaps")
        tap("JSON"); turn(1_600); shot("rtl-2-second")
        assertTrue("${words()}", sees("2 of 2") && canTap("Back"))
    }
}

/** What is left open stands in the message as words, and is answered on the card above it. */
internal class GapAnswerTest : GapTest() {
    @Test
    fun `one touch answers, one more says that it is right, and one's own words count too`() = with(stage) {
        chat()
        // The card comes by itself, says what is asked and leaves the keyboard where it is.
        drafted("Go with [CSV | Which format? | JSON], and keep every nested field. Then send it to [which customer? | Miller | Novak & Sons].")
        assertEquals("Go with CSV, and keep every nested field. Then send it to which customer?.", draft().string)
        assertTrue("${words()}", sees("1 of 2") && sees("Which format?") && canTap("CSV") && canTap("JSON") && sees("Something else")); assertFalse(asksForKeyboard)
        assertTrue("nobody sees how it was written: ${words()}", words().none { '[' in it || '|' in it }); assertFalse("said once", words().any { "brackets" in it })

        // One touch on what stands there already says that it is right, and leads on to the next.
        tap("CSV"); until("the next") { sees("2 of 2") }; assertEquals(listOf(true, false), draft().gaps.map { it.answered }); assertEquals("CSV", stands()[0])
        // Nothing is proposed here, so nothing is chosen.
        assertTrue(sees("Which customer?")); tap("Back"); until("the first again") { sees("1 of 2") && sees("Which format?") }; turn(500)
        tap("JSON"); assertEquals("at once", "Go with JSON, and keep every nested field. Then send it to which customer?.", draft().string)
        until("on again") { sees("2 of 2") }; turn(500); tap("Novak & Sons")
        until("it goes after the last one") { !sees("2 of 2") }; turn(600)
        assertEquals("Go with JSON, and keep every nested field. Then send it to Novak & Sons.", draft().string)
        assertEquals("the cursor waits at the end", TextRange(draft().string.length), draft().text.selection); assertEquals("all of it is ordinary now", emptyList<String>(), stands()); assertFalse(asksForKeyboard)
        tap("Send"); until("sent") { mac.asked("message.dispatch").size == 1 }
        assertEquals("Go with JSON, and keep every nested field. Then send it to Novak & Sons.", mac.asked("message.dispatch").single()["text"].str())
    }
}

internal class GapOwnWordsTest : GapTest() {
    @Test
    fun `what is typed stands in the message at once`() = with(stage) {
        chat(); drafted("The import is broken for [which customer?]. Find the cause.")
        fun says() = draft().string
        assertTrue("${words()}", sees("Which customer?") && sees("Your answer")); assertFalse(asksForKeyboard); assertFalse("one alone is not counted", sees("1 of 1"))
        type("M", into = "Your answer"); assertEquals("The import is broken for M. Find the cause.", says()); assertTrue("one touch into the box, and it can be typed", asksForKeyboard)
        type("Miller & Sons", into = "Your answer"); assertEquals("The import is broken for Miller & Sons. Find the cause.", says())
        // Taken back, the question stands there again.
        type("", into = "Your answer"); assertEquals("The import is broken for which customer?. Find the cause.", says()); assertTrue(draft().gaps.single().open)
        type("Novak", into = "Your answer"); tap("Done"); until("it goes") { !sees("Your answer") }; turn(500)
        assertEquals("The import is broken for Novak. Find the cause.", says()); assertEquals(emptyList<String>(), stands())

        // A chosen one takes the place of what was typed, and the other way round.
        drafted("Go with [CSV | Which format? | JSON] now."); type("XML", into = "Something else"); assertEquals("Go with XML now.", says())
        tap("JSON"); until("it goes") { !sees("Something else") }; assertEquals("Go with JSON now.", says())
        drafted("Go with [CSV | Which format? | JSON] now."); type("XML", into = "Something else"); type("", into = "Something else"); assertEquals("the proposal is back", "Go with CSV now.", says())
        // Closed in the middle of it, nothing is lost.
        type("a table", into = "Something else"); pressBack(); assertEquals("Go with a table now.", says()); assertFalse(sees("Something else"))
    }
}

/** The card goes for whoever wants something else, and the marks stay. */
internal class GapClosesTest : GapTest() {
    @Test
    fun `it closes in every way, and the marks open it again`() = with(stage) {
        chat(); val card = { sees("Something else") }
        val raw = "Go with [CSV | Which format? | JSON] and send it to [which customer? | Miller]."
        drafted(raw); pressBack(); until("Back") { !card() }; assertEquals(listOf("CSV", "which customer?"), stands())
        // A screen reader hears each mark with its question and what stands there, and can open it.
        assertTrue("${spoken()}", spoken().any { it == "Which format? CSV" } && spoken().any { it == "Which customer? Not answered yet" })
        tap("Which customer? Not answered yet"); until("at that one") { sees("2 of 2") }; touch(60f, 60f); assertFalse("a touch beside it", card())
        // A finger on the word does the same, and brings no keyboard.
        val mark = place("Which format? CSV").center; finger(MotionEvent.ACTION_DOWN, mark.x, mark.y); turn(20); finger(MotionEvent.ACTION_UP, mark.x, mark.y); until("the first") { sees("1 of 2") }; turn(600); assertFalse(asksForKeyboard)
        // Whoever goes on writing in the message has the word.
        draft().insert("Today, please."); until("it goes") { !card() }; assertEquals(listOf("CSV", "which customer?"), stands())
        // Typed into a marked place it is ordinary words.
        draft().text.edit { selection = TextRange(string().indexOf("CSV") + 1) }; draft().insert("x", spaced = false); turn(400)
        assertEquals("Go with CxSV and send it to which customer?. Today, please. ", draft().string); assertEquals(listOf("which customer?"), stands())
    }

    private fun string() = draft().string
}

/** Send asks once, and never holds anybody up. */
internal class GapSendTest : GapTest() {
    private fun sent() = mac.asked("message.dispatch").map { it["text"].str() }

    @Test
    fun `the first press leads to what is open, and the second one sends`() = with(stage) {
        chat()
        // What is proposed is an answer. Nobody has to touch it.
        drafted("Go with [CSV | Which format? | JSON] now."); pressBack(); tap("Send"); until("sent") { sent().size == 1 }; assertEquals("Go with CSV now.", sent().last())
        mac.thread("t", parts = "{${StandInMac.Finished}}"); turn(700)

        drafted("Send it to [which customer?] now."); pressBack(); assertFalse(sees("Your answer"))
        tap("Send"); until("the card") { sees("Your answer") }; turn(800); assertEquals("not yet", 1, sent().size)
        tap("Send"); until("sent as it is") { sent().size == 2 }; assertEquals("Send it to which customer? now.", sent().last()); turn(600); assertFalse("the card goes with it", sees("Your answer"))
        mac.thread("t", parts = "{${StandInMac.Finished}}"); turn(700)

        // With the card open already the first press lets them type, and an answer goes as every other message.
        drafted("Send it to [which customer?] now."); assertFalse(asksForKeyboard)
        tap("Send"); turn(600); assertEquals(2, sent().size); assertTrue("ready to type", asksForKeyboard)
        type("Novak", into = "Your answer"); tap("Send"); until("sent") { sent().size == 3 }; assertEquals("Send it to Novak now.", sent().last())
        assertTrue("${sent()}", sent().none { '[' in it.orEmpty() || '|' in it.orEmpty() })
    }
}

/** The ways back and round about, with something open. */
internal class GapHelpTest : GapTest() {
    @Test
    fun `undo, once more, and polishing keep what is open and what was answered`() = with(stage) {
        val polish = "polish:$reply"
        chat(); type("the import of that customer is broken again")
        tap("Send", long = true); until("it works") { canTap("Cancel") }; smart.finishes(polish, "The import is broken for [which customer? | Miller | Novak]. Find the cause."); until("the card") { sees("Miller") }; turn(900)
        tap("Novak"); until("answered") { draft().string == "The import is broken for Novak. Find the cause." && !sees("Something else") }; turn(600)
        // The way back is still there after an answer.
        tap("Undo"); until("their own words") { draft().string == "the import of that customer is broken again" }; turn(700); assertEquals(emptyList<String>(), stands())
        // Asked the same once more, they need not say it again.
        tap("Send", long = true); until("it works") { canTap("Cancel") }; smart.finishes(polish, "The import fails for [which customer? | Miller | Novak]. Reproduce it."); until("it is there") { "Reproduce it" in draft().string }; turn(1_500)
        assertEquals("The import fails for Novak. Reproduce it.", draft().string); assertFalse("nothing to ask", sees("Something else"))
        // It stands there with its mark, and a touch opens it with what was said.
        assertEquals(listOf("Novak"), stands()); assertTrue(draft().gaps.single().marked); shot("taken-over"); tap("Which customer? Novak"); until("the card") { canTap("Miller") }; pressBack()
        assertTrue("looked at is not answered", spoken().any { it == "Which customer? Novak" })
        tap("Which customer? Novak"); until("the card") { canTap("Miller") }; tap("Miller"); until("it goes") { !sees("Something else") }; turn(500)
        assertEquals("The import fails for Miller. Reproduce it.", draft().string); assertEquals("answered here it is settled", emptyList<String>(), stands()); assertTrue(canTap("Undo"))

        // A draft that is polished before it is answered keeps its question, its answers and its proposal.
        drafted("Send [CSV | Which format? | JSON] to [who gets it? | Miller | Novak]."); pressBack()
        tap("Send", long = true); until("it works") { canTap("Cancel") }
        assertEquals("Send ⟦1: CSV⟧ to ⟦2: who gets it?⟧.", smart.asked.last().second)
        smart.finishes(polish, "Please send ⟦2: who gets it?⟧ the file as ⟦1: CSV⟧."); until("the new words") { "Please" in draft().string }; turn(1_500)
        assertEquals("Please send who gets it? the file as CSV.", draft().string); assertEquals(listOf(listOf("Miller", "Novak"), listOf("CSV", "JSON")), draft().gaps.map { it.answers })
        // And the way back brings the first ones back with all of theirs.
        pressBack(); tap("Undo"); until("back") { draft().string == "Send CSV to who gets it?." }; turn(700); assertEquals(listOf("CSV", "who gets it?"), stands())

        // Another draft in place of this one.
        drafted("Go with [CSV | Which format? | JSON]."); tap("JSON"); until("answered") { draft().string == "Go with JSON." && !sees("Something else") }; turn(600)
        tap("Write again"); until("asked") { smart.asked.last().second == "draft" }; smart.finishes(reply, "Take [CSV | Which format? | JSON], and test it."); until("the other") { "test it" in draft().string }; turn(1_500)
        assertEquals("Take JSON, and test it.", draft().string); assertEquals(listOf("JSON"), stands()); assertFalse(sees("Something else"))
        // Reworded once more, it is still theirs, and nobody is asked. Send does not ask either.
        tap("Send", long = true); until("it works") { canTap("Cancel") }; assertEquals("Take ⟦1: JSON⟧, and test it.", smart.asked.last().second); smart.finishes(polish, "Use ⟦1: JSON⟧ and test it."); until("the new words") { "Use" in draft().string }; turn(1_500)
        assertEquals("Use JSON and test it.", draft().string); assertEquals(listOf("JSON"), stands()); assertFalse(sees("Something else")); assertTrue(draft().gaps.single().taken)
        tap("Send"); until("sent") { mac.asked("message.dispatch").size == 1 }; assertEquals("Use JSON and test it.", mac.asked("message.dispatch").single()["text"].str())
    }
}

/** What stood in brackets before, and what comes beside the words. */
internal class GapBesideTest : GapTest() {
    @Test
    fun `brackets of the chat, chips and pastes`() = with(stage) {
        chat()
        smart.knows("[Beta]"); drafted("Rename the [Beta] label, and take [the list | Where? | every page]."); smart.knows()
        assertEquals("Rename the [Beta] label, and take the list.", draft().string); assertEquals(listOf("the list"), stands()); pressBack()
        // A chip before the gap is shorter on the screen than in the text, and the mark still lies on its word.
        attach("note.txt"); val chip = draft().string.substringAfterLast("list. "); draft().setText(""); turn(300)
        drafted("Look at [first | What first? | second] now."); pressBack(); draft().text.edit { selection = TextRange(0) }; draft().insert(chip.trim()); turn(500)
        assertEquals(listOf("first"), stands()); shot("beside-chip")
        val here = place("What first? first"); assertTrue("$here", here.left > place("Send").width && here.width < 300f)
        tap("What first? first"); until("the card") { sees("second") }; tap("second"); until("it goes") { !sees("Something else") }; assertTrue(draft().string, draft().string.endsWith("Look at second now.") && draft().string.startsWith("[note.txt]"))
        // Pasted beside it, and over it.
        drafted("Send it to [which customer?] now."); pressBack(); draft().text.edit { selection = TextRange(length) }; clip(android.content.ClipData.newPlainText("", " And tell me.")); paste(); assertEquals("Send it to which customer? now. And tell me.", draft().string); assertEquals(listOf("which customer?"), stands())
    }
}

/** Nothing comes up over somebody who does something else, or over what the agent waits for. */
internal class GapWaitsTest : GapTest() {
    private val asks = """{${StandInMac.Running},"runtimeRequests":[{"id":"a","kind":"command","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
        "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"ia","item":{"id":"ia","type":"approval_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"a","requestKind":"command","prompt":"git push origin main"}}]}"""
    private val question = """{${StandInMac.Running},"runtimeRequests":[{"id":"q","kind":"user_input","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
        "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"iq","item":{"id":"iq","type":"user_input_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","questions":[{"id":"q1","header":"Design","question":"Which design?","options":[{"label":"Plain"}]}]}}]}"""

    @Test
    fun `whoever reads or is asked is left alone`() = with(stage) {
        // The message and the agent's question take turns in the same box.
        val raw = "Go with [CSV | Which format? | JSON] now."; val card = { sees("JSON") }
        chat(); now.led = { true }; drafted(raw); assertFalse("a finger moves the chat", card()); assertEquals(listOf("CSV"), stands())
        now.led = { false }; turn(500); assertFalse("and it does not come later", card())
        now.reading = true; drafted(raw); assertFalse("somebody reads further up", card()); now.reading = false
        drafted(raw); assertTrue(card())

        // The agent asks for something while the card stands there. It goes, the words stay, and so does what is left open.
        mac.thread("t", parts = asks); until("the request") { sees("git push origin main") }; turn(700); assertFalse(card()); assertTrue(canTap("Allow once")); assertEquals(listOf("CSV"), stands()); shot("beside-request")
        tap("Approval"); turn(500)
        tap("Which format? CSV"); until("whoever wants it can still have it") { card() }; pressBack()
        mac.thread("t", parts = "{${StandInMac.Finished}}"); until("over") { !sees("git push origin main") }; turn(700); assertFalse(card())
        tap("Which format? CSV"); until("open") { card() }
        mac.thread("t", parts = question); until("its question") { sees("Which design?") }; turn(700); assertFalse(card()); assertFalse("two questions at once", sees("Which format?"))
        mac.thread("t", parts = "{${StandInMac.Finished}}"); until("over") { !sees("Which design?") }; turn(900); assertEquals("Go with CSV now.", draft().string); assertEquals(listOf("CSV"), stands())
    }
}

/** A new thread, and a message that already waits its turn, are written with the same box and the same help. */
internal class GapElsewhereTest : GapTest() {
    @Test
    fun `a new thread and a queued message`() = with(stage) {
        offer(Three); val key = "task:gap"; val task = graph.drafts.open(key)
        show { NewThreadScreen(Route.NewThread(host.id, "p", draftId = key)) }; until("the box") { words().any { it.startsWith("Model: ") } }
        type("the import is broken for that customer pls look"); tap("Send", long = true); until("it works") { smart.asked.last().first == "polish:$key" }
        smart.finishes("polish:$key", "Fix the broken import for [which customer? | Miller | Novak]. Add a test."); until("the card") { canTap("Miller") }; turn(900); shot("new-thread")
        assertEquals("Fix the broken import for which customer?. Add a test.", task.string)
        pressBack(); tap("Send"); until("asked first") { canTap("Novak") }; turn(500); assertTrue(mac.asked("orchestration.launchThread").isEmpty())
        tap("Novak"); until("answered") { task.string == "Fix the broken import for Novak. Add a test." }; turn(900)

        val run = """{"id":"%s","ordinal":%d,"status":"%s","userMessageId":"%s","requestedAt":"${StandInMac.Then}","startedAt":%s}"""
        val said = """{"id":"%s","role":"user","text":"%s","runId":"%s","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}"""
        mac.answers["queued-run.edit"] = { kotlinx.serialization.json.JsonObject(emptyMap()) }
        open(parts = """{"runs":[${run.format("r1", 1, "running", "u1", "\"${StandInMac.Then}\"")},${run.format("r2", 2, "queued", "u2", "null")}],"messages":[${said.format("u1", "Hello", "r1")},${said.format("u2", "tell that customer", "r2")}]}""")
        until("it waits") { sees("1 queued") }; tap("1 queued", exact = false); until("the sheet") { sees("tell that customer") }; tap("tell that customer"); until("editing") { sees("Editing a queued message") }; closeSheets()
        val edit = Drafts.edit(host.id, "t", "r2"); assertEquals("tell that customer", graph.drafts.open(edit).string)
        tap("Update queued message", long = true); until("it works") { smart.asked.last().first == "polish:$edit" }
        smart.finishes("polish:$edit", "Tell [which customer? | Miller | Novak] about it."); until("the card") { canTap("Miller") }; turn(900); tap("Miller"); until("answered") { graph.drafts.open(edit).string == "Tell Miller about it." }; turn(900)
        tap("Update queued message"); until("saved") { mac.asked("queued-run.edit").isNotEmpty() }; assertEquals("Tell Miller about it.", mac.asked("queued-run.edit").single()["text"].str())
        assertTrue("the message of the thread is another one", draft().string.isEmpty())
    }
}

/** An answer can be said as well as typed. */
internal class GapVoiceTest : WritingTest({ StandInMac("""{"voiceTranscription":true}""") }) {
    private fun say(text: String) = mockwebserver3.MockResponse.Builder().code(200).body(text).build()

    @Test
    fun `what is said becomes the answer, also when the card is closed over it`() = with(stage) {
        undrawn(); microphone()
        mac.pages["/api/voice/status"] = { say("""{"supported":true,"state":"ready","supportsConcurrentPreparation":true}""") }
        mac.pages["/api/voice/models/prepare"] = { say("{}") }
        mac.pages["/api/voice/transcribe"] = { say("""{"text":"Miller and Sons"}""") }
        wait { graph.voice.choose(VoiceDestination(host.id)) }
        mac.thread("t", parts = "{${StandInMac.Finished}}"); thread(host, "t"); until("the box") { sees("Reply") }
        val reply = Drafts.thread(host.id, "t")
        fun drafted() { draft().clear(); turn(500); smart.draftReply(reply, ThreadKey(host.id, "t")); turn(300); smart.finishes(reply, "Send it to [which customer?] now."); until("the card") { sees("Your answer") }; turn(900) }
        // The microphone of the card comes before that of the message below it.
        fun speak() { tap("Dictate", first = true); until("it listens") { sees("Recording") }; turn(900) }
        drafted(); speak(); tap("Finish recording"); until("it stands there") { "Miller" in draft().string }; assertTrue(draft().string, draft().string.startsWith("Send it to Miller and Sons"))
        tap("Done"); until("it goes") { !sees("Your answer") }; assertEquals("Send it to Miller and Sons now.", draft().string.replace(Regex("Sons\\W* now"), "Sons now"))
        drafted(); speak(); pressBack(); until("nothing is lost") { "Miller" in draft().string }
    }
}

/** The way from one answer to another, looked at in every picture: nothing jumps, and no two words lie on each other. */
internal abstract class RewordingTest(private val name: String, look: String = "") : WritingTest(look = look) {

    protected class Move(val name: String, val raw: String, val answers: List<String>, /** Pictures between two answers. */ val every: Int = 36, /** Each answer is the one before it, typed on. */ val typed: Boolean = false)

    private val long = "a file with one row for each line of an order and the address in every row"

    protected open val ways = listOf(
        Move("line", "Go with [CSV | Which? | JSON], and keep every field. Then go on.", listOf("JSON", "XML", "CSV")),
        Move("wraps", "Write the export as [CSV | Which? | JSON], and keep every field in its order. Nothing of what is nested may get lost.\n\nThen add a test for it, and show me the output.", listOf(long, "JSON", long, "CSV")),
        Move("question", "The import is broken for [which customer?]. Reproduce it with their data and fix it today.", listOf("Miller", "Miller, Novak and everybody who has more than one address")),
        Move("start", "[CSV | Which? | JSON] is right.\nNothing else.", listOf(long, "JSON")),
        Move("quick", "Write the export as [CSV | Which? | JSON], and keep every field in its order. Nothing nested gets lost.", listOf(long, "JSON", "XML", long), every = 9),
        Move("typed", "Write the export as [CSV | Which? | JSON], and keep every field in its order. Nothing nested gets lost.", (1..long.length).map { long.take(it) }, every = 5, typed = true),
    )

    @Test
    fun `every picture`() = with(stage) {
        val words = FieldWords()
        var marks: Marks? = null
        val draft = graph.drafts.scratch()
        val film = ArrayList<Bitmap>()
        show {
            val now = rememberMarks(draft).also { marks = it }
            Box(Modifier.fillMaxSize(), Alignment.BottomCenter) {
                Box(Modifier.padding(12.dp).background(Vita.colors.sheet, Shapes.card)) {
                    DockPanel(false, null, null, {}, {}, {}, { Box(Modifier.height(48.dp)) }, { Box(Modifier.size(48.dp)) }, written = words) { ComposerField(draft, remember { Chips() }, "", "" to null, Modifier.fillMaxWidth(), words = words, marks = now, maxLines = Int.MAX_VALUE) }
                }
            }
        }
        val wrong = ArrayList<String>()
        for (move in ways) {
            draft.setText(readGaps(move.raw)); turn(900)
            var last = emptyList<Triple<String, Rect, Float>>()
            fun look(frame: String) {
                val density = window().resources.displayMetrics.density
                val high = words.layout()!!.size.height
                val seen = marks!!.rewording.seen(words.at!!.size.height)
                if (System.getenv("VITA_PICTURES") != null) film += Bitmap.createBitmap(window().width / 2, (230 * density / 2).toInt(), Bitmap.Config.ARGB_8888).also { window().draw(Canvas(it).apply { scale(0.5f, 0.5f); translate(0f, 230 * density - window().height) }) }
                for (one in seen) for (other in seen) {
                    if (one === other || one.third < 0.06f || other.third < 0.06f) continue
                    val across = minOf(one.second.right, other.second.right) - maxOf(one.second.left, other.second.left)
                    val down = minOf(one.second.bottom, other.second.bottom) - maxOf(one.second.top, other.second.top)
                    if (across > 2 * density && down > 6 * density) wrong += "${move.name} $frame: “${one.first}” (${one.third}) lies on “${other.first}” (${other.third}) by ${across.toInt()}x${down.toInt()} of $high"
                }
                // Whoever is seen in two pictures has made one small step between them.
                for ((text, box, clear) in seen) last.filter { it.first == text && clear > 0.2f && it.third > 0.2f }.minByOrNull { (it.second.center - box.center).getDistance() }?.let { before ->
                    val step = (before.second.center - box.center).getDistance() / density
                    if (step > 26) wrong += "${move.name} $frame: “$text” leaps ${step.toInt()} dp"
                }
                last = seen
            }
            for ((index, answer) in move.answers.withIndex()) {
                // Only a change that has the time to come to rest is compared with how it began.
                val rested = if (move.every > 30) seams() else null
                marks!!.rewording.begin(0, typed = move.typed && index > 0); draft.fill(0, answer)
                turn(1); look("$index.0")
                if (rested != null) same(rested, seams()).let { if (it < 0.985f) wrong += "${move.name} $index begins otherwise than it was: $it" }
                repeat(move.every) { turn(1); look("$index.${it + 1}") }
                if (!move.typed) assertEquals("${move.name} $index", move.every < 30, marks!!.rewording.moves)
            }
            turn(900); assertTrue(!marks!!.rewording.moves)
            sheet("$name-${move.name}", film); film.clear()
        }
        assertTrue(wrong.distinct().take(12).joinToString("\n", "\n"), wrong.isEmpty())
    }

    private fun Stage.seams(): IntArray = window().let { root -> Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }.let { seen -> IntArray(seen.width * seen.height).also { seen.getPixels(it, 0, seen.width, 0, 0, seen.width, seen.height) } } }

    /** The share of points with ink that have it in both. */
    private fun same(one: IntArray, other: IntArray): Float {
        fun ink(color: Int) = (color shr 8 and 0xFF)
        val ground = 0x27
        val inked = one.indices.filter { ink(one[it]) > ground + 90 }
        return inked.count { ink(other[it]) > ground + 25 } / inked.size.coerceAtLeast(1).toFloat()
    }

    private fun sheet(name: String, all: List<Bitmap>, across: Int = 6) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        if (all.isEmpty()) return
        val shown = all.filterIndexed { index, _ -> index % 2 == 0 }
        val (wide, high) = shown.first().run { width + 8 to height + 8 }
        val sheet = Bitmap.createBitmap(across * wide, (shown.size + across - 1) / across * high, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFFFF00FF.toInt()) }
        shown.forEachIndexed { index, one -> canvas.drawBitmap(one, (index % across * wide).toFloat(), (index / across * high).toFloat(), null) }
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
}

internal class RewordingPlainTest : RewordingTest("way")

/** Few words on a line, and most of them have to change it. */
internal class RewordingSmallTest : RewordingTest("way-small", "light,+w320dp-h640dp-320dpi,2.0")

internal class RewordingRtlTest : RewordingTest("way-rtl", "rtl") {
    override val ways = listOf(
        Move("mixed", "استخدم [CSV | أي صيغة؟ | JSON] للملف الذي نرسله كل صباح، ثم أضف اختبارًا.", listOf("JSON", "ملفًا واحدًا لكل طلب مع العنوان في كل سطر من الملف", "CSV")),
        Move("plain", "أرسله إلى [أي عميل؟] اليوم وأخبرني بعد ذلك.", listOf("ميلر", "نوفاك وساتو")),
    )
}

/** Without a space between the words a line can end behind every sign. */
internal class RewordingJapaneseTest : RewordingTest("way-ja", "+ja") {
    override val ways = listOf(
        Move("line", "書き出しは[CSV | どの形式？ | JSON]にしてください。入れ子の項目は列に分けて、テストも追加してください。", listOf("JSON", "注文の明細ごとに一行を持つファイル", "CSV")),
        Move("question", "同じ修正を[どの画面？]にも入れてください。", listOf("設定画面", "一覧")),
    )
}
