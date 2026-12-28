package dev.mako.vita.code.thread

import android.app.Application
import android.view.accessibility.AccessibilityManager
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.MarkdownStream
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.SendMode
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.formatReference
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val NotHere = "That message isn’t in this thread any more."

private fun requests(count: Int, first: String = "Answer 1", began: Long = System.currentTimeMillis() - 600_000) = Script(began).apply {
    for (i in 1..count) { turn("Request $i"); say(if (i == 1) first else "Answer $i"); done() }
}.state()

private fun ThreadState.without(rows: Int) = rows.let { gone -> copy(rows = this.rows.drop(gone), items = items.drop(gone), messages = messages.drop(gone)) }

/** Jumps in a chat, and the ways back from them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatNavigationTest {
    private val stage = ThreadStage()
    @After fun close() = stage.end()

    private val map get() = stage.host.requestMap!!
    private val view get() = map.model.view.value
    private fun inSight() = map.scroll.list.layoutInfo.visibleItemsInfo.map { it.key.toString() }
    private fun ThreadStage.until(what: String, holds: () -> Boolean) {
        repeat(300) { if (holds()) return; turn(30) }
        assertTrue("$what: $toasts ${words()}", holds())
    }

    @Test fun `the open chat follows a screen reader turning on and off`() = with(stage) {
        val manager = root.context.getSystemService(AccessibilityManager::class.java)!!
        val enabled = manager.isEnabled
        val chat = Script()
        try {
            shadowOf(manager).setEnabled(false)
            show(Script.shell(), chat.state())
            assertTrue("no idle announcement node", announcements().isEmpty())
            shadowOf(manager).setEnabled(true)
            until("starts silently") { "" in announcements() }
            chat.turn("Check the draft")
            state(chat.state())
            until("working") { "Working" in announcements() }
            chat.say("Ready.")
            chat.done()
            state(chat.state())
            until("finished") { "Done" in announcements() }
            shadowOf(manager).setEnabled(false)
            until("stops listening") { announcements().isEmpty() }
        } finally {
            shadowOf(manager).setEnabled(enabled)
        }
    }

    @Test fun `closing a long message far down in it brings back its beginning`() = with(stage) {
        val spoken = (1..90).joinToString(" ") { "This is sentence number $it of what was dictated." }
        show(Script.shell(), Script().apply {
            turn(spoken); say("Fine."); done()
            for (i in 1..12) { turn("Request $i"); say("Answer $i. " + "It goes on for some lines. ".repeat(12)); done() }
        }.state())
        until("the chat") { view.lines.isNotEmpty() }
        val key = view.lines.first { it is Line.Sent }.key
        repeat(8) { scroll(-3_000f) }
        tap("Show full message")
        scroll(1_500f)
        val before = map.scroll.list.layoutInfo.visibleItemsInfo.first()
        assertTrue("far down in it: ${before.key} at ${before.offset}", before.key == key && before.offset < -800)
        tap("Show less", wait = 1_500)
        val after = map.scroll.list.layoutInfo.visibleItemsInfo.first()
        assertEquals(key, after.key)
        assertEquals(0f, after.offset.toFloat(), 2f)
    }

    @Test fun `a jump that fails leaves the reader at the end with nothing to go back to`() = with(stage) {
        show(Script.shell(), requests(8).copy(historyCursor = "older", partial = true))
        assertTrue(sees("Answer 8"))
        // The computer can't be asked here.
        map.visitBookmark("gone", loaded = false)
        until("it says why") { toasts.isNotEmpty() }
        assertEquals(listOf("Could not load earlier activity."), toasts.filter { "Loading" !in it })
        assertTrue(map.scroll.following); assertFalse(map.canReturn)
        toasts.clear()
        // With all of the chat here it is known to be gone.
        state(requests(8))
        map.visitBookmark("gone", loaded = false)
        until("it says so") { NotHere in toasts }
        assertTrue(map.scroll.following); assertFalse(map.canReturn)
    }

    @Test fun `whoever scrolls while a message loads is not pulled away`() = with(stage) {
        val whole = requests(16)
        val target = whole.messages.first().id
        begin(Script.shell(), whole.without(4), ThreadPhase.Saved); turn(1_200)
        assertTrue(sees("Answer 16"))
        map.visitBookmark(target, loaded = false); turn(200)
        scroll(-500f)
        phase(ThreadPhase.Live); state(whole, wait = 1_500)
        assertFalse(map.canReturn); assertFalse(target in inSight())
        // Nobody touches it this time.
        phase(ThreadPhase.Saved); state(whole.without(4))
        map.visitBookmark(target, loaded = false); turn(200)
        assertFalse("nothing changes before it is there", map.canReturn)
        state(whole, wait = 0); phase(ThreadPhase.Live)
        until("the jump") { map.canReturn && target in inSight() }
    }

    @Test fun `Back leaves the chat once a message was sent after a jump`() = with(stage) {
        show(Script.shell(), requests(16))
        assertTrue(sees("Answer 16"))
        map.visit(view.lines.first { it.isAsked })
        until("the jump") { map.canReturn }
        turn(700)
        runBlocking { graph.outbox.send(host.environmentId, "t", OutgoingMessage(messageId = "next", text = "And now this"), held = true) }
        assertTrue(sees("And now this"))
        until("nothing to go back to") { !map.canReturn }
    }

    private fun ThreadStage.marks(seventh: String) {
        map.visit(view.lines.first { it.asked() == seventh })
        until("the jump") { map.canReturn }
        turn(900)
        assertTrue(sees(seventh))
        assertEquals("after the jump", 6, map.current(view))
        // The place on the page counts once somebody moves it.
        scroll(-2f)
        assertEquals("by where it stands", 6, map.current(view))
        assertEquals("and at the place of the list", seventh, view.lines[view.requests[map.current(view)]].asked())
    }

    @Test fun `the map marks the request that was jumped to`() = with(stage) {
        show(Script.shell(), requests(16)); assertTrue(sees("Answer 16"))
        marks("Request 7")
    }

    @Test fun `a closed section above does not shift what the map marks`() = with(stage) {
        val folded = "Before\n\n<details>\n<summary>More</summary>\n\n" + (1..12).joinToString("\n\n") { "Hidden part $it" } + "\n\n</details>\n\nAfter"
        show(Script.shell(), requests(16, folded)); assertTrue(sees("Answer 16"))
        assertTrue("there is a section", view.hasFolds)
        marks("Request 7")
    }

    @Test fun `the oldest turn is reached by its row when its message cannot be loaded`() = with(stage) {
        val whole = requests(12, began = System.currentTimeMillis() - 3 * 86_400_000L)
        val prompt = whole.messages.first().id
        val runs = whole.runs.mapIndexed { at, run -> if (at == 0) run.copy(userMessageId = prompt) else run }
        show(Script.shell(), whole.copy(runs = runs, rows = whole.rows.drop(1), items = whole.items.drop(1), historyCursor = "older", partial = true))
        assertTrue(sees("Answer 12"))
        val oldest = view.lines.first { it.isAsked } as Line.Turn
        assertEquals(prompt, oldest.turn.prompt?.id)
        map.visit(oldest)
        until("the jump") { map.canReturn }
        turn(900)
        assertTrue("${inSight()}", oldest.key in inSight())
        assertFalse(NotHere in toasts)
    }

    @Test fun `the open list of requests survives when most of them go`() = with(stage) {
        show(Script.shell(), requests(16)); assertTrue(sees("Answer 16"))
        map.open(); turn(700)
        assertTrue("${words()}", words().count { it == "Request 16" } >= 2)
        state(requests(3))
        assertEquals(3, view.requests.size)
        assertTrue("${words()}", sees("Request 2")); assertFalse("Request 16" in words())
    }

    @Test fun `the way back leads to a turn that folded meanwhile`() = with(stage) {
        show(Script.shell(), longChat(6)); assertTrue(sees(answerPart(6, 14)))
        repeat(3) { scroll(-1_700f) }
        val read = inSight().mapNotNull { key -> view.indexOf(key)?.let { view.turnOf(view.lines[it])?.id } }.toSet()
        assertTrue("$read", read.isNotEmpty() && "r6" !in read)
        map.visit(view.lines.first { it.isAsked })
        until("the jump") { map.canReturn }
        turn(900)
        map.model.foldAll()
        until("they fold") { view.lines.any { it is Line.Turn && it.turn.id in read } }
        turn(900)
        map.restore(); turn(900)
        assertTrue("$read in ${inSight()}", read.any { "turn:$it" in inSight() })
        assertFalse(map.canReturn)
    }

    @Config(qualifiers = "w700dp-h300dp-land-420dpi")
    @Test fun `a page too low for the request handle has none and keeps the way to the end`() = with(stage) {
        show(Script.shell(), requests(18)); assertTrue(sees("Answer 18"))
        scroll(-900f)
        assertTrue("${words()}", "Jump to latest" in words())
        assertFalse("${words()}", "Jump to request" in words())
    }
}

/** What needs no page. */
class ChatWordsTest {
    private fun read(text: String) = MarkdownStream(MdOptions.Typed).update(text, true)

    @Test fun `only pending replies shown in this chat need receipts`() {
        fun pending(id: String, mode: SendMode? = null) = Outgoing(
            id = "out-$id", environmentId = "mac", threadId = "t", method = "send", payload = JsonObject(emptyMap()),
            message = OutgoingMessage(messageId = id, text = "Same text", mode = mode),
        )
        val state = ThreadState(messages = listOf("earlier", "other", "queued", "latest").map {
            Message(it, "user", "Same text", createdAt = 1, updatedAt = 1)
        })
        val queued = pending("queued", SendMode.Queue)
        val items = listOf(pending("earlier"), pending("new"), queued, pending("latest"))
        assertTrue(state.knownReplies(listOf(queued), online = true).isEmpty())
        assertEquals(setOf("earlier", "latest"), state.knownReplies(items, online = true))
        assertEquals(setOf("earlier", "queued", "latest"), state.knownReplies(items, online = false))
    }

    @Test fun `many short lines fold however few letters they have`() {
        val log = (1..60).joinToString("\n") { "step $it is fine" }
        assertTrue(log.length < 1_000)
        val shown = shortened(read(log))
        assertNotNull(shown)
        assertEquals(18, shown!!.sumOf { block -> block.plainText.lines().size })
        assertNull("little more than fits is shown whole", shortened(read((1..22).joinToString("\n") { "step $it" })))
        assertNull(shortened(read("A short one.\n\nWith two parts.")))
    }

    @Test fun `lines count together over several parts of a message`() {
        val parts = (1..5).joinToString("\n\n") { part -> (1..8).joinToString("\n") { "part $part line $it" } }
        assertTrue(shortened(read(parts))!!.sumOf { it.plainText.lines().size } < 40)
    }

    @Test fun `a bookmark shows plain words and the names of its chips`() {
        val said = excerptOf("## The plan\n\nLook at ${formatReference("file", "abc", "ThreadList.kt")} and **fix** it.")
        assertTrue(said, "ThreadList.kt" in said && "fix it" in said)
        assertFalse(said, listOf("t3-context", "**", "#", "](").any { it in said })
        assertTrue(excerptOf("word ".repeat(400)).length <= 240)
        assertEquals("", excerptOf(" "))
    }

    @Test fun `the line beside an agent never leads to nothing`() {
        assertNull(trunkOf(StepRail(), 20f, 40f, 9f))
        assertEquals("first", Trunk(29f, 40f, 29f), trunkOf(StepRail(below = true), 20f, 40f, 9f))
        assertEquals("last", Trunk(0f, 11f, 11f), trunkOf(StepRail(above = true), 20f, 40f, 9f))
        assertEquals("between", Trunk(0f, 40f, 11f), trunkOf(StepRail(above = true, below = true), 20f, 40f, 9f))
    }
}
