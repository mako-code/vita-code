package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.protocol.ThreadHandoff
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
class ChatDetailsScreenTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    /** All in one, because Compose draws only for the first test of a process. */
    @Test fun `the details of a chat say where things stand`() = with(stage) {
        `requests are found by what was answered, with their own numbers`()
        `the current step stays above a list whose completed steps are folded`()
        `a move shows both computers`()
        `a linked chat says that it can only be read`()
    }

    private fun ThreadStage.`requests are found by what was answered, with their own numbers`() {
        show(Script.shell(), Script().apply { for (i in 1..12) { turn("Request $i"); say(if (i == 7) "The cache was stale." else "Answer $i."); done() } }.state())
        val map = checkNotNull(host.requestMap)
        val view = map.model.view.value
        assertEquals(12, view.requestsMatching(" ").size)
        assertEquals(listOf(6), view.requestsMatching("CACHE stale"))
        assertEquals("every word counts", emptyList<Int>(), view.requestsMatching("cache nowhere"))
        map.open(); turn(900)
        assertTrue("${words()}", sees(say(R.string.thread_detail_filter)))
        assertFalse("all of it is loaded", say(R.string.thread_detail_older_unloaded) in words())
        goBack()
    }

    private fun ThreadStage.`the current step stays above a list whose completed steps are folded`() {
        val script = Script().apply { turn("Fix it"); plan("Find it" to "completed", "Repair it" to "running", "Break it" to "failed", "Tell of it" to "pending") }
        show(Script.shell(), script.state())
        host.openTasks(); turn(900)
        assertTrue("${words()}", sees(say(R.string.thread_detail_current_step)))
        val pane = say(R.string.thread_steps)
        val current = placeInPane(pane, "Repair it")
        val failed = placeInPane(pane, "Break it")
        assertTrue("Current step $current above failed step $failed", current.height > 0 && failed.height > 0 && current.bottom <= failed.top)
        assertFalse("${words()}", "Find it" in words())
        tap(many(R.plurals.thread_detail_completed_steps, 1))
        assertTrue("${words()}", sees("Find it"))
        // Providers can stop a run without sending a final checklist.
        val lastKnown = say(R.string.thread_step_last_progress)
        assertFalse(lastKnown in words())
        script.done(status = "interrupted")
        state(script.state())
        assertTrue("${words()}", sees(lastKnown))
        assertFalse(say(R.string.thread_detail_current_step) in words())
        goBack()
    }

    private fun ThreadStage.`a move shows both computers`() {
        val shell = Script.shell()
        show(shell.copy(threads = shell.threads.mapValues { it.value.copy(handoff = ThreadHandoff("pending", "move", "other", "Attic Mac"), activeRunId = "r1") }), Script().state())
        assertTrue("${words()}", sees(say(R.string.thread_detail_route, "Tower Mac", "Attic Mac")))
        assertTrue("${words()}", sees(say(R.string.thread_detail_move_turn)))
    }

    private fun ThreadStage.`a linked chat says that it can only be read`() {
        show(Script.shell(), Script().state())
        over = { LinkedThreadSheet(LinkedTarget(host.environmentId, "far-mac", "far", "Attic Mac", "Far away"), host.connection) { } }
        turn(500)
        assertTrue("${words()}", sees(say(R.string.thread_detail_read_only)) && sees("Attic Mac"))
    }
}
