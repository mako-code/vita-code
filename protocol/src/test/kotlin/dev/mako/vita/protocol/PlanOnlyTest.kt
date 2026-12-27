package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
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
}
