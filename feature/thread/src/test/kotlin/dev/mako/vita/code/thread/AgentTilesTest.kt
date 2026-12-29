package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Lineage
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
            assertTrue(stage.words().toString(), stage.sees("Active 1 · History 3"))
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

    @Test fun `a newer child completion updates the composer and the message together`() {
        val stage = ThreadStage()
        try {
            val script = Script().apply {
                turn("Review the app")
                agent("Keyboard checks", "Testing search")
            }.state()
            val task = script.subagents.single().copy(origin = "provider_native")
            val parent = Script.shell()
            val id = requireNotNull(task.childThreadId)
            val child = parent.threads.getValue("t").copy(
                id = id, title = "Keyboard checks", lineage = Lineage("t", "subagent"), creationSource = "provider",
                status = "running", updatedAt = requireNotNull(task.startedAt), activeRunId = null, latestRunId = null,
            )
            stage.show(parent.copy(threads = parent.threads + (id to child)), script.copy(subagents = listOf(task)))
            fun tally() = stage.words().first { it.startsWith("Agents, ") }
            assertTrue(stage.words().toString(), "1 of 1 agent working" in tally())
            assertTrue(stage.words().toString(), stage.sees("Testing search"))
            val active = stage.told("Keyboard checks · Testing search").first
            assertEquals(active.toString(), 1, active.count { "Keyboard checks" in it })
            assertEquals(active.toString(), 1, active.count { "Testing search" in it })
            stage.tap(tally())
            stage.tap("History")
            assertTrue(stage.words().toString(), stage.sees("Active 1 · History 0"))
            assertTrue(stage.sees("No agents have finished yet."))
            val empty = stage.words()
            assertFalse(empty.toString(), "Search agents" in empty)
            stage.set(parent.copy(threads = parent.threads + (id to child.copy(status = "completed", updatedAt = child.updatedAt + 1))))
            stage.turn(850)
            assertTrue(stage.words().toString(), stage.sees("1 agent finished"))
            assertTrue(stage.words().toString(), stage.words().any { it.startsWith("Keyboard checks, ") && "Completed" in it })
            stage.goBack()
            assertFalse(stage.words().toString(), "working" in tally())
            assertTrue(stage.words().toString(), stage.sees("Completed"))
            val done = stage.told("Keyboard checks finished").first
            assertEquals(done.toString(), 1, done.count { "Keyboard checks" in it })
            val completed = stage.words()
            assertFalse(completed.toString(), completed.any { "Testing search" in it })
        } finally { stage.end() }
    }

    @Test fun `a parked worker stays visible until it wakes or ends`() {
        val stage = ThreadStage()
        try {
            val script = Script().apply {
                turn("Stay ready")
                agent("Screenshots", null, "idle")
            }.state()
            val idle = script.subagents.single().copy(
                parked = true, completedAt = null, origin = "provider_native", progress = "Previous job",
            )
            val parent = Script.shell()
            val id = requireNotNull(idle.childThreadId)
            val child = parent.threads.getValue("t").copy(
                id = id, title = "Screenshots", lineage = Lineage("t", "subagent"), creationSource = "provider",
                status = "idle", updatedAt = requireNotNull(idle.startedAt), activeRunId = null, latestRunId = null,
            )
            stage.show(parent.copy(threads = parent.threads + (id to child)), script.copy(subagents = listOf(idle)))
            fun tally() = stage.words().single { it.startsWith("Agents, ") }
            assertEquals("Agents, Waiting · 1", tally())
            val description = stage.told("Screenshots is waiting").first
            assertEquals(listOf(timeLabel(requireNotNull(idle.startedAt), clockOnly = true), "Screenshots is waiting"), description)
            stage.tap(tally())
            stage.tap("Active")
            val active = stage.words()
            assertTrue(active.toString(), "Active 1 · History 0" in active)
            assertTrue(active.toString(), active.any { it.startsWith("Screenshots, Waiting") })
            assertFalse(active.toString(), "Hold one for more" in active)
            assertFalse(active.toString(), active.any { "Previous job" in it })
            stage.state(script.copy(subagents = listOf(idle.copy(parked = false, status = "running"))))
            assertEquals("Agents, 1 of 1 agent working", tally())
            stage.state(script.copy(subagents = listOf(idle.copy(parked = false, status = "completed", completedAt = child.updatedAt + 500))))
            assertEquals("Agents, 1 in history", tally())
            assertTrue(stage.words().toString(), stage.sees("Nothing is running."))
            stage.tap("History")
            assertTrue(stage.words().toString(), stage.words().any { it.startsWith("Screenshots, Completed") })
        } finally { stage.end() }
    }

    @Test fun `unfamiliar notifications keep their original wording`() {
        assertEquals("Compiler “A”", agentNoticeTitle("Delegated task “Compiler “A”” finished"))
        assertEquals("New task on Laptop", agentNoticeTitle("New task on Laptop"))
    }
}
