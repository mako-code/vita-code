package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TimelineRow
import dev.mako.vita.protocol.TurnItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What is old when somebody opens a chat or comes back to it is not felt. What comes after that is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReturnedChatTest {
    private val stage = ThreadStage()
    private val felt = ArrayList<Feel>()
    private val began = System.currentTimeMillis() - 60_000

    @Before fun listen() { Haptics.listener = { feel, _ -> felt += feel } }
    @After fun close() { Haptics.listener = null; stage.end() }

    /** One turn that says [text], or has said it. */
    private fun chat(text: String?, over: Boolean = false) = Script(began).apply { turn("Go on"); if (text != null) say(text, streaming = !over); if (over) done() }

    // Observe the active conversation. Constructing another model here opens
    // a cached preview, which stays offline until that model starts syncing.
    private fun ThreadStage.view() = checkNotNull(host.requestMap).model.view.value
    private fun ThreadStage.until(what: String, ready: (FeedView) -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!ready(view()) && System.currentTimeMillis() < end) turn(30)
        assertTrue("$what (loaded=${view().loaded}, working=${view().working}, lines=${view().lines.size}, visible=${words().take(6)})", ready(view()))
        turn(100)
    }

    @Test fun `work that ended while the app was away is not felt, and the next is`() = with(stage) {
        show(Script.shell(), chat("It begins").state())
        until("the work") { it.live && it.working }
        val preview = FeedModel(host).view.value
        assertTrue("cached words can be shown without replaying activity", preview.loaded && !preview.live && preview.late)
        leave()
        state(chat("It begins").state().copy(live = false), wait = 0)
        comeBack()
        turn(600)
        felt.clear()
        val over = chat("It begins and it is over now.", over = true)
        // What was missed comes first, and then the word that this was all.
        state(over.state().copy(live = false))
        state(over.state())
        until("its end") { it.live && !it.working }
        turn(1_000)
        assertEquals("nothing of it has just happened", emptyList<Feel>(), felt)

        until("that it is back is over") { !it.late }
        over.turn("And now?")
        state(over.state())
        until("the next turn") { it.working }
        over.say("Now this is new.")
        over.done()
        state(over.state())
        until("the next end") { !it.working }
        turn(1_200)
        assertTrue("$felt", Feel.Word in felt && Feel.Arrive in felt)
    }

    @Test fun `a saved chat that turns out to be over is not felt`() = with(stage) {
        show(Script.shell(), chat("It begins").state().copy(live = false))
        until("the saved work") { it.working }
        felt.clear()
        state(chat("It begins and it is over now.", over = true).state())
        until("its end") { it.live && !it.working }
        turn(1_000)
        assertEquals(emptyList<Feel>(), felt)
    }

    @Test fun `an answer that is half written when the chat becomes live is felt from there on`() = with(stage) {
        show(Script.shell(), chat(null).state().copy(live = false))
        until("the saved lines") { it.loaded }
        felt.clear()
        val half = "This was written before. ".repeat(12)
        state(chat(half).state())
        until("the half") { it.live && it.reply?.text?.trimEnd() == half.trimEnd() }
        turn(1_000)
        assertEquals("what was there", emptyList<Feel>(), felt)
        state(chat(half + "These words are new. ").state())
        turn(900)
        assertTrue("$felt", Feel.Word in felt)
    }

    /** With a message for the running turn that the agent has not read yet. It stands below everything. */
    private fun ThreadState.steered(): ThreadState {
        val words = "And keep it short."
        val item = TurnItem("steer", "user_message", "t", "r1", ordinal = 99, status = "pending", startedAt = began + 9_000, updatedAt = began + 9_000).copy(messageId = "msteer", text = words, createdBy = "user", inputIntent = "steer")
        return copy(
            items = items + item, rows = rows + TimelineRow(rows.size.toLong(), "local", "t", item.id, item),
            messages = messages + Message("msteer", "user", words, "r1", createdAt = began + 9_000, updatedAt = began + 9_000),
        )
    }

    @Test fun `a message sent into the turn does not take the answer's place`() = with(stage) {
        show(Script.shell(), chat("The first words. ").state())
        until("the answer") { it.streamingId != null }
        val id = view().streamingId
        assertNotNull(id)
        state(chat("The first words. ").state().steered())
        until("the message below it") { view -> view.lines.any { it.key == "msteer" } }
        assertEquals(id, view().streamingId)
        turn(700)
        felt.clear()
        state(chat("The first words. And some more of them. ").state().steered())
        turn(900)
        assertTrue("it goes on being felt: $felt", Feel.Word in felt)
        // Its last word has no space behind it, and waits for the end.
        felt.clear()
        val whole = chat("The first words. And some more of them. Over").state()
        state(whole.steered()); turn(300)
        felt.clear()
        state(whole.copy(items = whole.items.map { it.copy(streaming = false) }, rows = whole.rows.map { row -> row.copy(item = row.item.copy(streaming = false)) }).steered())
        turn(900)
        assertEquals("the last word: $felt", 1, felt.count { it == Feel.Word })
        assertEquals(id, view().reply?.id)
        assertEquals(null, view().streamingId)
    }
}
