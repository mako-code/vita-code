package dev.mako.vita.code

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.data.Alertness
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.followQuestions
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.watch.Answer
import dev.mako.vita.code.watch.AnswerReceiver
import dev.mako.vita.protocol.OrchestrationProtocolVersion
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** What somebody answers in the shade gets to the computer, or they hear why not. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
abstract class ShadeAnswer {
    internal fun phone(block: Phone.(StandInMac, EnvironmentConnection) -> Unit) = StandInMac().use { mac ->
        mac.thread("a", """{"title":"Task a","interactionMode":"plan"}""", "{${StandInMac.Finished}}")
        with(Phone()) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val host = join(mac)
            block(mac, host)
            end()
        }
    }

    internal fun Phone.shade(): String? = app.getSystemService(NotificationManager::class.java).activeNotifications
        .firstOrNull { it.tag == "${StandInMac.Id}/a" }?.notification?.extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString()

    internal fun Phone.answer(decision: String? = null, typed: String? = null, question: String? = null, owner: String = "a") {
        val request = if (decision == null && question == null) "" else "q1"
        val answer = Answer(StandInMac.Id, "a", owner, request, "Task a", "Run npm test?", questionId = question, decision = decision)
        val intent = Intent(AnswerReceiver.Act, null, app, AnswerReceiver::class.java).putExtra(AnswerReceiver.Extra, answer.encode())
        if (typed != null) RemoteInput.addResultsToIntent(arrayOf(RemoteInput.Builder("reply").build()), intent, Bundle().apply { putCharSequence("reply", typed) })
        app.sendBroadcast(intent)
        turn(100)
    }

    /** The app has just been started: the saved computers are read only when [read] is called. */
    internal fun Phone.notReadYet(): () -> Unit {
        @Suppress("UNCHECKED_CAST")
        fun <T> part(name: String) = graph.environments.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(graph.environments) as MutableStateFlow<T>
        val all = part<List<EnvironmentConnection>?>("_connections")
        val whole = part<Boolean>("_whole")
        val saved = all.value
        all.value = null
        whole.value = false
        return { all.value = saved; whole.value = true }
    }
}

class ReplyRefusedLaterTest : ShadeAnswer() {
    @Test fun `a reply that waits stands in its chat, and comes back with the reason when it is refused`() = phone { mac, host ->
        mac.away = true
        until("the line is gone") { host.link.value != Link.Online }
        answer(typed = "Now the tests")
        until("it waits") { shade()?.startsWith("Not sent yet.") == true }
        follow("vitacode://threads/${host.id}/a")
        until("it stands in the chat: ${spoken()}") { hears("Now the tests") }
        assertTrue("the mode of the thread is nobody's to change from the shade", mac.asked("thread.interaction-mode.set").isEmpty())
        graph.drafts.open(Drafts.thread(host.id, "a")).plan = true

        mac.answers["message.dispatch"] = { throw Refusal("OrchestrationDispatchError", "This thread was archived elsewhere.") }
        mac.away = false
        host.wake()
        until("it is refused") { graph.outbox.entries.value.isEmpty() }
        val draft = graph.drafts.open(Drafts.thread(host.id, "a"))
        assertEquals("Now the tests", draft.string.trim())
        assertFalse(draft.notice.isNullOrBlank())
        assertEquals("what was chosen for the next message stays", true, draft.plan)
    }
}

class ReplyTakenTest : ShadeAnswer() {
    @Test fun `a reply goes out as it was typed and leaves the mode of the thread alone`() = phone { mac, _ ->
        answer(typed = "Go on")
        until("it says so: ${shade()}") { shade() == "You: Go on" || shade()?.contains("Go on") == true }
        val sent = mac.asked("message.dispatch").single()
        assertEquals("Go on", sent["text"].str())
        assertEquals("start_immediately", sent["dispatchMode"].obj()?.get("type").str())
        assertTrue(mac.asked("thread.interaction-mode.set").isEmpty() && mac.asked("thread.runtime-mode.set").isEmpty())

        mac.answers["message.dispatch"] = { throw Refusal("OrchestrationDispatchError", "This thread is busy elsewhere.") }
        answer(typed = "And on")
        until("the reason is told") { shade() == "This thread is busy elsewhere." }
    }
}

class NotificationQuestionTest : ShadeAnswer() {
    private fun Phone.openAfterQuestion(owner: String) = runBlocking {
        graph.drafts.followQuestions(StandInMac.Id, owner, flowOf(ThreadState(sequence = 1, live = true)))
        graph.drafts.open(Drafts.thread(StandInMac.Id, owner)).string
    }

    @Test fun `a child question answered from the parent notification keeps the exact text on refusal`() = phone { mac, host ->
        mac.answers["runtime-request.respond"] = { throw Refusal("OrchestrationDispatchError", "Question closed") }
        graph.drafts.open(Drafts.thread(host.id, "child")).setText("New draft")
        answer(typed = "  Keep both\nlines", question = "choice", owner = "child")
        until("the notice explains where to recover the answer") { shade()?.contains("saved in the chat") == true }
        val call = mac.asked("runtime-request.respond").single()
        assertEquals("child", call["threadId"].str())
        assertEquals("  Keep both\nlines", call["answers"].obj()?.get("choice").str())
        assertEquals("", openAfterQuestion("a"))
        repeat(2) { assertEquals("New draft\n\n  Keep both\nlines", openAfterQuestion("child")) }
        assertTrue(graph.outbox.entries.value.isEmpty())
    }

    @Test fun `a timeout keeps the answer without submitting it on reconnect`() = phone { mac, host ->
        mac.away = true
        until("the line is gone") { host.link.value != Link.Online }
        answer(typed = "Indigo", question = "choice")
        until("the saved answer", 12_000) { shade()?.contains("saved in the chat") == true }
        mac.away = false
        host.wake()
        until("reconnected") { host.link.value == Link.Online }
        assertEquals("Indigo", openAfterQuestion("a"))
        assertTrue(mac.asked("runtime-request.respond").isEmpty())
    }

    @Test fun `a successful notification answer leaves no copy in the message draft`() = phone { mac, _ ->
        answer(typed = "Yes please", question = "choice")
        until("accepted") { shade()?.contains("Yes please") == true }
        assertEquals("", openAfterQuestion("a"))
        assertEquals(1, mac.asked("runtime-request.respond").size)
    }
}

class AllowFromColdTest : ShadeAnswer() {
    @Test fun `an answer that starts the app waits for the computers to be read`() = phone { mac, _ ->
        val read = notReadYet()
        answer(decision = "accept")
        turn(600)
        assertEquals("nothing is said before anything is known", null, shade())
        read()
        until("the computer has it") { mac.asked("runtime-request.respond").singleOrNull()?.get("decision").str() == "accept" }
        until("it says so") { shade() == "Allowed" || shade()?.startsWith("Allowed") == true }
    }
}

class LinkFromColdTest : ShadeAnswer() {
    @Test fun `a thread that is touched in the shade opens although the computers are not read yet`() = phone { _, host ->
        val read = notReadYet()
        follow("vitacode://threads/${host.id}/a")
        turn(600)
        read()
        until("the thread") { app.watch.openThread == host.id to "a" }
    }
}

class PreviewFromColdTest : ShadeAnswer() {
    @Test fun `a link to the computer's localhost asks although the computers are not read yet`() = phone { _, host ->
        val read = notReadYet()
        follow("vitacode://environments/${host.id}/local-preview?url=http%3A%2F%2Flocalhost%3A3000%2F")
        turn(600)
        val early = spoken()
        read()
        until("the question, not ${spoken()}") { hears("3000") }
        assertFalse("$early", early.any { "3000" in it })
    }
}

/** Out of sight, a connection that failed waits longer and longer. One the computer refused waits until it is woken. */
abstract class WaitingLine : ShadeAnswer() {
    internal fun waiting(block: Phone.(StandInMac) -> Unit) = phone { mac, host ->
        graph.prefs[AlertPrefs.alerts] = true
        graph.prefs[AlertPrefs.keep] = Keep.Always
        leave()
        until("nobody looks") { host.alertness == Alertness.Listening }
        val right = mac.descriptor
        mac.descriptor = json(right.toString().replace("\"orchestrationProtocolVersion\":$OrchestrationProtocolVersion", "\"orchestrationProtocolVersion\":1"))
        mac.away = true
        mac.away = false
        until("it waits") { host.link.value is Link.Blocked }
        mac.descriptor = right
        elapsed(1_500)
        assertTrue("nothing else wakes it", host.link.value is Link.Blocked)
        block(mac)
    }
}

class DecisionWakesLineTest : WaitingLine() {
    @Test fun `a decision from the shade ends the wait of its computer`() = waiting { mac ->
        answer(decision = "decline")
        until("the computer has it", 8_000) { mac.asked("runtime-request.respond").singleOrNull()?.get("decision").str() == "decline" }
        until("it says so: ${shade()}") { shade() == "Declined" }
    }
}

class ReplyWakesLineTest : WaitingLine() {
    @Test fun `a reply from the shade ends the wait of its computer`() = waiting { mac ->
        answer(typed = "Go on")
        until("the computer has it", 8_000) { mac.asked("message.dispatch").singleOrNull()?.get("text").str() == "Go on" }
    }
}
