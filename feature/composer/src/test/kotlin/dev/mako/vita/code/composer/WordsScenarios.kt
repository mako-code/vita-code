package dev.mako.vita.code.composer

import android.content.ClipData
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import dev.mako.vita.code.PicturesOnRequest
import dev.mako.vita.code.data.SavedPrompts
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.decodeClipHtml
import dev.mako.vita.protocol.modelMention
import mockwebserver3.MockResponse
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** A recording the computer could not make into words stays until it is tried again or dismissed. C-256. */
internal class KeptRecordingTest : StandInTest(PlayedSmart(), { StandInMac("""{"attachmentUploads":true,"voiceTranscription":true,"voicePcm16":true}""") }) {
    private fun say(text: String, code: Int = 200): MockResponse = MockResponse.Builder().code(code).body(text).build()
    private val sent get() = mac.visits.filter { it.url.encodedPath == "/api/voice/transcribe" }

    @Test
    fun `nothing has to be said twice`() = with(stage) {
        undrawn(); microphone()
        val stopped = say("""{"message":"The model stopped"}""", 500)
        mac.pages["/api/voice/status"] = { say("""{"supported":true,"state":"ready"}""") }
        mac.pages["/api/voice/transcribe"] = { stopped }
        wait { graph.voice.choose(VoiceDestination(host.id)) }
        val draft = graph.drafts.scratch("Please ")
        fun open() = show { Column { DictationStatus(draft); DictationButton(draft) } }
        fun speak() { tap("Dictate"); until("it listens") { sees("Recording") }; turn(900); tap("Finish recording") }
        open(); until("the microphone") { sees("Dictate") }

        // It fails, fails again, and then works. What was typed in between stays.
        speak(); until("why") { sees("The model stopped") && canTap("Try again") }
        assertEquals("Please ", draft.string)
        tap("Try again"); until("asked again") { sent.size == 2 }; until("why") { sees("The model stopped") && canTap("Try again") }
        draft.text.edit { append("now") }
        mac.pages["/api/voice/transcribe"] = { say("""{"text":"fix the login"}""") }
        tap("Try again"); until("the text") { "fix the login" in draft.string }; until("done") { sees("Dictate") && !sees("Try again") }
        assertEquals("Please now fix the login", draft.string)
        val bodies = sent.map { it.body!!.toByteArray() }
        assertEquals(3, bodies.size); assertArrayEquals("the same recording", bodies[0], bodies[2])

        // From another screen as well.
        mac.pages["/api/voice/transcribe"] = { stopped }
        speak(); until("why") { canTap("Try again") }
        show { DictationPill("another", { }) }; until("the pill") { canTap("Try again") }
        mac.pages["/api/voice/transcribe"] = { say("""{"text":"and test it"}""") }
        tap("Try again"); until("the text") { "and test it" in draft.string }

        // The app leaves the front before the computer has answered.
        open(); mac.pages["/api/voice/transcribe"] = { Thread.sleep(2_000); say("""{"text":"too late"}""") }
        val before = sent.size
        speak(); until("on its way") { sent.size > before }; away()
        until("it is kept") { sees("Recording stopped") && canTap("Try again") }; assertFalse("too late" in draft.string)
        mac.pages["/api/voice/transcribe"] = { say("""{"text":"in time"}""") }
        tap("Try again"); until("the text") { "in time" in draft.string }

        // It was meant for that place only, and dismissed it is gone.
        mac.pages["/api/voice/transcribe"] = { stopped }
        speak(); until("why") { canTap("Try again") }
        wait { graph.voice.choose(VoiceDestination(host.id, "openai")) }; until("no other place gets it") { sees("The model stopped") && !sees("Try again") }
        wait { graph.voice.choose(VoiceDestination(host.id)) }; turn(300); assertFalse(sees("Try again")); tap("Dismiss")
        speak(); until("why") { canTap("Try again") }; tap("Dismiss"); until("gone") { !sees("Try again") }

        // Silence is nothing to try again.
        mac.pages["/api/voice/transcribe"] = { say("""{"text":" "}""") }
        speak(); until("nothing heard") { sees("No speech was detected.") }; assertFalse(sees("Try again"))
    }
}

/** How a recording that is still here looks, for the eye. */
@RunWith(PicturesOnRequest::class)
internal abstract class KeptLook(private val look: String) : CardTest(look) {
    @Test
    fun `it says so over the box`() = with(stage) {
        val name = "kept-" + look.replace(Regex("[^A-Za-z0-9.]+"), "-").trim('-').ifEmpty { "dark" }
        offer(Three); open(); type("Please look at the settings page"); turn(600)
        val dictation = Dictation.of(graph)
        fun set(field: String, value: Any?) = Dictation::class.java.getDeclaredMethod("set" + field.replaceFirstChar(Char::uppercase), Class.forName(if (field == "draft") "dev.mako.vita.code.data.Draft" else "dev.mako.vita.code.composer.Dictation\$State")).apply { isAccessible = true }.invoke(dictation, value)
        set("draft", draft())
        val said = dev.mako.vita.code.data.Language.resources.getString(R.string.composer_isnt_connected_nothing_was_sent_anywhere_else, "Sam's MacBook Pro")
        set("state", Dictation.State.Failed(said, quiet = false, kept = true)); turn(900); shot("$name-box")
        show { androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = androidx.compose.ui.Alignment.CenterEnd) { DictationPill("another", { }) } }; turn(900); shot("$name-pill")
    }
}

internal class KeptDark : KeptLook("")
internal class KeptLight : KeptLook("light")
internal class KeptGerman : KeptLook("+de,language=de")
internal class KeptLarge : KeptLook("2.0,language=de,+de")

/** What is pasted, copied and looked up in the box. */
internal class PastedWordsTest : StandInTest() {
    @Test
    fun `pages, long texts, chips and prompts`() = with(stage) {
        fun paste(plain: String, html: String? = null) { clip(if (html == null) ClipData.newPlainText("", plain) else ClipData.newHtmlText("", plain, html)); paste() }
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }

        // The links of a page come along. The same words without them stay as they are.
        type("Read "); paste("See Docs", "<p>See <a href=\"https://example.com/docs\">Docs</a></p>")
        until("the link") { draft().string == "Read See [Docs](https://example.com/docs)" }
        type(""); paste("See Docs", "<p>See <b>Docs</b></p>"); until("the words") { draft().string == "See Docs" }

        // A thread's address makes no exception for a long text, and alone it is a chip.
        val address = "https://app.t3.codes/threads/${host.id}/t"
        type(""); paste("see $address\n" + "retrying build job\n".repeat(2_000)); until("a file") { draft().files.size == 1 }
        assertEquals("pasted-text.txt", draft().files.single().name); assertFalse("retrying" in draft().string)
        draft().clear(); turn(200); paste(address); until("a chip") { "t3-context://v1/thread/" in draft().string }

        // Copied, other apps get its name and this one all of it.
        copyAll(); val copied = clip()!!.getItemAt(0)
        assertTrue(copied.text.toString(), "t3-context://" in copied.text)
        val shown = copied.htmlText!!.substringAfter('>'); assertFalse(shown, "t3-context" in shown); assertTrue(shown, shown.trim().removeSuffix("</pre>").isNotBlank())
        assertEquals(1, decodeClipHtml(copied.htmlText)!!.records.size)

        // A model in a saved prompt has its name, and goes into the box as it was written.
        draft().clear(); turn(200)
        val model = host.config.value!!.providers.first().let { it.instanceId to it.models.first() }
        val mention = modelMention(model.first, model.second.slug)
        SavedPrompts.save(graph.prefs, "Compare $mention with the last run")
        type("/com"); until("the prompt") { sees("Compare ") }
        assertTrue("${words()}", words().none { mention in it }); shot("prompt-with-model")
    }
}
