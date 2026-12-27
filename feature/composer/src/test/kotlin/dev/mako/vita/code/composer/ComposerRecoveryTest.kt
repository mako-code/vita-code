package dev.mako.vita.code.composer

import android.view.KeyEvent
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.SavedPrompts
import dev.mako.vita.code.data.Upload
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowAudioRecord

private const val Then = StandInMac.Then
private const val Save = "Update queued message"

/** Recordings that a computer writes down. */
internal abstract class SpokenTest : StandInTest(make = { StandInMac("""{"attachmentUploads":true,"fileAttachments":{"maxUploadBytes":50000000},"voiceTranscription":true}""") }) {
    protected fun say(text: String, code: Int = 200): MockResponse = MockResponse.Builder().code(code).body(text).build()
    protected fun hears(text: String) { mac.pages["/api/voice/transcribe"] = { say("""{"text":"$text"}""") } }
    protected fun hearsNothing() { mac.pages["/api/voice/transcribe"] = { say("""{"message":"The model stopped"}""", 500) } }

    /** Returns how many bytes were recorded so far. */
    protected fun ready(): AtomicInteger = with(stage) {
        undrawn()
        val recorded = microphone()
        mac.pages["/api/voice/status"] = { say("""{"supported":true,"state":"ready"}""") }
        wait { graph.voice.choose(VoiceDestination(host.id)) }
        recorded
    }

    protected fun chat(id: String = "t") = with(stage) { thread(host, id); until("the microphone") { canTap("Dictate") } }

    protected fun speak(recorded: AtomicInteger) = with(stage) {
        tap("Dictate"); until("it listens") { sees("Recording") }
        val start = recorded.get()
        until("enough was said") { recorded.get() - start >= SampleRate * 2 }
    }
}

internal class RecordingKeptTest : SpokenTest() {
    @Test
    fun `a microphone that stops leaves what was said for another try`() = with(stage) {
        ready(); hears("fix the login"); chat()
        val bytes = AtomicInteger()
        ShadowAudioRecord.setSource(object : ShadowAudioRecord.AudioRecordSource {
            override fun readInByteArray(audio: ByteArray, offset: Int, size: Int, blocking: Boolean): Int {
                Thread.sleep(20)
                return if (bytes.addAndGet(size) > SampleRate * 2) -1 else size
            }
        })
        tap("Dictate"); until("it is kept") { canTap("Try again") }
        assertTrue(mac.visits.none { it.url.encodedPath == "/api/voice/transcribe" })
        tap("Try again"); until("the words") { "fix the login" in draft().string }
    }

    @Test
    fun `a new recording asks before it takes the place of one that is kept`() = with(stage) {
        mac.thread("u", parts = "{${StandInMac.Finished}}")
        val recorded = ready(); hearsNothing(); chat()
        speak(recorded); tap("Finish recording"); until("it is kept") { canTap("Try again") }

        // In another chat, where nothing tells of it.
        chat("u"); tap("Dictate"); until("the question") { sees("Recording again deletes it.") }
        closeSheets()
        assertTrue(Dictation.of(graph).waits); assertFalse(Dictation.of(graph).busy)
        hears("fix the login")
        chat(); tap("Try again"); until("the words") { "fix the login" in draft().string }
        assertTrue(draft("u").blank)

        // Whoever says so records again.
        hearsNothing(); speak(recorded); tap("Finish recording"); until("it is kept") { canTap("Try again") }
        tap("Dictate"); until("the question") { sees("Recording again deletes it.") }
        tap("Record again"); until("it listens") { sees("Recording") && Dictation.of(graph).busy }
    }
}

internal class SaidThenSentTest : SpokenTest() {
    @Test
    fun `a file that fails while the words are written down holds the message back`() = with(stage) {
        val recorded = ready(); chat()
        val written = CountDownLatch(1)
        mac.pages["/api/voice/transcribe"] = { written.await(20, TimeUnit.SECONDS); say("""{"text":"read the plan"}""") }
        speak(recorded); tap("Finish recording")
        try {
            until("it is written down") { Dictation.of(graph).state is Dictation.State.Transcribing }
            mac.uploadAnswers += 413
            attach("plan.txt")
            until("the file is refused") { state(draft().files.single()) is Upload.Failed }
        } finally { written.countDown() }
        until("the words") { "read the plan" in draft().string }; turn(500)
        assertFalse("it waits for the file", canTap("Send"))
        assertTrue(mac.asked("message.dispatch").isEmpty())
        assertEquals(1, draft().liveFiles().size)
    }

    @Test
    fun `a recording stands in the new task before it is sent, and goes with it`() = with(stage) {
        val recorded = ready()
        mac.config = JsonObject(mac.config + ("providers" to JsonArray(listOf(json(StandInMac.provider("codex", "codex", "Codex").replace("\"isDefault\":true", "\"isDefault\":true,\"supportsAudioInput\":true"))))))
        mac.answers["orchestration.launchThread"] = { json("{}") }
        graph.prefs[DevicePrefs.rawAudio] = true
        show { NewThreadScreen(Route.NewThread(host.id, "p")) }
        until("the box") { sees("Project: ") && canTap("Dictate") }
        assertFalse(sees("Audio attachment"))
        tap("Dictate"); until("it says what this becomes") { sees("Audio attachment") && sees("Recording") }
        val start = recorded.get(); until("enough was said") { recorded.get() - start >= SampleRate * 2 }
        tap("Finish recording")
        until("its chip") { sees("recording-") }; turn(500)
        assertTrue("nothing goes before it was seen", mac.asked("orchestration.launchThread").isEmpty())
        tap("Send")
        until("it starts") { mac.asked("orchestration.launchThread").size == 1 }
        assertTrue("with the recording", "audio/wav" in mac.asked("orchestration.launchThread").single().toString())
    }
}

/** The agent reaches a queued message while something for its edit is still on the way. */
internal class StartedEditTest : SpokenTest() {
    private fun edit() = with(stage) {
        mac.thread("t", parts = line(Waiting("r2", "Old words")))
        chat(); until("the queue") { sees("1 queued") }; tap("1 queued", exact = false)
        until("the message") { sees("Old words") }; tap("Old words"); until("the box") { sees(Save) }; turn(700)
        graph.drafts.open(Drafts.edit(host.id, "t", "r2"))
    }
    private fun starts() = with(stage) {
        mac.thread("t", parts = line()); mac.push("orchestration.subscribeThread/t", json("""{"kind":"synchronized"}""")); turn(900)
    }

    @Test
    fun `a recording is finished first and then moves into the message`() = with(stage) {
        val recorded = ready(); hears("and the tests"); edit()
        speak(recorded); starts()
        assertTrue("it is still being said", Dictation.of(graph).busy && sees("Editing a queued message"))
        assertTrue(draft().blank)
        tap("Finish recording"); until("the words are back") { !draft().blank }
        assertEquals("Old words and the tests", draft().string)
        assertEquals(listOf(DraftNote.Kind.EditReturned), draft().notes.map { it.kind })
        until("the usual box") { !sees(Save) }
    }

    @Test
    fun `a recording that failed can be tried again from the message`() = with(stage) {
        val recorded = ready(); hearsNothing(); edit()
        speak(recorded); starts(); tap("Finish recording")
        until("the usual box") { !sees(Save) }
        until("it is kept here") { canTap("Try again") }
        assertTrue(Dictation.of(graph).draft === draft())
        hears("and the tests"); tap("Try again"); until("the words") { draft().string == "and the tests" }
    }

    @Test
    fun `a file that is still coming in is not lost`() = with(stage) {
        ready(); val change = edit()
        change.importing++; starts()
        assertTrue("the edit waits for it", sees("Editing a queued message"))
        attach("late.txt", change); change.importing--
        until("the file is back") { draft().liveFiles().map { it.name } == listOf("late.txt") }
        assertTrue("Old words" in draft().string)
        until("the usual box") { !sees(Save) }
    }

    @Test
    fun `calling an edit off asks only when something would be lost`() = with(stage) {
        ready(); val change = edit()
        tap("Cancel"); until("it just closes") { !sees(Save) }; assertFalse(sheets.open)

        val next = edit(); assertFalse(next === change)
        type("New words"); tap("Cancel"); until("the question") { sees("Discard your changes?") }
        closeSheets(); assertEquals("New words", next.string); assertTrue(sees(Save))
        tap("Cancel"); until("the question") { sees("Discard your changes?") }; tap("Discard")
        until("it closes") { !sees(Save) }
        assertTrue(draft().blank && mac.asked("queued-run.edit").isEmpty())
    }
}

internal class FilledPromptTest : CardTest() {
    private fun fill() = with(stage) {
        SavedPrompts.save(graph.prefs, "Review {{?file}}")
        offer(Three); open(); type("/"); until("the prompt") { sees("More for Review") }; turn(400)
        tap("Review {{?file}}"); until("the form") { sees("Insert prompt") }; turn(500)
        type("main.kt", into = "file")
    }

    @Test
    fun `what was filled in stays when the message changed, and can go to the caret`() = with(stage) {
        fill(); draft().setText("Something else"); turn(200)
        tap("Insert prompt"); until("why") { sees("Your message changed meanwhile") }
        assertEquals("Something else", draft().string)
        assertTrue("the field is still filled", sees("main.kt") && canTap("Copy"))
        tap("Insert at cursor"); until("it is in") { !sheets.open }
        assertEquals("Something else Review main.kt", draft().string.trim())
    }

    @Test
    fun `the word that opened the menu goes also when text came in front of it`() = with(stage) {
        fill(); draft().setText("It came back\n\n/"); turn(200)
        tap("Insert prompt"); until("why") { canTap("Insert at cursor") }
        tap("Insert at cursor"); until("it is in") { !sheets.open }
        assertEquals("It came back\n\nReview main.kt", draft().string)
    }

    @Test
    fun `closing the form offers the prompts again`() = with(stage) {
        fill(); closeSheets()
        assertEquals("/", draft().string)
        until("the menu is back") { sees("More for Review") }
    }
}

internal class RecalledTest : CardKeys() {
    @Test
    fun `after sending an earlier message the arrow begins at the newest one`() = with(stage) {
        offer(Three)
        open(parts = """{"runs":[{"id":"r1","ordinal":1,"status":"completed","userMessageId":"u2","requestedAt":"$Then","startedAt":"$Then","completedAt":"$Then"}],
            "messages":[{"id":"u1","role":"user","text":"First words","createdAt":"$Then","updatedAt":"$Then"},{"id":"u2","role":"user","text":"Second words","createdAt":"$Then","updatedAt":"$Then"}]}""")
        keyboard(); type("")
        key(KeyEvent.KEYCODE_DPAD_UP); assertEquals("Second words", draft().string)
        key(KeyEvent.KEYCODE_DPAD_UP); assertEquals("First words", draft().string)
        tap("Send"); until("it is sent") { mac.asked("message.dispatch").size == 1 && draft().string.isEmpty() }
        keyboard(); type("")
        key(KeyEvent.KEYCODE_DPAD_UP); assertEquals("Second words", draft().string)
    }
}

internal class LeftPasteTest : StandInTest(make = { StandInMac("""{"attachmentUploads":true,"fileAttachments":{"maxUploadBytes":50000000},"peerLinks":true}""") }) {
    @Test
    fun `a pasted message brings its file although the chat was left`() = with(stage) {
        mac.thread("u", parts = "{${StandInMac.Finished}}")
        thread(host, "t"); until("the box") { sees("Reply") }
        type("See "); attach("note.txt"); val file = draft().files.single()
        until("it is up") { state(file) is Upload.Done }
        copyAll(); turn(500)
        val asked = CountDownLatch(1)
        val goOn = CountDownLatch(1)
        mac.answers["peerLinks.names"] = { asked.countDown(); goOn.await(20, TimeUnit.SECONDS); json("""{"links":[]}""") }
        try {
            thread(host, "u"); until("the other box") { sees("Reply") }; paste()
            until("it is on its way") { asked.count == 0L }
            assertEquals(1, draft("u").importing)
            show { }; turn(400)
        } finally { goOn.countDown() }
        until("it arrives all the same") { draft("u").liveFiles().size == 1 && draft("u").importing == 0 }
        assertTrue("See" in draft("u").string)
    }
}

internal class LeftFeedbackTest : StandInTest() {
    @Test
    fun `feedback that fails after the chat was left is in the message again, before what came since`() = with(stage) {
        thread(host, "t"); until("the box") { sees("Reply") }
        val answer = CountDownLatch(1)
        mac.answers["provider.uploadFeedback"] = { answer.await(20, TimeUnit.SECONDS); throw Refusal("ProviderError", "The service is down") }
        type("/feedback It forgot the tests"); tap("Send")
        try {
            until("it is on its way") { mac.asked("provider.uploadFeedback").size == 1 }
            assertTrue(draft().blank)
            draft().setText("And then this"); show { }; turn(300)
        } finally { answer.countDown() }
        until("it is back") { draft().string == "/feedback It forgot the tests\n\nAnd then this" }
        assertTrue(mac.asked("message.dispatch").isEmpty())
    }
}
