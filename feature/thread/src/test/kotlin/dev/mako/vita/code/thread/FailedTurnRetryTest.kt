package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.protocol.TurnItem
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FailedTurnRetryTest {
    private val stage = ThreadStage()
    @After fun close() = stage.end()

    private fun summary() = Script().apply {
        turn("How long did the tests take?")
        say("Two minutes.")
        done()
        turn("/compact")
        summedUp(148_000, null, "failed")
        done(status = "failed")
    }.state()

    private fun ThreadStage.retry(expected: String) {
        assertTrue(sees("Try again"))
        tap("Try again")
        fun sent() = graph.outbox.entries.value
            .filter { it.environmentId == host.environmentId && it.threadId == host.threadId }
            .mapNotNull { it.message?.text }
        assertTrue(waitFor { sent().isNotEmpty() })
        assertEquals(listOf(expected), sent())
    }

    @Test fun `a failed summary can be retried even though its prompt is hidden`() = with(stage) {
        show(Script.shell(), summary())
        assertTrue(sees("The summary failed"))
        assertFalse("Summary requested" in words())
        assertTrue(sees("Try again with another model"))
        tap("Try again with another model")
        assertTrue(say(R.string.thread_no_other_model) in toasts)
        retry("/compact")
    }

    @Test fun `a failed message retries the original words`() = with(stage) {
        val text = "Explain the test failure."
        show(Script.shell(), Script().apply {
            turn(text)
            done(status = "failed")
        }.state())
        assertTrue(sees(text))
        retry(text)
    }

    @Test fun `an automatic summary offers no retry for its hidden command`() = with(stage) {
        val chat = summary()
        fun automatic(item: TurnItem) = if (item.text == "/compact") item.copy(idleCompaction = "onReturn") else item
        show(Script.shell(), chat.copy(items = chat.items.map(::automatic), rows = chat.rows.map { it.copy(item = automatic(it.item)) }))
        assertTrue(sees("The summary failed"))
        assertFalse("Try again" in words())
        assertFalse("Try again with another model" in words())
    }
}
