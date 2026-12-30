package dev.mako.vita.code.composer

import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.control
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Then = StandInMac.Then
private const val Steer = "Steer the agent with this"

/** What a computer needs to say so that the agent can be steered. */
private const val Steerable = """"providerSessions":[{"id":"s","status":"running","capabilities":{"turns":{"supportsActiveSteering":true}}}],"providerTurns":[{"id":"pt","runAttemptId":"a1","status":"running"}]"""

/** Messages that wait, each as its run, its words and whatever else its message has. [model] is the selection its run was given. */
internal class Waiting(val run: String, val text: String, val more: String = "", val message: String = "m-$run", val model: String? = null)

/** A thread with [waiting] behind a turn that [runs], or that was stopped with the queue [held]. */
internal fun line(vararg waiting: Waiting, runs: Boolean = true, held: Boolean = false): String {
    val end = if (runs) "null" else "\"$Then\""
    val first = """{"id":"r1","ordinal":1,"status":"${if (runs) "running" else "interrupted"}","userMessageId":"u1","activeAttemptId":"a1","requestedAt":"$Then","startedAt":"$Then","completedAt":$end}"""
    val queued = waiting.mapIndexed { at, one -> """{"id":"${one.run}","ordinal":${at + 2},"status":"queued","userMessageId":"${one.message}","queuePosition":${at + 1},"queueHeld":$held,"requestedAt":"$Then"${one.model?.let { ",\"modelSelection\":$it" }.orEmpty()}}""" }
    val said = waiting.map { """{"id":"${it.message}","role":"user","createdBy":"user","text":"${it.text}","createdAt":"$Then","updatedAt":"$Then"${it.more}}""" }
    return """{"runs":[${(listOf(first) + queued).joinToString(",")}],"messages":[${(listOf("""{"id":"u1","role":"user","text":"Hello","createdAt":"$Then","updatedAt":"$Then"}""") + said).joinToString(",")}],$Steerable}"""
}

/** Shows the chat with a menu host, as the app has one, and opens its queue. */
internal fun Stage.openQueue(host: dev.mako.vita.code.data.EnvironmentConnection, count: Int) {
    thread(host, "t"); until("the queue") { sees("$count queued") || sees("Queue paused") }; turn(500)
    if (sees("$count queued")) tap("$count queued", exact = false) else tap("Queue paused", exact = false)
    until("the sheet") { sheets.open }; turn(700)
}

/** What the arrow beside a waiting message says and does. */
internal class QueueArrowTest : StandInTest() {
    @Test
    fun `it steers while a turn runs and says so, and sends once nothing does`() = with(stage) {
        mac.thread("t", parts = line(Waiting("r2", "Use the new icons")))
        openQueue(host, 1); shot("queue-steer")
        assertTrue("as the menu says it: ${words()}", canTap(Steer)); assertFalse("and nothing else", sees("Send now"))
        tap(Steer); until("the agent is steered") { mac.asked("queued-message.promote-to-steer").size == 1 }
        assertEquals("r2", mac.asked("queued-message.promote-to-steer").single()["queuedRunId"].str())

        mac.thread("t", parts = line(Waiting("r2", "Use the new icons"), runs = false, held = true))
        until("nothing runs") { canTap("Send now") }; turn(300); shot("queue-send"); assertFalse(sees(Steer))
        tap("Send now"); until("it starts") { mac.asked("queued-run.start").size == 1 }
    }
}

/** The queue is a centered sheet on a tablet and never spans the full window. */
internal class QueueSwipeTest : StandInTest(look = "+w1280dp-h800dp-mdpi") {
    @Test fun `swiping a queued message uses the sheet width and leaves the other messages alone`() = with(stage) {
        val keep = Waiting("r2", "Keep working")
        val drop = Waiting("r3", "Cancel the old plan")
        mac.thread("t", parts = line(keep, drop))
        openQueue(host, 2)
        until("both messages") { sees(keep.text) && sees(drop.text) }
        shot("queue-wide")
        finger(drop.text, -70f, 1f, wait = 800)
        assertTrue("a short drag leaves everything in place", mac.asked("queued-run.cancel").isEmpty())
        finger(drop.text, -285f, 2f, wait = 900, cancel = true)
        assertTrue("Android cancel never commits a swipe", mac.asked("queued-run.cancel").isEmpty())
        finger(drop.text, -285f, 2f, wait = 900)
        until("only the chosen message is removed") { canTap("Undo") && mac.asked("queued-run.cancel").isNotEmpty() }
        assertEquals("r3", mac.asked("queued-run.cancel").single()["runId"].str())
        assertTrue(sees(keep.text))
        assertFalse(sees(drop.text))
        shot("queue-wide-undo")
    }
}

internal class QueueAccessTest : StandInTest() {
    @Test fun `losing permission closes a pending removal and keeps the remaining queue read only`() = with(stage) {
        val message = Waiting("r2", "Keep this private")
        mac.thread("t", parts = line(message))
        openQueue(host, 1)
        tap(message.text, long = true)
        until("remove option") { canTap("Remove") }
        val all = mac.scopes
        fun revoke(permission: Scope) {
            mac.scopes = mac.scopes - permission.wire
            mac.away = true
            until("away") { host.link.value != Link.Online }
            mac.away = false
            host.wake()
            until("new permissions") { host.link.value == Link.Online && host.scopes.value == mac.scopes.toSet() }
            turn(800)
        }
        assertTrue(Scope.OrchestrationOperate.wire in all)
        revoke(Scope.OrchestrationOperate)
        assertFalse("a pending menu still allows Remove", canTap("Remove"))
        if (!sheets.open) {
            until("queued message indicator") { sees("1 queued") }
            tap("1 queued", exact = false)
            until("queue") { sheets.open }
        }
        until("read-only queue") { sees(message.text) }
        assertFalse(canTap(Steer))
        finger(message.text, -220f, 0f, wait = 800)
        assertTrue("a swipe cannot remove a read-only message", mac.asked("queued-run.cancel").isEmpty())
        revoke(Scope.OrchestrationRead)
        assertFalse("the queue remains readable", sees(message.text))
    }
}

/** The menu of a message in a long queue. */
internal class QueueEndsTest : StandInTest() {
    @Test
    fun `a message goes to the front or to the end in one step`() = with(stage) {
        mac.thread("t", parts = line(Waiting("r2", "First of them"), Waiting("r3", "Second of them"), Waiting("r4", "Third of them"), Waiting("r5", "Fourth of them")))
        openQueue(host, 4)
        fun menu(message: String) { tap(message, long = true); until("its menu") { canTap("Remove") }; turn(700) }
        fun choose(what: String, asked: Int) { tap(what); until("asked") { mac.asked("queued-run.reorder").size == asked }; until("the queue again") { sees("Waiting to be sent") }; turn(700) }
        fun moved() = mac.asked("queued-run.reorder").last()

        menu("Fourth of them"); shot("queue-menu-last"); assertTrue(canTap("Move up")); assertFalse("it is there", sees("Move to end"))
        choose("Move to front", 1)
        assertEquals("r5", moved()["runId"].str()); assertEquals("before the first", "r2", moved()["beforeRunId"].str())

        menu("First of them"); assertFalse("it is there", sees("Move to front"))
        choose("Move to end", 2)
        assertEquals("r2", moved()["runId"].str()); assertEquals("behind all", JsonNull, moved()["beforeRunId"])

        menu("Second of them"); shot("queue-menu-middle"); assertTrue(canTap("Move to end")); assertFalse("one step up is the front", sees("Move to front"))
    }
}

/** A message somebody took out of the queue and wants back. */
internal abstract class QueueUndoBase : StandInTest() {
    protected val picture = ""","attachments":[{"type":"image","id":"a1","name":"screen.png","mimeType":"image/png","sizeBytes":4}]"""
    protected val first = Waiting("r2", "First of them")
    protected val last = Waiting("r4", "Third of them")
    protected val inBox = "It couldn’t go back into its place in the queue, so it is in the message box."

    /** Takes the second of three out, which leaves the others. */
    protected fun remove(second: Waiting) = with(stage) {
        mac.stored["a1"] = StandInMac.Stored("screen.png", "pict".toByteArray())
        mac.thread("t", parts = line(first, second, last))
        openQueue(host, 3)
        tap(second.text, long = true); until("its menu") { canTap("Remove") }; turn(700); tap("Remove")
        until("it is removed") { mac.asked("queued-run.cancel").size == 1 && canTap("Undo") }; assertTrue("its line stands there", sees("Removed")); assertFalse(sees(second.text))
        assertEquals("r3", mac.asked("queued-run.cancel").single()["runId"].str())
    }
}

internal class QueueUndoAccessTest : StandInTest() {
    @Test fun `a refused restore never copies a previous session into a different draft`() = with(stage) {
        mac.thread("t", parts = line(Waiting("r2", "Private notes")))
        val queued = wait { host.thread("t").first { it.live && it.control().queue.isNotEmpty() } }
        val taken = TakenOut(queued.control().queue.single(), emptySet())
        mac.thread("t", parts = line(Waiting("r3", "Another task")))
        val release = java.util.concurrent.CountDownLatch(1)
        mac.answers["message.dispatch"] = {
            release.await(15, java.util.concurrent.TimeUnit.SECONDS)
            throw Refusal("OrchestrationDispatchError", "Queue closed")
        }
        val access = QueueAccess(host, "t")
        val restore = scope.async { access.putBack(graph, taken) }
        try {
            until("restore has started") { mac.asked("message.dispatch").isNotEmpty() }
            pretend<ChatAccess?>(host, "_chatAccess") { null }
            draft().setText("Current draft")
        } finally {
            release.countDown()
        }
        assertEquals("Undo couldn’t finish because access to this chat changed.", wait { restore.await() })
        assertEquals("Current draft", draft().string)
    }
}

internal class QueueUndoTest : QueueUndoBase() {
    @Test
    fun `it comes back with its words and files, to where it was`() = with(stage) {
        remove(Waiting("r3", "Second of them", picture))
        // Somebody has added another one since.
        val added = Waiting("r5", "Fourth of them")
        mac.thread("t", parts = line(first, last, added))
        mac.answers["message.dispatch"] = { asked -> mac.thread("t", parts = line(first, last, added, Waiting("r6", "Second of them", picture, asked["messageId"].str()!!))); json("{}") }
        tap("Undo"); until("it has its place") { mac.asked("queued-run.reorder").isNotEmpty() }; turn(500)
        val sent = mac.asked("message.dispatch").single()
        assertEquals("Second of them", sent["text"].str()); assertEquals(listOf("a1"), attachmentsOf(sent).map { it["id"].str() })
        assertEquals("it waits as before", "queue_after_active", sent["dispatchMode"].obj()!!["type"].str())
        val moved = mac.asked("queued-run.reorder").single()
        assertEquals("r6", moved["runId"].str()); assertEquals("before the one it stood before", "r4", moved["beforeRunId"].str())
        assertTrue("the message box is left alone", draft().blank); assertFalse(sees(inBox)); until("its line is gone") { !sees("Removed") && sees("Second of them") }; assertTrue("nothing lies over the sheet: $toasts", toasts.isEmpty())
    }
}

internal class QueueUndoToBoxTest : QueueUndoBase() {
    @Test
    fun `once the turn is over it goes into the message box, in front of what is there`() = with(stage) {
        remove(Waiting("r3", "Second of them", picture))
        draft().setText("My own words")
        mac.thread("t", parts = line(first, last, runs = false, held = true)); turn(300)
        tap("Undo"); until("it is said") { sees(inBox) }
        assertEquals("Second of them\n\nMy own words", draft().string); assertEquals(listOf("screen.png"), draft().liveFiles().map { it.name })
        assertTrue("nothing goes out by itself", mac.asked("message.dispatch").isEmpty())
    }
}

internal class QueueUndoAccountTest : QueueUndoBase() {
    private val home = ModelSelection("home", "m")
    private fun undo() = with(stage) {
        remove(Waiting("r3", "Second of them", model = """{"instanceId":"home","model":"m"}"""))
        mac.thread("t", parts = line(first, last, runs = false, held = true)); turn(300)
        tap("Undo"); until("it is said") { sees(inBox) }
        assertEquals("Second of them", draft().string)
    }

    @Test
    fun `in the message box it keeps the account it waited for`() {
        undo(); assertEquals(home, draft().model)
    }

    @Test
    fun `an account picked for the next message stands`() {
        val picked = ModelSelection("third", "m")
        draft().model = picked
        undo(); assertEquals(picked, draft().model)
    }
}

internal class QueueUndoElsewhereTest : QueueUndoBase() {
    @Test
    fun `a computer that gives it another place does not keep it there`() = with(stage) {
        remove(Waiting("r3", "Second of them"))
        mac.thread("t", parts = line(first, last))
        mac.answers["message.dispatch"] = { asked -> mac.thread("t", parts = line(first, last, Waiting("r6", "Second of them", message = asked["messageId"].str()!!))); json("{}") }
        mac.answers["queued-run.reorder"] = { throw Refusal("OrchestrationDispatchError", "No") }
        tap("Undo"); until("it is said", 20_000) { sees(inBox) }
        assertEquals("r6", mac.asked("queued-run.cancel").last()["runId"].str()); assertEquals("Second of them", draft().string)
    }
}

internal class QueueUndoGuestTest : QueueUndoBase() {
    @Test
    fun `what a guest wrote is never sent in the name of the user`() = with(stage) {
        remove(Waiting("r3", "From a guest", ""","context":{"version":1,"records":[],"guest":{"name":"Robin","text":"From a guest"}}"""))
        tap("Undo"); until("it is said") { sees(inBox) }
        assertTrue(mac.asked("message.dispatch").isEmpty()); assertEquals("From a guest", draft().string)
    }
}

/** The lines of messages that were taken out, in the sheet itself. */
internal class QueueLinesTest : QueueUndoBase() {
    private fun top(text: String) = stage.place(text).top

    @Test
    fun `each stands where its message was, and the sheet stays until the last one is over`() = with(stage) {
        val all = listOf(first, Waiting("r3", "Second of them"), last)
        val left = java.util.concurrent.CopyOnWriteArrayList(all)
        mac.answers["queued-run.cancel"] = { asked ->
            left.removeIf { it.run == asked["runId"].str() }
            mac.thread("t", parts = if (left.isEmpty()) line() else line(*left.toTypedArray())); json("{}")
        }
        mac.thread("t", parts = line(*all.toTypedArray())); openQueue(host, 3)
        fun out(text: String) { tap(text, long = true); until("its menu") { canTap("Remove") }; turn(300); tap("Remove"); until("its line") { !sees(text) } }
        fun lines() = words().count { it == "Removed" }

        out("Second of them"); turn(300); shot("queue-line"); assertEquals(1, lines())
        assertTrue("between the two others", top("First of them") < top("Removed") && top("Removed") < top("Third of them"))
        out("Third of them"); turn(300); shot("queue-lines"); assertEquals("one under the other", 2, lines()); assertTrue(sees("First of them"))
        out("First of them"); until("the queue is empty") { mac.asked("queued-run.cancel").size == 3 }; turn(500)
        assertTrue("there is still something to undo", sheets.open && canTap("Undo")); shot("queue-line-last")
        until("the time is over") { !sheets.open }
        assertTrue("nothing lies over it: $toasts", toasts.isEmpty()); assertTrue(mac.asked("message.dispatch").isEmpty() && draft().blank)
    }
}

/** A computer that does not let go of a message. */
internal class QueueRefusesTest : QueueUndoBase() {
    @Test
    fun `the message is there again, with the reason`() = with(stage) {
        mac.thread("t", parts = line(first, last)); openQueue(host, 2)
        mac.answers["queued-run.cancel"] = { throw Refusal("OrchestrationDispatchError", "Run r2 is not queued.") }
        tap("First of them", long = true); until("its menu") { canTap("Remove") }; turn(500); tap("Remove")
        until("why") { sees("Run r2 is not queued.") }; assertTrue(sees("First of them")); assertFalse(sees("Removed")); assertTrue(toasts.isEmpty())
    }
}
