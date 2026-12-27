package dev.mako.vita.code.thread

import dev.mako.vita.protocol.ThreadState
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TasksBugsTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    @Test
    fun `the steps can be reached past a long explanation`() = with(stage) {
        val plan = Script().plan(*Array(20) { "Step $it" to "running" }).copy(explanation = "First check the result. ".repeat(80))
        show(Script.shell(), ThreadState(items = listOf(plan)))
        // Scroll the sheet on top of the chat.
        over = {}
        host.openTasks()
        turn(900)
        assertTrue("The explanation starts the list", places(plan.explanation!!).any { it.height > 0 })
        scroll(30000f)
        assertTrue("The explanation scrolls away", places(plan.explanation!!).none { it.height > 0 })
        assertTrue("${places("Step 19")}", places("Step 19").any { it.height > 0 && it.bottom <= root.height })
    }
}
