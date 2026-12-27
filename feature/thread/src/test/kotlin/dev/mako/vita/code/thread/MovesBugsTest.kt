package dev.mako.vita.code.thread

import dev.mako.vita.protocol.ThreadHandoff
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovesBugsTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    @Test
    fun `a long move error leaves both buttons in sight`() = with(stage) {
        val move = ThreadHandoff("failed", "move", "other", lastError = "Could not copy the repository. ".repeat(120))
        val shell = Script.shell()
        show(shell.copy(threads = shell.threads.mapValues { it.value.copy(handoff = move) }), Script().state())
        for (label in listOf("Dismiss", "Try again")) {
            assertTrue("$label at ${places(label)}", places(label).any { it.height > 0 && it.top >= 0 && it.bottom <= root.height })
        }
    }
}
