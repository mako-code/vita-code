package dev.mako.vita.code.thread

import dev.mako.vita.protocol.BackgroundTask
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A turn begins while something of the one before still runs in the background. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SendBesideBackgroundTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    /** What the list failed with as the next turn began, or null. */
    private fun fails(tasks: List<BackgroundTask>, prompt: String?): String? = with(stage) {
        val script = Script().apply { turn("Measure it"); say("It runs, and I tell you when it is done."); done() }
        show(Script.shell(tasks), script.state())
        assertTrue("${words()}", sees(if (tasks.isEmpty()) "It runs, and I tell you when it is done." else "Measure scrolling"))
        val guard = FeedGuard.of(host.environmentId, host.threadId)
        var restarts = 0
        guard.restart = { restarts++ }
        state(script.apply { turn(prompt) }.state(), wait = 0)
        repeat(120) { frame() }
        val last = guard.javaClass.getDeclaredField("last").apply { isAccessible = true }.get(guard) as Throwable?
        assertEquals("the activity is made anew just once for each failure", last != null, restarts > 0)
        last?.let { "$it" }
    }

    /** All in one, because Compose draws only for the first test of a process. */
    @Test fun `a turn begins beside work in the background`() {
        val task = listOf(BackgroundTask("b", command = "tools/measure.sh pixel --every 5", description = "Measure scrolling"))
        val told = listOf(
            "sent, nothing in the background" to fails(emptyList(), "And now this"),
            "sent beside a background task" to fails(task, "And now this"),
            "the agent wakes by itself beside a background task" to fails(task, null),
        )
        assertEquals(told.joinToString("\n") { "${it.first}: ${it.second}" }, 0, told.count { it.second != null })
    }
}
