package dev.mako.vita.code.thread

import dev.mako.vita.protocol.formatWorkDuration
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
    private fun withStage(font: Float = 1f, check: ThreadStage.() -> Unit) {
        val stage = ThreadStage(font = font)
        try { stage.check() } finally { stage.end() }
    }

    @Test
    fun `the steps can be reached past a long explanation`() = withStage {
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

    @Test
    fun `a completed step keeps its name above a long duration at double text size`() = withStage(font = 2f) {
        val script = Script().apply { turn("Check the draft") }
        val original = script.plan(*Array(125) { "Step $it" to "completed" })
        val elapsed = 1_798_000L
        val plan = original.copy(steps = original.steps.mapIndexed { i, step ->
            if (i == 0) step.copy(text = "Translations", durationMs = elapsed) else step
        })
        script.say("Done")
        script.done()
        val state = script.state()
        show(Script.shell(), state.copy(items = state.items.map { if (it.id == plan.id) plan else it }))
        tap(say(R.string.thread_of_done, 125, 125))
        assertTrue("The count is enough when all steps are done",
            places(many(R.plurals.thread_detail_completed_steps, 125)).isEmpty())
        val name = places("Translations").single()
        val time = places(formatWorkDuration(elapsed)).single()
        assertTrue("The whole name $name fits above $time", name.height > 0 && name.bottom <= time.top && time.height > 0)
        scroll(999_999f, inside = "Translations")
        assertTrue("The whole last step fits", places("Step 124").any { it.height >= name.height })
    }
}
