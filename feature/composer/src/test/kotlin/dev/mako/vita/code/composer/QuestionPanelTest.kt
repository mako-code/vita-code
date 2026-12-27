package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ReadThroughTest {
    @Test fun skipped() {
        val read = ReadThrough()
        read.saw(400, 900, 0, 300)
        read.saw(400, 900, 600, 900)
        assertFalse(read.whole)
        read.saw(400, 900, 290, 599)
        assertFalse(read.whole)
        read.saw(400, 900, 590, 610)
        assertTrue(read.whole)
        read.saw(580, 600, 200, 600)
        assertFalse("a new layout needs a new reading", read.whole)
    }
}

internal class QuestionPanelTest : StandInTest() {
    @Test fun `one box, two drafts, a reversible pull and a deliberate last answer`() = with(stage) {
        val options = listOf("Security", "Comments", "Mentions", "Everything").joinToString { """{"label":"$it","description":"An alert for $it when the app is in the background."}""" }
        mac.thread("t", parts = """{${StandInMac.Running},
            "runtimeRequests":[{"id":"q","kind":"user_input","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
            "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"iq","item":{"id":"iq","type":"user_input_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","questions":[
            {"id":"a","header":"Notifications","question":"Check the notification settings on your phone. You can leave this conversation to look at the list. Which alerts are on?","options":[$options]},
            {"id":"b","header":"Days","question":"When?","multiSelect":true,"options":[{"label":"Monday"},{"label":"Tuesday"}]},
            {"id":"c","header":"Sound","question":"Which sound?","options":[{"label":"Bell"},{"label":"Chime"}]}]}}]}""")
        frameTime = java.time.Duration.ofNanos(1_000_000_000L / 120)
        val film = Film(this)
        film.open(host)
        until("a reading size question") { sees("Which alerts are on?") }; turn(800)
        val head = "Question 1 of 3"
        assertTrue("the chat keeps half the screen", place(head).top > window().height / 2)
        assertTrue("the button is always in reach", place("Next").bottom < window().height)
        assertTrue("the heading speaks", spoken().any { head in it && "Notifications" in it })
        assertFalse(sees("Something else"))
        type("Only security alerts", into = "Answer")
        val answer = graph.drafts.open(Drafts.question(host.id, "t", "q", "a"))
        assertTrue(draft().blank)
        film.take("question with keyboard") { film.begin(true) }
        assertTrue("the keyboard leaves the answer and chat in view", place(head).top > window().height * 0.30f)
        film.take("fold while the keyboard leaves", turns = 1) { tap(head, settle = false); film.begin(false) }
        film.tell()
        assertTrue(film.takes.filterNot { it.calm }.joinToString("\n"), film.takes.all { it.calm })
        until("the box is back") { !sees("Next") }
        type("A separate message")
        assertEquals("Only security alerts", answer.string)
        assertEquals("A separate message", draft().string)
        finger(head, 0f, -210f); turn(600)
        assertTrue(sees("Only security alerts") && !sees("A separate message"))
        finger(head, 0f, 125f, back = -125f); turn(450)
        assertTrue("turn back before letting go", sees("Next"))
        finger("Which alerts are on?", 0f, 245f); turn(450)
        assertTrue(sees("A separate message") && !sees("Next"))
        tap(head); turn(500)
        tap("Security")
        until("one tap to the next page") { sees("Question 2 of 3") }
        assertTrue("choosing none is an option", sees("When? (optional)") && canTap("Skip"))
        tap("Skip")
        until("the last question needs an answer") { sees("Question 3 of 3") && !canTap("Send answer") }
        tap("Back"); turn(400)
        tap("Monday"); tap("Tuesday")
        assertTrue("more than one choice waits", sees("Question 2 of 3") && canTap("Next"))
        tap("Back"); turn(400)
        assertEquals(listOf("Security"), answer.chosen.toList())
        tap("Next"); tap("Next"); tap("Chime")
        assertTrue("the last choice sends nothing", mac.asked("runtime-request.respond").isEmpty())
        tap("Send answer")
        until("one answer") { mac.asked("runtime-request.respond").size == 1 }
        val sent = mac.asked("runtime-request.respond").single()["answers"].obj()!!
        assertEquals("Security", sent["a"].str())
        assertEquals(listOf("Monday", "Tuesday"), sent["b"].arr()!!.map { it.str() })
        assertEquals("Chime", sent["c"].str())
        assertTrue(mac.asked("message.dispatch").isEmpty())
        assertEquals("A separate message", draft().string)
    }
}

internal class RequestKeysTest : CardKeys() {
    @Test fun `a keyboard can put the question away and choose a reply without sending it`() = with(stage) {
        mac.thread("t", parts = """{${StandInMac.Running},
            "runtimeRequests":[{"id":"q","kind":"user_input","status":"pending","createdAt":"${StandInMac.Then}","responseCapability":{"type":"live"}}],
            "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"iq","item":{"id":"iq","type":"user_input_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress","updatedAt":"${StandInMac.Then}","requestId":"q","questions":[
            {"id":"a","header":"Export","question":"Which file?","allowCustomAnswer":false,"options":[{"label":"CSV"},{"label":"JSON"}]}]}}]}""")
        thread(host, "t"); until("the card") { sees("Which file?") }; turn(700)
        keyboard()
        go("CSV")
        key(android.view.KeyEvent.KEYCODE_ESCAPE); turn(500)
        assertFalse(sees("Send answer"))
        go("Export")
        key(android.view.KeyEvent.KEYCODE_ENTER); turn(500)
        go("JSON")
        key(android.view.KeyEvent.KEYCODE_ENTER); turn(400)
        assertTrue(canTap("Send answer"))
        assertTrue(mac.asked("runtime-request.respond").isEmpty())
        go("Send answer")
        key(android.view.KeyEvent.KEYCODE_ENTER)
        until("a single reply") { mac.asked("runtime-request.respond").size == 1 }
    }
}

internal class SecretReadingTest : StandInTest() {
    @Test fun `save waits for every field and the delivery note, even across a fold`() = with(stage) {
        val fields = (1..8).joinToString { """{"name":"key$it","label":"Key $it","optional":${it > 1}}""" }
        mac.thread("t", parts = """{${StandInMac.Running},
            "visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"keys","item":{
            "id":"keys","type":"secret_request","threadId":"t","runId":"r1","ordinal":2,"status":"in_progress",
            "updatedAt":"${StandInMac.Then}","label":"Credentials","fields":[$fields],"secretStatus":"pending"}}]}""")
        thread(host, "t")
        until("the first field") { sees("Key 1") }
        turn(600)
        type("sample", into = "Key 1")
        assertFalse("more fields follow", canTap("Save"))
        tap("Secret"); turn(500)
        assertFalse(sees("Save"))
        assertTrue(draft().blank)
        tap("Secret"); turn(500)
        assertFalse("folding never counts as reading", canTap("Save"))
        readCard()
        until("the value was kept and the whole request was seen") { canTap("Save") }
        assertFalse("no value in the message", draft().string.contains("sample"))
        assertTrue(mac.asked("secrets.answerRequest").isEmpty())
    }
}
