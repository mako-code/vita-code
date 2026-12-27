package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolSummaryTest {
    private fun json(text: String): JsonElement = WireJson.parseToJsonElement(text)
    private fun completed(input: String, output: String? = null) = T3ToolSummaryCall(json(input), output?.let(::json), "completed")
    private fun label(action: String, vararg calls: T3ToolSummaryCall) = summarizeT3ToolCalls(action, calls.toList()).label

    @Test
    fun `leaves out failed and unfinished sends even if the agent reports them completed`() {
        val calls = listOf(
            completed("""{"threadId":"success"}""", """{"messageId":"ok","threadId":"success"}"""),
            completed("""{"threadId":"failed"}""", """{"isError":true,"structuredContent":{"threadId":"failed"}}"""),
            completed("""{"threadId":"failed"}""", """[{"type":"text","text":"{\"_tag\":\"OrchestratorMcpFailure\"}"}]"""),
            T3ToolSummaryCall(json("""{"threadId":"cancelled"}"""), null, "unfinished"),
        )
        assertEquals(T3ToolCallsSummary("Sent 1 message to 1 thread", 2), summarizeT3ToolCalls("thread-send", calls))
        assertEquals(T3ToolCallsSummary("Tried to send 1 message to 1 thread", 1), summarizeT3ToolCalls("thread-send", listOf(calls[1])))
    }

    @Test
    fun `a child that failed or timed out is not a failed call`() {
        val child = """{"taskId":"task-1","status":"failed","summary":"command not found"}"""
        assertEquals(
            T3ToolCallsSummary("Delegated 1 task", 0),
            summarizeT3ToolCalls("delegate", listOf(completed("{}", child), completed("{}", child))),
        )
        assertEquals("Checked task status 4 times", label("task-status", *Array(4) { completed("""{"taskId":"task-1"}""", child) }))
        assertEquals("Waited on 1 thread", label("thread-wait", completed("""{"threadId":"t"}""", """{"threadId":"t","timedOut":true}""")))
    }

    @Test
    fun `says what happened when it is not what the tool is named for`() {
        fun outcome(action: String, input: String, output: String? = null) = t3ToolOutcomeLabel(action, completed(input, output))
        assertEquals("Found 1 open pull request", outcome("create-pr", "{}", """{"created":false}"""))
        assertNull(outcome("create-pr", "{}", """{"created":true}"""))
        assertEquals("Queued 1 pull request to merge", outcome("merge-pr", """{"auto":true}"""))
        assertNull(outcome("merge-pr", """{"auto":true}""", """{"state":"merged"}"""))
        assertEquals("Found no failed checks to re-run", outcome("ci-rerun", "{}", """{"checks":[]}"""))
        assertEquals("Started 1 review guide, 1 failed", outcome("write-pr-guides", "{}", """{"guides":[{"outcome":"failed"},{}]}"""))
        assertNull(outcome("thread-send", "{}", """{"created":false}"""))
    }

    @Test
    fun `every tool has wording of its own`() {
        for (tool in T3_MCP_TOOL_NAMES) {
            val action = resolveT3McpSummaryAction(tool, null)!!
            assertFalse(action, label(action, completed("{}")).startsWith("Used 1 tool"))
        }
    }

    @Test
    fun `finds an error only in real JSON`() {
        assertTrue(t3ToolResultIndicatesFailure(JsonPrimitive("""{"isError":true}""")))
        for (text in listOf("", "error", "{\"isError\":true", "{'isError': True}", "[".repeat(100_000))) {
            assertFalse(t3ToolResultIndicatesFailure(JsonPrimitive(text)))
        }
        assertFalse(t3ToolResultIndicatesFailure(json("""{"isError":"true","error":null}""")))
    }
}
