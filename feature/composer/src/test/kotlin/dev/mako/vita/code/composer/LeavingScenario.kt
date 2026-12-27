package dev.mako.vita.code.composer

import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.layout.Column
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Vault
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSpeechRecognizer

private const val Then = StandInMac.Then
private const val Save = "Update queued message"

/** Back to Home: nothing of the chat is on the screen any more. */
private fun Stage.leave() { show { }; turn(300) }

/** A turn that works, with [text] waiting behind it, or started by now. */
private fun queue(text: String, status: String = "queued", more: String = "") = """{"runs":[{"id":"r1","ordinal":1,"status":"${if (status == "queued") "running" else "completed"}","userMessageId":"u1","requestedAt":"$Then","startedAt":"$Then"},
    {"id":"r2","ordinal":2,"status":"$status","userMessageId":"u2","queuePosition":0,"requestedAt":"$Then"}],
    "messages":[{"id":"u1","role":"user","text":"Hello","createdAt":"$Then","updatedAt":"$Then"},{"id":"u2","role":"user","text":"$text","createdAt":"$Then","updatedAt":"$Then"$more}]}"""

/** What was changed in a queued message outlives the page it was changed on. */
internal class LeftEditTest : StandInTest() {
    @Test
    fun `an edit goes on where the chat was left, and comes back once its message has started`() = with(stage) {
        val pictures = ""","attachments":[{"type":"image","id":"a1","name":"one.png","mimeType":"image/png","sizeBytes":4},{"type":"image","id":"a2","name":"two.png","mimeType":"image/png","sizeBytes":4}]"""
        mac.thread("t", parts = queue("Old words", more = pictures))
        fun open() { thread(host, "t"); until("the box") { sees("1 queued") || sees("Editing") || sees("New words") }; turn(600) }
        fun edit() { tap("1 queued"); until("the queue") { sees("Old words") }; tap("Old words"); until("its words are in the box") { canTap(Save) }; turn(700) }
        open(); edit()
        type("New words"); tap("one.png  ×"); until("one is out") { !sees("one.png") }
        leave(); open()
        until("the edit is still open") { sees("New words") && canTap(Save) }
        assertTrue("the picture that was taken out stays out", !sees("one.png") && sees("two.png"))
        assertTrue("the message of the chat is left alone", draft().blank)
        tap(Save); until("it is changed") { mac.asked("queued-run.edit").size == 1 }
        val saved = mac.asked("queued-run.edit").single()
        assertEquals("New words", saved["text"].str()); assertEquals(listOf("a2"), attachmentsOf(saved).map { it["id"].str() })
        until("the usual box") { !sees("New words") && !canTap(Save) }

        // One that was only looked at is not worth a word.
        edit(); leave(); open(); assertFalse(canTap(Save))

        // Its turn comes while nobody looks.
        edit(); type("Newer words"); leave()
        mac.thread("t", parts = queue("Old words", "running", pictures)); turn(300)
        thread(host, "t"); until("the words are in the box") { draft().string == "Newer words" }
        assertEquals(listOf(DraftNote.Kind.EditReturned), draft().notes.map { it.kind })
        turn(500); assertFalse(canTap(Save))
        // And that is said once.
        draft().clear(); leave(); thread(host, "t"); turn(900); assertTrue(draft().blank)
    }
}

/** A queued message starts while it is being changed, and something else is written already. */
internal class EditBesideWordsTest : StandInTest() {
    @Test
    fun `an edit comes back in front of what else stands in the box`() = with(stage) {
        fun edit() {
            mac.thread("t", parts = queue("Old words"))
            until("the queue") { sees("1 queued") }; tap("1 queued"); until("the message") { sees("Old words") }; tap("Old words"); until("the box") { canTap(Save) }; turn(700)
        }
        fun starts() { mac.thread("t", parts = queue("Old words", "running")); mac.push("orchestration.subscribeThread/t", json("""{"kind":"synchronized"}""")); until("the usual box") { !canTap(Save) }; turn(500) }
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        draft().setText("And then the tests"); turn(300)
        edit(); type("New words"); starts()
        assertEquals("New words\n\nAnd then the tests", draft().string)
        assertEquals(listOf(DraftNote.Kind.EditReturned), draft().notes.map { it.kind })

        // Whoever has taken all words out has none to get back. It says that the message went as it was.
        draft().clear(); draft().setText("And then the tests"); turn(300)
        edit(); type(""); starts()
        assertEquals("And then the tests", draft().string)
        assertEquals(listOf(DraftNote.Kind.EditDiscarded), draft().notes.map { it.kind })
    }
}

/** What was sent arrives, whether or not somebody waits for it. */
internal class LeftSavingTest : StandInTest() {
    @Test
    fun `a changed message is saved although the chat was left`() = with(stage) {
        mac.thread("t", parts = queue("Old words"))
        thread(host, "t"); until("the queue") { sees("1 queued") }
        tap("1 queued"); until("the message") { sees("Old words") }; tap("Old words"); until("the box") { canTap(Save) }; turn(700)
        mac.uploadDelayMs = 4_000
        val edit = graph.drafts.open(Drafts.edit(host.id, "t", "r2"))
        attach("note.txt", edit); edit.insert("New words"); turn(300)
        tap(Save); leave()
        assertTrue("it is still going up", mac.asked("queued-run.edit").isEmpty())
        // Whoever comes back meanwhile sees it as it was left.
        thread(host, "t"); until("the edit") { sees(Save) }; assertFalse("it is on its way", canTap(Save))
        until("it is saved") { mac.asked("queued-run.edit").size == 1 }
        val saved = mac.asked("queued-run.edit").single()
        assertTrue("New words" in saved["text"].str()!!); assertEquals("note.txt", attachmentsOf(saved).single()["name"].str())
        until("the usual box") { !sees(Save) }
        turn(500); assertEquals(1, mac.asked("queued-run.edit").size); assertTrue(draft().blank)

        // The computer says no, and nobody is there to hear it.
        val left = CountDownLatch(1)
        mac.answers["queued-run.edit"] = { left.await(); throw Refusal("OrchestrationDispatchError", "Not now") }
        tap("1 queued"); until("the message") { sees("Old words") }; tap("Old words"); until("the box") { canTap(Save) }; turn(700)
        type("Other words"); tap(Save); leave(); left.countDown()
        until("why") { "Not now" in toasts }
        thread(host, "t"); until("the words are still there") { sees("Other words") && canTap(Save) }
    }
}

/** A side chat that nobody waits for. */
internal class LeftSideChatTest : StandInTest() {
    @Test
    fun `a question for a side chat arrives or comes back although the chat was left`() = with(stage) {
        fun open() { thread(host, "t"); until("the box") { sees("Reply") }; turn(300) }
        var left = CountDownLatch(1)
        mac.answers["thread.fork"] = { asked -> left.await(); mac.thread(asked["targetThreadId"].str()!!, """{"lineage":{"sideChat":true,"parentThreadId":"t"}}""", "{${StandInMac.Finished}}"); json("""{"sequence":9}""") }
        try {
            open(); type("/side What is this?"); tap("Send"); leave()
            until("fork requested before the chat was left") { mac.asked("thread.fork").isNotEmpty() }
            assertTrue("the computer has not answered yet", mac.asked("message.dispatch").isEmpty())
            // The thread draft can have identical text. A restart needs the side chat copy.
            assertEquals(listOf("/side What is this?"), graph.drafts.asides(host.id, "t").map { it.string })
            awaitSaved("/side What is this?", prefix = "aside:")
            val next = Drafts(Vault(File(graph.context.filesDir, "vault")), graph.drafts.files, scope); wait { next.awaitLoaded() }
            assertEquals(listOf("/side What is this?"), next.asides(host.id, "t").map { it.string })
        } finally {
            left.countDown()
        }
        until("it arrives") { mac.asked("message.dispatch").size == 1 }
        val sent = mac.asked("message.dispatch").single()
        assertEquals("What is this?", sent["text"].str()); assertEquals(mac.asked("thread.fork").single()["targetThreadId"].str(), sent["threadId"].str())
        turn(900); assertTrue("nobody is taken away from where they are", opened.none { it is Route.Thread })
        open(); turn(500); assertTrue("and it is not written twice", draft().blank)

        left = CountDownLatch(1)
        mac.answers["thread.fork"] = { left.await(); throw Refusal("OrchestrationDispatchError", "Not now") }
        type("/side And this?"); tap("Send"); assertTrue(draft().blank); leave(); left.countDown()
        until("it is back in the box") { draft().string == "/side And this?" }
        assertTrue("Not now" in toasts)
        assertTrue("only once", graph.drafts.asides(host.id, "t").isEmpty())

        // The app was ended in the middle of it.
        draft().clear(); graph.drafts.open(Drafts.aside(host.id, "t", "x")).setText("/side Still here?"); turn(300)
        thread(host, "t"); until("it is in the box") { draft().string == "/side Still here?" }; turn(300)
        assertTrue(graph.drafts.asides(host.id, "t").isEmpty())
    }
}

/** What an agent asked, answered by somebody who does not stay. */
internal class LeftAnswerTest : StandInTest() {
    private fun ask(request: String) = """{${StandInMac.Running},
        "runtimeRequests":[{"id":"$request","kind":"user_input","status":"pending","createdAt":"$Then","responseCapability":{"type":"live"}}],
        "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"i-$request","item":{"id":"i-$request","type":"user_input_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"$Then","requestId":"$request","questions":[
            {"id":"q1","header":"Design","question":"Which design?","options":[{"label":"Plain"},{"label":"Loud"}]},
            {"id":"q2","header":"Parts","question":"Which parts?","multiSelect":true,"options":[{"label":"Head"},{"label":"Foot"},{"label":"Side"}]},
            {"id":"q3","header":"Notes","question":"Anything else?","options":[]}]}}]}"""

    @Test
    fun `ticks and pages stay, and an answer goes out although its card was left`() = with(stage) {
        mac.thread("t", parts = ask("a"))
        thread(host, "t"); until("the question") { sees("Which design?") }
        tap("Loud"); until("the second") { sees("Which parts?") }; turn(500)
        tap("Head"); tap("Side"); leave()

        // The same on another page.
        show { RequestAnswer(host.id, "t") { } }; until("the page it was left on") { sees("Which parts?") }; turn(500)
        tap("Next"); until("the third") { sees("Anything else?") }; turn(500); leave()
        thread(host, "t"); until("the last page") { sees("Anything else?") }
        val notes = graph.drafts.open(Drafts.question(host.id, "t", "a", "q3"))
        mac.uploadDelayMs = 4_000
        notes.setText("See "); attach("note.txt", notes); turn(300)
        tap("Send answer"); leave()
        assertTrue("the file is still going up", mac.asked("runtime-request.respond").isEmpty())
        // Whoever comes back meanwhile can't send it twice.
        thread(host, "t"); until("it is on its way") { sees("Sending") }; leave()
        until("it is answered") { mac.asked("runtime-request.respond").isNotEmpty() }
        val said = mac.asked("runtime-request.respond").single()["answers"].obj()!!
        assertEquals("Loud", said["q1"].str()); assertEquals(listOf("Head", "Side"), said["q2"].arr()!!.map { it.str() })
        until("nothing is kept") { Drafts.question(host.id, "t", "a", "q1").let { graph.drafts.open(it).chosen.isEmpty() } }

        // Refused with nobody there: it is said where they are, and what was ticked stays.
        mac.uploadDelayMs = 0
        val left = CountDownLatch(1)
        mac.answers["runtime-request.respond"] = { left.await(); throw Refusal("OrchestrationDispatchError", "Not now") }
        mac.thread("t", parts = ask("b")); thread(host, "t"); until("the next question") { sees("Which design?") }; turn(700)
        tap("Plain"); until("the second") { sees("Which parts?") }; turn(500); tap("Foot"); tap("Next"); until("the third") { sees("Anything else?") }; turn(500)
        type("No"); tap("Send answer"); leave(); left.countDown()
        until("why") { "Not now" in toasts }
        thread(host, "t"); until("the last page") { sees("Anything else?") }; turn(500); tap("Back"); until("the second") { sees("Which parts?") }
        assertEquals(listOf("Foot"), graph.drafts.open(Drafts.question(host.id, "t", "b", "q2")).chosen)
    }
}

/** Work that a sheet began. */
internal class LeftSheetTest : StandInTest() {
    @Test
    fun `a thread moves into its worktree although the sheet was closed`() = with(stage) {
        mac.answers["subscribeVcsStatus"] = { json("""{"_tag":"snapshot","local":{"isRepo":true,"refName":"main"}}""") }
        mac.answers["vcs.listRefs"] = { json("""{"refs":[{"name":"main","current":true}]}""") }
        val left = CountDownLatch(1)
        mac.answers["vcs.createWorktree"] = { left.await(); json("""{"worktree":{"refName":"export","path":"/Users/sam/export"}}""") }
        show { }; sheet { close -> GitSheet(GitTarget(host, "/Users/sam/shop", "t", "p"), close) }
        until("the sheet") { sees("Branches and worktrees") }; turn(600); tap("Branches and worktrees")
        until("the branches") { sees("New branch") }; turn(600); type("export"); tap("In a worktree")
        closeSheets(); assertTrue("it is still being made", mac.asked("thread.metadata.update").isEmpty())
        left.countDown(); until("the thread goes along") { mac.asked("thread.metadata.update").size == 1 }
        assertEquals("/Users/sam/export", mac.asked("thread.metadata.update").single()["worktreePath"].str())
        until("it is said") { toasts.any { "worktree" in it } }
    }
}

/** A recording that the app's way to the background ends. */
internal class LeftRecordingTest : StandInTest(make = { StandInMac("""{"attachmentUploads":true,"voiceTranscription":true}""") }) {
    private fun say(text: String) = MockResponse.Builder().code(200).body(text).build()

    @Test
    fun `what was said is kept, and the screen stays on while somebody speaks`() = with(stage) {
        undrawn(); microphone()
        mac.pages["/api/voice/status"] = { say("""{"supported":true,"state":"ready"}""") }
        mac.pages["/api/voice/transcribe"] = { say("""{"text":"all of it"}""") }
        wait { graph.voice.choose(VoiceDestination(host.id)) }
        val draft = graph.drafts.open(Drafts.thread(host.id, "t"))
        fun lit(view: android.view.View = window()): Boolean = view.keepScreenOn || (view is android.view.ViewGroup && (0 until view.childCount).any { lit(view.getChildAt(it)) })
        fun open() = show { Column { DictationStatus(draft); DictationButton(draft) } }
        open(); until("the microphone") { sees("Dictate") }; assertFalse(lit())
        tap("Dictate"); until("it listens") { sees("Recording") }; turn(900); assertTrue(lit())
        away(); until("it says so") { sees("Recording stopped because the app went to the background.") }
        assertTrue("nothing was sent by itself", mac.visits.none { it.url.encodedPath == "/api/voice/transcribe" })
        assertFalse(lit())
        tap("Try again"); until("the words") { "all of it" in draft.string }
        val sound = mac.visits.single { it.url.encodedPath == "/api/voice/transcribe" }.body!!.size
        assertTrue("all that was said: $sound", sound > SampleRate)

        // On another page the pill goes on alone.
        until("ready") { sees("Dictate") }; tap("Dictate"); until("it listens") { sees("Recording") }
        show { DictationPill("another", { }) }; until("the pill") { sees("Go back to the message being dictated") }; turn(500)
        assertTrue("the screen stays on there too", lit())
        tap("Discard recording"); turn(900); assertFalse(lit())
    }
}

/** The same with the phone's own recogniser, which hears all of it once more. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LeftPhoneRecordingTest {
    private val stage = Stage()

    @After fun end() = stage.end()

    @Test
    fun `the phone goes through a kept recording from its beginning`() = with(stage) {
        undrawn(); val recorded = microphone()
        ShadowSpeechRecognizer.setIsOnDeviceRecognitionAvailable(true)
        fun recognizer() = shadowOf(ShadowSpeechRecognizer.getLatestSpeechRecognizer())
        val draft = graph.drafts.scratch("Please ")
        show { Column { DictationStatus(draft); DictationButton(draft) } }
        tap("Dictate"); until("it listens", 15_000) { sees("Recording") }
        until("more than half a second recorded") { recorded.get() >= SampleRate * 2 }
        val first = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        away(); until("it is kept") { sees("Recording stopped") && canTap("Try again") }
        assertEquals("Please ", draft.string)

        tap("Try again")
        until("another one listens", 15_000) { ShadowSpeechRecognizer.getLatestSpeechRecognizer() !== first && recognizer().lastRecognizerIntent != null }
        @Suppress("DEPRECATION") val source = recognizer().lastRecognizerIntent.getParcelableExtra<ParcelFileDescriptor>(RecognizerIntent.EXTRA_AUDIO_SOURCE)!!
        // Robolectric backs this pipe with a file. An early read returns EOF and closes the
        // recognizer's end before the IO dispatcher has even started handing it the recording.
        ParcelFileDescriptor.AutoCloseInputStream(source).use { audio ->
            until("the recording has reached the recognizer") { audio.available() > SampleRate }
            val heard = audio.readBytes().size
            assertTrue("$heard", heard > SampleRate)
        }
        recognizer().triggerOnSegmentResults(Bundle().apply { putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("fix the login")) }); recognizer().triggerOnEndOfSegmentedSession()
        until("the words") { draft.string == "Please fix the login" }
    }
}
