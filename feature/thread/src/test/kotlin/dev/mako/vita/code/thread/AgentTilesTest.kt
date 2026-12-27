package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.Route
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentTilesTest {
    @Test fun `a completion keeps its identity and opens the right child`() {
        val stage = ThreadStage()
        try {
            val script = Script().apply {
                turn("Check the app before release.")
                say("I’m checking the screens and background tasks.")
                told("Delegated task “Settings and update states” finished", "delegated_task", child = "settings")
                told("Delegated task “Picture recovery and memory” finished", "delegated_task", child = "pictures")
                told("Delegated task “Composer and draft safety” failed", "delegated_task", "failed", "drafts")
                agent("Background and notification reliability", "Checking quiet hours")
            }
            stage.show(Script.shell(), script.state())
            stage.turn(850)
            stage.shot("agents-in-chat")
            assertTrue(stage.words().toString(), stage.sees("Picture recovery and memory"))
            assertTrue(stage.sees("Failed"))
            val button = stage.words().first { it.startsWith("Agents, ") }
            assertTrue(button, "1 of 4 agents working" in button)
            stage.tap(button)
            stage.shot("agents-overview")
            assertTrue(stage.words().toString(), stage.sees("Ended · 3 / 4"))
            stage.tap(stage.words().last { it.startsWith("Picture recovery and memory, ") })
            assertEquals("pictures", (stage.opened.last() as Route.Thread).threadId)
        } finally { stage.end() }
    }

    @Test fun `the composer opens an active or historical view without losing a task`() {
        val stage = ThreadStage()
        try {
            val script = Script().apply {
                turn("Review the app")
                told("Delegated task “Act as the design sub-agent for this task.\n\nPrivate defensive engineering” finished", "delegated_task", child = "settings")
                agent("Release validation", "Comparing builds")
            }
            stage.show(Script.shell(), script.state())
            stage.turn(750)
            stage.shot("agents-role")
            assertTrue(stage.words().toString(), stage.sees("Design agent"))
            stage.tap(stage.words().first { it.startsWith("Agents, ") })
            stage.tap("Active")
            stage.shot("agents-active")
            assertTrue(stage.words().toString(), stage.words().any { it.startsWith("Release validation, ") })
            stage.tap("History")
            stage.shot("agents-history")
            assertTrue(stage.words().toString(), stage.words().any { it.startsWith("Design agent, ") })
            stage.tap("All")
        } finally { stage.end() }
    }

    @Test fun `unfamiliar notifications keep their original wording`() {
        assertEquals("Compiler “A”", agentNoticeTitle("Delegated task “Compiler “A”” finished"))
        assertEquals("New task on Laptop", agentNoticeTitle("New task on Laptop"))
    }
}
