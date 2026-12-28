package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Home reads how far an agent is without carrying its conversation. */
class PlanOnlyTest {
    private val at = "2026-12-22T10:00:00.000Z"
    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!
    private val list = """{"id":"todo","threadId":"t","runId":"r","ordinal":2,"status":"in_progress","updatedAt":"$at","type":"todo_list","steps":[${(1..3).joinToString { """{"id":"s$it","text":"Step $it","status":"${if (it == 1) "completed" else "pending"}"}""" }}]}"""
    private val said = """{"id":"a","threadId":"t","runId":"r","ordinal":3,"status":"in_progress","updatedAt":"$at","type":"assistant_message","text":"A long answer","streaming":true}"""

    @Test
    fun `the list and the runs are kept, and the conversation is let go`() {
        val state = threadStateOf(json("""{"snapshotSequence":5,"projection":{"thread":{"id":"t"},"runs":[{"id":"r","ordinal":1,"status":"running","requestedAt":"$at","startedAt":"$at"}],
            "messages":[{"id":"m","role":"user","text":"Go","createdAt":"$at","updatedAt":"$at"}],"turnItems":[$said,$list],"visibleTurnItems":[{"visibility":"local","sourceThreadId":"t","sourceItemId":"a","item":$said}]}}""")).onlyPlans()
        assertEquals(1 to 3, state.taskList()!!.let { it.done to it.steps.size })
        assertEquals("r", state.activeRun!!.id)
        assertEquals(listOf("todo"), state.items.map { it.id })
        assertTrue(state.rows.isEmpty() && state.messages.isEmpty())
    }

    @Test
    fun `steps stay in plan order even when their ids repeat or are missing`() {
        // A plan replaces the previous list in full. An id is only a hint for drawing its rows.
        for (id in listOf("\"id\":\"same\",", "")) {
            val steps = """[{$id"text":"Build","status":"completed","durationMs":1200},
                {$id"text":"Check","status":"in_progress"},{$id"text":"Build","status":"pending"}]"""
            val item = """{"id":"plan","threadId":"t","runId":"r","ordinal":2,"status":"running","updatedAt":"$at","type":"todo_list","steps":$steps}"""
            val decoded = WireJson.decodeFromString(TurnItem.serializer(), item)
            val state = ThreadState(runs = listOf(Run("r", 1, "running", requestedAt = 1)), items = listOf(decoded))
            val plan = requireNotNull(ThreadPlans.read(state).active)
            assertEquals(listOf("Build", "Check", "Build"), plan.steps.map { it.text })
            assertEquals(1, plan.done)
            assertEquals(1200L, plan.steps.first().durationMs)
            assertEquals("Check", plan.current?.text)
            assertEquals(plan, state.onlyPlans().taskList())
        }
    }

    @Test
    fun `updates are tied to the right turn, replaced in wire order and never resurrected by a rollback`() {
        fun plan(run: String?, number: Long, at: Long, vararg labels: String) = TurnItem(
            "list$number", "todo_list", "t", run, ordinal = number, updatedAt = at, status = "completed",
            steps = labels.mapIndexed { i, label -> PlanStep("s$i", label, "pending") },
        )
        val old = plan("a", 1, 21, "Draft")
        val run = Run("b", 2, "running", requestedAt = 30, startedAt = 31)
        val state = ThreadState(runs = listOf(run), items = listOf(old))
        val first = ThreadPlans.read(state)
        assertNull(first.active)
        val sameInstant = state.copy(items = listOf(old.copy(updatedAt = 31)))
        assertNull("an immediately queued request has no plan yet", ThreadPlans.read(sameInstant).active)
        assertFalse(sameInstant.taskList()!!.belongsTo(run))
        assertTrue(sameInstant.taskList()!!.copy(runId = null).belongsTo(run))
        assertSame(first, ThreadPlans.read(state.copy(items = listOf(old, old.copy(type = "assistant_message", text = "Streaming"))), first))
        assertEquals("Draft", ThreadPlans.read(state.copy(runs = listOf(run.copy(id = "a"))), first).active?.current?.text)
        val more = state.copy(items = listOf(old, plan("a", 2, 32, "Edit")))
        assertEquals("Edit", ThreadPlans.read(more, first).active?.current?.text)
        val later = listOf(old, plan("b", 4, 33, "Check"), plan("b", 3, 33, "Wrong"), plan("c", 5, 37, "Gone"))
        val next = state.copy(runs = listOf(run, Run("c", 3, "rolled_back", requestedAt = 34)), items = later)
        val view = ThreadPlans.read(next, first)
        assertNull(view["c"])
        assertSame(first.latest, view["a"])
        assertSame(view["b"], view.active)
        assertEquals("Check", view.active?.current?.text)
        assertEquals(next.taskList(), view.latest)
        val clear = ThreadPlans.read(next.copy(items = later + plan("b", 6, 39)), view)
        assertNull(clear.latest)
        assertNull(clear["b"])
        assertSame(first.latest, clear["a"])
        val noRun = ThreadPlans.read(state.copy(items = listOf(plan(null, 7, 40, "Review"))))
        assertEquals("Review", noRun.active?.current?.text)
        assertNull(noRun["b"])
    }

    @Test
    fun `a failed or cancelled step is never promoted to the next task`() {
        val steps = listOf("completed", "failed", "cancelled", "pending", "in_progress").map { PlanStep(it, it, it) }
        val list = TaskList("a", steps, null, 1)
        assertEquals(1, list.done)
        assertEquals("in_progress", list.current?.id)
        assertEquals("pending", list.copy(steps = steps.dropLast(1)).current?.id)
        assertNull(list.copy(steps = steps.take(3)).current)
    }
}
