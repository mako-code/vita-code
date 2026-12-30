package dev.mako.vita.code

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.play.get
import dev.mako.vita.protocol.str
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Each is a way on which Send once led to Home.

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class SendStays {
    /** Keep the refusal blocked until the launch reached the computer and this exact draft is on screen. */
    internal fun Phone.awaitLaunch(mac: StandInMac, text: String): Pair<String, String> {
        until("open the pending thread for $text") {
            val launch = mac.asked("orchestration.launchThread").lastOrNull() ?: return@until false
            launch["initialMessage"].obj()?.get("text").str() == text &&
                app.watch.openThread == (mac.id to launch["threadId"].str())
        }
        return checkNotNull(app.watch.openThread)
    }

    internal fun phone(block: Phone.(StandInMac, Talks) -> Unit) = StandInMac().use { mac ->
        val talks = Talks(mac)
        talks.talk("t", "Smooth chats list").apply { turn("What is slow here?", "The list."); tell() }
        withTestPhone {
            join(mac); until("Home") { sees("Smooth chats list") }; turn(800)
            block(mac, talks)
        }
    }
}

class SendStaysTest : SendStays() {
    @Test fun `a new thread opens at once while the computer is away`() = phone { mac, _ ->
        val host = graph.environments.connections.value!!.first()
        writeNew("Written without a line")
        mac.away = true; until("the line is gone") { host.link.value != Link.Online }; turn(400)
        Hand(this).tap(onSend()); turn(1_500); shot("send-away")
        assertNotNull("in front is ${app.watch.openThread}: ${spoken()}", app.watch.openThread)
        assertEquals("${spoken()}", 1, bubbles("Written without a line")); assertTrue("${spoken()}", hears("Waiting for Studio Mac"))
        // The round picture stands before the name from the start, so nothing in the header moves once it begins.
        fun name() = places("Written without a line").first { it.top < 200f }.left
        val before = name()
        val chat = app.watch.openThread
        mac.away = false; host.wake(); until("it has started") { mac.asked("orchestration.launchThread").isNotEmpty() && graph.outbox.entries.value.isEmpty() }; turn(1_500); shot("send-back")
        assertEquals("the name stands where it stood", name(), before, 1f)
        assertEquals(chat, app.watch.openThread); assertEquals("${spoken()}", 1, bubbles("Written without a line"))
    }

    @Test fun `a second tap on Send while the computer takes its time`() = phone { mac, talks ->
        talks.slow = 3_000
        writeNew("Sent with two taps")
        val at = onSend()
        Hand(this).tap(at)
        // The field lets go of the keyboard, and the box goes down with it.
        repeat(12) { keyboard(1_000 - 1_000 * (it + 1) / 12); frame(16) }
        Hand(this).tap(at); turn(5_000)
        assertNotNull("${spoken()}", app.watch.openThread); assertEquals(1, mac.asked("orchestration.launchThread").size)
    }

    @Test fun `a thumb that lands just beside Send closes nothing`() = phone { _, _ ->
        writeNew("Beside the button")
        val send = sendButton()!!; val wide = activity.window.decorView.width; println("Send at $send of $wide")
        for (at in listOf(Offset(wide - 4f, send.center.y), Offset(send.center.x, send.bottom + 24f))) {
            Hand(this).tap(at); turn(700)
            assertEquals("the box is still there after $at: ${spoken()}", true, hears("What should happen?") && sendButton() != null)
        }
    }

    @Test fun `a thumb that slips on Send sends, and one that slips off it does nothing`() = phone { mac, _ ->
        writeNew("Sent with a thumb that slips")
        val at = onSend()
        for (way in listOf(Offset(0f, 140f), Offset(60f, 140f), Offset(90f, 0f))) {
            Hand(this).swipe(at, at + way, steps = 4); turn(900)
            assertEquals("the box is still there after $way: ${spoken()}", at, sendButton()?.center)
        }
        assertEquals(0, mac.asked("orchestration.launchThread").size)
        Hand(this).swipe(at, at + Offset(0f, 45f), steps = 3); turn(1_500)
        assertNotNull("${spoken()}", app.watch.openThread); assertEquals(1, mac.asked("orchestration.launchThread").size)
    }

    @Test fun `Android's Back does not begin on Send or beside it, wherever the keyboard has pushed it`() = phone { _, _ ->
        fun views(view: View): List<View> = listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()
        fun clear(what: String) {
            val send = sendButton()!!; val root = activity.window.decorView; val kept = views(root).flatMap { it.systemGestureExclusionRects }
            for (x in listOf(send.left + 1, send.right - 1, root.width - 1f)) for (y in listOf(send.top + 1, send.center.y, send.bottom + 15)) assertTrue("$what: Back begins at $x, $y, kept away from $kept", kept.any { it.contains(x.toInt(), y.toInt()) })
            // Android listens to 200 dp of each edge at most.
            assertTrue("$what: $kept", kept.filter { it.right >= root.width - 1 }.sumOf { it.height() } < 200 * activity.resources.displayMetrics.density)
        }
        writeNew("Edges"); clear("with the keyboard")
        keyboard(0); turn(700); clear("without it")
        repeat(3) { keyboard(300 * (it + 1)); frame(16) }; clear("on its way")
        back(900); keyboard(0); turn(300)
        follow("vitacode://threads/${graph.environments.connections.value!!.first().id}/t"); until("the chat") { hears("The list.") }; type("In a chat"); turn(900); clear("in a chat")
        keyboard(900); turn(600); clear("in a chat with the keyboard")
    }

    @Test fun `a chat that is deleted beneath closes nothing but itself`() = phone { mac, talks ->
        val host = graph.environments.connections.value!!.first()
        fun delete(id: String, title: String) = mac.thread(id, """{"title":"$title","deletedAt":"2026-12-24T09:00:00.000Z"}""")
        talks.talk("u", "The other chat").apply { turn("And here?", "Here too."); tell() }
        follow("vitacode://threads/${host.id}/t"); until("the chat") { hears("The list.") }; turn(800)
        follow("vitacode://threads/${host.id}/u"); until("the other") { hears("Here too.") }; turn(800)
        type("Sent while the one below goes"); Hand(this).tap(onSend()); delete("t", "Smooth chats list"); turn(2_500)
        assertEquals("${spoken()}", host.id to "u", app.watch.openThread); assertTrue("${spoken()}", hears("Sent while the one below goes"))
        // And the same under a new thread that sets out.
        follow("vitacode://new"); until("the box") { hears("What should happen?") }; turn(900); type("From a chat"); turn(400)
        Hand(this).tap(onSend()); delete("u", "The other chat"); turn(2_500)
        val mine = app.watch.openThread
        assertTrue("$mine ${spoken()}", mine != null && mine.second !in setOf("t", "u") && hears("From a chat"))
        back(900); assertEquals("nothing dead lies beneath", null, workspace.front)
    }

    @Test fun `words for a chat that was deleted on the computer wait on Home as a new task`() = phone { mac, _ ->
        val host = graph.environments.connections.value!!.first()
        follow("vitacode://threads/${host.id}/t"); until("the chat") { hears("The list.") }; turn(800)
        mac.away = true; until("the line is gone") { host.link.value != Link.Online }; turn(400)
        type("Round the prices"); Hand(this).tap(onSend()); turn(900)
        mac.answers["message.dispatch"] = { throw Refusal("OrchestrationDispatchError", "No orchestration projection exists for thread t.") }
        mac.answers["orchestration.getThreadLinkMetadata"] = { json("{}") }
        mac.gone += "t"; mac.remove("t"); mac.away = false; host.wake()
        until("the computer has refused it") { graph.outbox.entries.value.isEmpty() }; turn(900)
        if (app.watch.openThread != null) back(900)
        until("Home has it") { sees("Round the prices") }; turn(500); shot("send-deleted-home")
        assertTrue("${words()}", sees("Not sent"))
        tap("Round the prices"); until("it says why") { hears("That thread was deleted, so what you wrote is here as a new task.") }; turn(500); shot("send-deleted-task")
        assertTrue("nothing failed to start: ${words()}", !sees("Could not start the task"))
        assertTrue("${spoken()}", hears("Round the prices"))
    }

    @Test fun `a thread the computer refuses says so in its chat, and gives every word back`() = phone { mac, _ ->
        val refuses = CountDownLatch(1)
        mac.answers["orchestration.launchThread"] = { refuses.await(20, TimeUnit.SECONDS); throw Refusal("OrchestrationDispatchError", "This branch is gone.") }
        writeNew("Work on the branch"); Hand(this).tap(onSend()); turn(900)
        val chat = awaitLaunch(mac, "Work on the branch")
        type("And the tests"); turn(300); Hand(this).tap(onSend()); refuses.countDown()
        until("it says so") { hears("This task didn’t start") }; turn(900); shot("send-refused")
        assertEquals(chat, app.watch.openThread); assertTrue("${spoken()}", hears("This branch is gone.")); assertEquals("${spoken()}", null, sendButton())
        tap("Edit task"); turn(900); shot("send-refused-edit")
        assertTrue("${spoken()}", hears("Work on the branch")); assertTrue("what came after it: ${spoken()}", hears("And the tests"))
    }

    @Test fun `a waiting task that is taken back to be changed starts once, with all that was written for it`() = phone { mac, _ ->
        val host = graph.environments.connections.value!!.first()
        graph.prefs[PlayPrefs.pet] = Pet.Nook
        fun counted(count: Count) = graph.growth.growth.value[count]
        writeNew("Taken back"); graph.drafts.open(dev.mako.vita.code.data.Drafts.task()).ways += How.Voice; mac.away = true; until("the line is gone") { host.link.value != Link.Online }; turn(400)
        Hand(this).tap(onSend()); turn(1_500); type("And a second thought"); turn(300); Hand(this).tap(onSend()); turn(900)
        fun editFirst() = stops().filter { it.says() == "Edit this message" }.minByOrNull { it.boundsInRoot.top }
        until("both messages are queued and the first can be edited") { graph.outbox.entries.value.size == 2 && editFirst()?.clicks == true }
        assertTrue("The editor accepted the tap", editFirst()!!.config[SemanticsActions.OnClick].action!!())
        until("both messages are in the editor") { hears("What should happen?") && spoken().any { "Taken back" in it && "And a second thought" in it } }
        shot("send-taken-back")
        mac.away = false; host.wake(); until("it is back") { host.link.value == Link.Online }; turn(2_500)
        assertEquals("nothing goes out that was taken back", 0, mac.asked("orchestration.launchThread").size + mac.asked("message.dispatch").size)
        assertEquals("and nothing of it counts for the pet", 0, counted(Count.Messages))
        Hand(this).tap(onSend()); until("it has started") { mac.asked("orchestration.launchThread").size == 1 }; turn(1_500)
        assertNotNull(app.watch.openThread); assertEquals(1, mac.asked("orchestration.launchThread").size)
        assertEquals("the pet hears of it once, and that it was spoken", 1 to 1, counted(Count.Messages) to counted(Count.Voiced))
    }

    @Test fun `what is sent while a thread starts keeps what the thread may do`() = phone { mac, talks ->
        talks.slow = 1_500
        writeNew("Ask before you act"); graph.drafts.open(dev.mako.vita.code.data.Drafts.task()).runtimeMode = "approval-required"; turn(300)
        Hand(this).tap(onSend()); turn(500); type("And be careful"); turn(300); Hand(this).tap(onSend())
        until("both are there") { mac.asked("message.dispatch").size == 1 }; turn(900)
        assertEquals("approval-required", mac.asked("orchestration.launchThread").single()["runtimeMode"].str())
        assertEquals("never more than was allowed", emptyList<String?>(), mac.asked("thread.runtime-mode.set").map { it["runtimeMode"].str() }.filter { it != "approval-required" })
    }

    @Test fun `a message the chat shows before the computer has answered is on its way no longer`() = phone { mac, _ ->
        val host = graph.environments.connections.value!!.first()
        val takes = mac.answers.getValue("message.dispatch")
        val acknowledge = CountDownLatch(1)
        mac.answers["message.dispatch"] = { asked -> takes(asked).also { check(acknowledge.await(20, TimeUnit.SECONDS)) } }
        follow("vitacode://threads/${host.id}/t"); until("the chat") { hears("The list.") }; turn(800)
        try {
            type("Shown before the answer"); Hand(this).tap(onSend())
            until("reply visible before the acknowledgement") { hears("Done.") }
            assertEquals(1, bubbles("Shown before the answer"))
            assertEquals("Shown before the answer", graph.outbox.entries.value.single().message?.text)
        } finally {
            acknowledge.countDown()
        }
        until("the acknowledgement was matched to the visible message") {
            graph.outbox.entries.value.isEmpty() && graph.outbox.delivered.value.isEmpty()
        }
        assertEquals(1, bubbles("Shown before the answer"))
    }

    @Test fun `two taps in one moment start one thread`() = phone { mac, _ ->
        writeNew("Only once")
        val act = { tap("Send", wait = 0) }; act(); act(); turn(2_500)
        assertNotNull(app.watch.openThread); assertEquals(1, mac.asked("orchestration.launchThread").size)
    }
}

// The thumb of this one comes down after a number of pictures, so it keeps a process and a clock of its own.
class SendTapsAwayTest : SendStays() {
    /**
     * Beside a message that waits for the computer is a pencil, which takes it back into the box. On its way up it can pass where Send just was, under a
     * second tap. A page that glides swallows that tap, so this is about the first message of a thread, under which the page stands still.
     */
    @Test fun `nobody takes back a message by a tap while it is on its way up`() = phone { mac, _ ->
        val host = graph.environments.connections.value!!.first()
        mac.away = true; until("the line is gone") { host.link.value != Link.Online }; turn(400)
        val gone = ArrayList<Int>()
        var met = 0
        fun pencil() = stops().filter { "Edit this message" in it.says() }.maxByOrNull { it.boundsInRoot.top }?.boundsInRoot
        for (after in listOf(3, 6, 9, 12, 16, 20, 22, 25, 27, 30, 33, 36)) {
            val text = "Sent, and tapped after $after pictures"
            writeNew(text)
            Hand(this).tap(onSend())
            repeat(after) { frame() }
            val one = pencil(); frame(); val two = pencil()
            // Only one that moves is on its way.
            if (one != null && two != null && one.top - two.top > 1f) {
                met++
                Hand(this).tap(two.center - Offset(0f, one.top - two.top), frames = 0)
            }
            turn(900)
            if (graph.outbox.entries.value.none { text in it.message?.text.orEmpty() || text in it.toString() }) gone += after
            keyboard(0); back(1_200)
        }
        assertTrue("the pencil was met on its way only $met times", met > 3)
        assertEquals("taken back by a tap after so many pictures: $gone, of $met", emptyList<Int>(), gone)
    }
}

// The thumb of this one comes down after a number of pictures, so it keeps a process and a clock of its own.
class SendTapsMenuTest : SendStays() {
    /** The same for what a message has beside it once the computer has it, which can be while it still goes up. */
    @Test fun `a second tap on Send never opens the menu of the message`() = phone { _, talks ->
        talks.slow = 0
        val opened = ArrayList<Int>()
        var met = 0
        fun more() = stops().filter { "More about this message" in it.says() }.maxByOrNull { it.boundsInRoot.top }?.boundsInRoot
        for (after in listOf(6, 9, 12, 16, 20, 25, 30, 36)) {
            writeNew("Sent, and tapped after $after pictures")
            Hand(this).tap(onSend())
            repeat(after) { frame() }
            val one = more(); frame(); val two = more()
            if (one != null && two != null && one.top - two.top > 1f) {
                met++
                Hand(this).tap(two.center - Offset(0f, one.top - two.top), frames = 0)
            }
            turn(900)
            if (hears("Save as prompt")) { opened += after; back(700) }
            keyboard(0); back(1_200)
        }
        assertTrue("it was met on its way only $met times", met > 0)
        assertEquals("opened by a tap after so many pictures: $opened, of $met", emptyList<Int>(), opened)
    }
}

// The thumb of this one comes down after a number of pictures, so it keeps a process and a clock of its own.
class SendRefusedMeanwhileTest : SendStays() {
    @Test fun `a second message whose Send meets the refusal is given back once, and the thumb touches nothing else`() = phone { mac, _ ->
        val wrong = ArrayList<String>()
        // So many pictures after the refusal has set out the thumb comes down. Before it, when there are less than none.
        for ((round, late) in listOf(-3, -1, 0, 1, 2, 3, 4, 6, 9, 20).withIndex()) {
            val refuses = CountDownLatch(1)
            mac.answers["orchestration.launchThread"] = { refuses.await(20, TimeUnit.SECONDS); throw Refusal("OrchestrationDispatchError", "This branch is gone.") }
            writeNew("Branch $round"); Hand(this).tap(onSend()); animate(700)
            val chat = awaitLaunch(mac, "Branch $round")
            type("And tests $round"); animate(300); val at = onSend()
            if (late >= 0) { refuses.countDown(); repeat(late) { frame() } }
            Hand(this).tap(at)
            if (late < 0) { repeat(-late) { frame() }; refuses.countDown() }
            until("the rejected task is editable, $late") {
                assertFalse("lost the pending message at $late", hears("No conversation yet"))
                hears("This task didn’t start") && hears("Edit task")
            }
            animate(700)
            if (app.watch.openThread != chat) wrong += "$late: $chat was in front, then ${workspace.front}"
            else {
                tap("Edit task"); animate(700)
                val box = spoken().filter { "Branch $round" in it }
                val times = box.joinToString().split("And tests $round").size - 1
                if (box.isEmpty() || times != 1) wrong += "$late: the second message is there $times times, ${spoken()}"
            }
            if (graph.outbox.entries.value.isNotEmpty()) wrong += "$late: still to go out: ${graph.outbox.entries.value.map { it.message?.text }}"
            keyboard(0); back(wait = 0); animate(700); back(wait = 0); animate(700); until("Home, $late: ${workspace.front}", 4_000) { workspace.front == null }
        }
        assertEquals(wrong.joinToString("\n", postfix = "\n"), 0, wrong.size)
    }
}
