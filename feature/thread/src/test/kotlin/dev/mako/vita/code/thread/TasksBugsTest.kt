package dev.mako.vita.code.thread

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
        val script = Script().apply { turn("Check the draft") }
        val original = script.plan(*Array(20) { "Step $it" to if (it == 0) "running" else "pending" })
        val plan = original.copy(
            explanation = "First check the result. ".repeat(80),
            steps = original.steps.map { it.copy(id = "reused") },
        )
        show(Script.shell(), script.state().let { it.copy(items = it.items.dropLast(1) + plan) })
        tap(say(R.string.thread_of_done, 0, 20))
        turn(900)
        val explanation = requireNotNull(plan.explanation)
        assertTrue("The explanation starts the list", places(explanation).any { it.height > 0 })
        scroll(30000f, inside = explanation)
        assertTrue("The explanation scrolls away", places(explanation).none { it.height > 0 })
        val dockTop = places(say(R.string.thread_detail_current_step)).maxOf { it.top }
        assertTrue("Last step ${places("Step 19")} above the composer at $dockTop",
            places("Step 19").any { it.height > 0 && it.bottom <= dockTop })
    }
}
