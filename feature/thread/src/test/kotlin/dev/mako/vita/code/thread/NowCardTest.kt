package dev.mako.vita.code.thread

import dev.mako.vita.protocol.BackgroundTask
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What goes on now, on a page without the bar of the app: it stands over the box there too, and Back takes it away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowCardTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    @Test
    fun `the last line leads to all that goes on, and back`() = with(stage) {
        val script = Script().apply {
            turn("Make it smooth"); say("I look for the cause.")
            agent("Rounding of totals", "Runs the tests of the checkout"); agent("Translations", null)
            read("/Users/me/Dev/pocket/ThreadList.kt", "running")
        }
        show(Script.shell(), script.state())
        val line = "Reading ThreadList.kt"
        assertTrue("${words()}", sees(line))
        tap(line, wait = 0); assertTrue("${words()}", sees("Now")); turn(900); shot("now-alone")
        assertTrue("${words()}", sees("Runs the tests of the checkout"))
        goBack(); assertFalse("${words()}", "Now" in words()); assertTrue(line in words())

        // Work that runs on after the turn leads there as well.
        show(Script.shell(listOf(BackgroundTask("b", command = "tools/measure.sh pixel --every 5", description = "Measure scrolling"))), Script().apply { turn("Measure it"); say("It runs."); done() }.state())
        assertTrue("${words()}", sees("Measure scrolling"))
        tap("Measure scrolling"); assertTrue("${words()}", sees("Now"))
    }
}
