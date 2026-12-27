package dev.mako.vita.code.composer

import android.view.KeyEvent
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.Vault
import dev.mako.vita.code.data.VoiceDestination
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.readGaps
import dev.mako.vita.protocol.str
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Then = StandInMac.Then

/** Back to Home: nothing of the chat is on the screen any more. */
private fun Stage.leave() { show { }; turn(300) }

/** An answer that is half written when the chat is left goes on where it was. */
internal class LeftGapTest : GapTest() {
    @Test
    fun `half an answer stays open to go on with, also over the end of the app`() = with(stage) {
        val finished = "{${StandInMac.Finished}}"
        chat(); drafted("Send it to [which customer? | Miller | Novak] and close the ticket.")
        type("Mil", into = "Something else"); assertEquals("Send it to Mil and close the ticket.", draft().string)
        leave()
        // The app could end now, and the next one would still know.
        turn(700); val next = Drafts(Vault(File(graph.context.filesDir, "vault")), graph.drafts.files, scope); wait { next.awaitLoaded() }
        next.open(reply).let { kept -> assertEquals("Send it to Mil and close the ticket.", kept.string); assertTrue(kept.gaps.single().marked) }

        open(parts = finished); turn(700)
        assertFalse("nothing comes up by itself", sees("Something else")); assertEquals(listOf("Mil"), stands())
        tap("Which customer? Mil"); until("the card") { canTap("Miller") }; turn(500); assertTrue("with what was typed", words().any { it == "Mil" })
        type("Miller & Sons", into = "Something else"); tap("Done"); until("it goes") { !sees("Something else") }; turn(600)
        assertEquals("Send it to Miller & Sons and close the ticket.", draft().string); assertEquals("now it is answered", emptyList<String>(), stands())
        // Closed by the user it is answered as well, however short it is.
        drafted("Send it to [which customer?] now."); type("Al", into = "Your answer"); pressBack(); turn(400); assertEquals("Send it to Al now.", draft().string); assertEquals(emptyList<String>(), stands())
    }
}

/** The same in a queued message that is being changed, and in a question for a side chat. */
internal class LeftGapElsewhereTest : GapTest() {
    private fun queue(status: String) = """{"runs":[{"id":"r1","ordinal":1,"status":"${if (status == "queued") "running" else "completed"}","userMessageId":"u1","requestedAt":"$Then","startedAt":"$Then"},
        {"id":"r2","ordinal":2,"status":"$status","userMessageId":"u2","queuePosition":0,"requestedAt":"$Then"}],
        "messages":[{"id":"u1","role":"user","text":"Hello","createdAt":"$Then","updatedAt":"$Then"},{"id":"u2","role":"user","text":"tell that customer","createdAt":"$Then","updatedAt":"$Then"}]}"""

    @Test
    fun `what is open comes along with a message that is given back`() = with(stage) {
        offer(Three); open(parts = queue("queued")); until("it waits") { sees("1 queued") }
        tap("1 queued", exact = false); until("the sheet") { sees("tell that customer") }; tap("tell that customer"); until("editing") { sees("Editing a queued message") }; closeSheets()
        val edit = Drafts.edit(host.id, "t", "r2"); graph.drafts.open(edit).setText(readGaps("Tell [which customer? | Miller | Novak] about it.")); turn(500)
        leave(); open(parts = queue("queued")); until("the edit goes on") { canTap("Update queued message") }; turn(500)
        tap("Which customer? Not answered yet"); until("with what was offered") { canTap("Novak") }; pressBack()
        // Its turn comes while nobody looks.
        leave(); open(parts = queue("running")); until("it is back in the box") { draft().string == "Tell which customer? about it." }; turn(500)
        assertEquals(listOf("which customer?"), stands()); assertEquals(listOf("Miller", "Novak"), draft().gaps.single().answers)

        draft().clear(); chat(); mac.answers["thread.fork"] = { throw Refusal("OrchestrationDispatchError", "Not now") }
        draft().setText(readGaps("/side Ask [which customer? | Miller | Novak] first")); turn(500)
        tap("Send"); until("asked first") { canTap("Novak") }; turn(600); tap("Send"); until("it is refused") { "Not now" in toasts }; turn(500)
        assertEquals("/side Ask which customer? first", draft().string); assertEquals(listOf("which customer?"), stands())
    }
}

/** An answer that is being said when the card or the chat is left. */
internal class LeftGapVoiceTest : WritingTest({ StandInMac("""{"voiceTranscription":true}""") }) {
    private fun say(text: String, code: Int = 200) = mockwebserver3.MockResponse.Builder().code(code).body(text).build()

    @Test
    fun `it lands in the message, or can be tried again`() = with(stage) {
        undrawn(); microphone()
        var fails = false
        mac.pages["/api/voice/status"] = { say("""{"supported":true,"state":"ready"}""") }
        mac.pages["/api/voice/models/prepare"] = { say("{}") }
        mac.pages["/api/voice/transcribe"] = { if (fails) say("""{"message":"Not now"}""", 500) else say("""{"text":"Miller and Sons"}""") }
        wait { graph.voice.choose(VoiceDestination(host.id)) }
        mac.thread("t", parts = "{${StandInMac.Finished}}"); val reply = Drafts.thread(host.id, "t")
        fun chat() { thread(host, "t"); until("the box") { canTap("Dictate") }; turn(300) }
        fun speaks() { draft().clear(); turn(500); smart.draftReply(reply, ThreadKey(host.id, "t")); turn(300); smart.finishes(reply, "Send it to [which customer?] now."); until("the card") { sees("Your answer") }; turn(900)
            tap("Dictate", first = true); until("it listens") { sees("Recording") }; turn(900) }
        val landed = { draft().string.startsWith("Send it to Miller and Sons") }

        chat(); speaks(); leave(); until("the words come after") { landed() }; assertEquals(1, draft().gaps.size)
        chat(); assertFalse(sees("Your answer"))

        // The computer can't write it down just now. The card is there again with the recording.
        fails = true; speaks(); pressBack(); until("it says so") { canTap("Try again") && sees("Your answer") }
        fails = false; tap("Try again"); until("the words") { landed() }; turn(400); pressBack()

        // The same with the chat left meanwhile, and somebody who comes back to it.
        fails = true; speaks(); leave(); turn(1_500); assertEquals("Send it to which customer? now.", draft().string)
        chat(); until("it says so here") { canTap("Try again") && sees("Your answer") }; fails = false; tap("Try again"); until("the words") { landed() }
    }
}

/** The card with a real keyboard. */
internal class GapKeysTest : CardKeys() {
    @Test
    fun `keys answer what a message leaves open`() = with(stage) {
        offer(Three); open(parts = "{${StandInMac.Finished}}"); keyboard()
        val reply = Drafts.thread(host.id, "t"); smart.draftReply(reply, ThreadKey(host.id, "t")); turn(300)
        smart.finishes(reply, "Go with [CSV | Which format? | JSON] and send it to [which customer? | Miller | Novak]."); until("the card") { canTap("JSON") }; turn(1_200)
        // On into the box for an answer of one's own, and out of it again without a sign left there.
        go("CSV"); go("Something else", from = false); key(KeyEvent.KEYCODE_TAB, KeyEvent.META_SHIFT_ON); go("JSON", from = false, back = true); shot("keys-reach"); key(KeyEvent.KEYCODE_ENTER); until("the next one") { sees("2 of 2") }; turn(600)
        assertEquals("Go with JSON and send it to which customer?.", draft().string)
        go("Novak"); key(KeyEvent.KEYCODE_ENTER); until("it goes") { !sees("2 of 2") }; turn(500)
        assertEquals("Go with JSON and send it to Novak.", draft().string)
    }
}
