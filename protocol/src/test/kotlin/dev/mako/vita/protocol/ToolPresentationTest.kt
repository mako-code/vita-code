package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ToolPresentationTest {
    private fun json(text: String): JsonElement = WireJson.parseToJsonElement(text)

    @Test
    fun `recognizes every tool across agent prefixes and completion suffixes`() {
        val prefixes = listOf(
            "mcp__t3-code__", "mcp__t3_code__", "mcp__t3code__", "T3-code.", "t3code.", "t3-code-direct.",
            "mcp__t3_code_direct__", "t3_code/", "t3code:", "mcp_t3-code_", "T3 Code ", "t3-code · ",
        )
        for (tool in T3_MCP_TOOL_NAMES) {
            val presentation = resolveT3McpToolPresentation(tool)
            assertNotNull(tool, presentation)
            for (prefix in prefixes) {
                assertEquals("$prefix$tool", presentation, resolveT3McpToolPresentation("$prefix$tool completed"))
            }
            assertNull(tool, resolveT3McpToolPresentation("mcp__another-server__$tool"))
        }
    }

    @Test
    fun `a prefix with underscores of its own resolves to the longest known name`() {
        assertEquals("t3_thread_read", resolveT3McpToolId("t3-code-my_thread_t3_thread_read"))
        assertNull(resolveT3McpToolId("my_thread_t3_thread_read"))
    }

    @Test
    fun `names that are not the server's stay unresolved`() {
        for (name in listOf(null, "", " ", "completed", "Bash", "t3-code", "t3-code.unknown", "mcp____", "x".repeat(5_000))) {
            assertNull(name, resolveT3McpToolDefinition(name))
        }
    }

    @Test
    fun `summarizes a tool by the action each call ran`() {
        fun action(tool: String, input: String) = resolveT3McpSummaryAction(tool, json(input))
        assertEquals("queue-list", action("mcp__t3-code__t3_queue", """{"action":"list"}"""))
        assertEquals("queue-edit", action("t3_queue", """{"action":"edit"}"""))
        assertEquals("queue-edit", action("t3_queue", """{"action":"unheard-of"}"""))
        assertEquals("thread-transfers", action("t3_thread_transfer", """{"action":"status"}"""))
        assertEquals("thread-configuration", action("t3_thread_configure", "{}"))
        assertEquals("thread-configuration", action("t3_thread_configure", """{"modelSelection":null}"""))
        assertEquals("thread-configure", action("t3_thread_configure", """{"args":{"modelSelection":{"provider":"codex","model":"gpt-5"}}}"""))
        assertEquals("schedule-update", action("schedule_task", """{"scheduledTaskId":"task-1"}"""))
        assertEquals("schedule-create", action("schedule_task", """{"title":"x"}"""))
        assertEquals("delegate", action("delegate_task", """{"task":"x"}"""))
        assertEquals("delegate", action("delegate_task", "[1]"))
    }

    @Test
    fun `the input can change what a tool is called`() {
        fun name(tool: String, input: String) = resolveT3McpToolPresentation(tool, json(input))?.displayName
        assertEquals("Search pull requests", name("pull_request_list", """{"query":"is:open"}"""))
        assertEquals("Search pull requests", name("pull_request_list", """{"query":null,"args":{"query":"x"}}"""))
        assertEquals("List pull requests", name("pull_request_list", """{"query":" "}"""))
        assertEquals("Remove an MCP server", name("t3_mcp_server_update", """{"server":null}"""))
        assertEquals("Set up an MCP server", name("t3_mcp_server_update", "{}"))
        assertEquals("Click in the preview browser", name("preview_act", """{"action":"click"}"""))
    }

    @Test
    fun `reads a call as a sentence for its state`() {
        fun sentence(tool: String) = t3ToolSentence(resolveT3McpToolDefinition(tool)!!.labels)!!
        assertEquals("Failed to clone a repository", sentence("T3-code.t3_project_clone").detail("failed"))
        assertEquals("Clicking in the preview browser", sentence("mcp__t3-code__preview_click").detail("other"))
        assertEquals("Opened a pull request", sentence("pull_request_create").detail("completed"))
        assertEquals("Declined to stop watching a pull request", sentence("unwatch_pull_request").detail("declined"))
        assertEquals("Stopped re-running CI", sentence("ci_rerun").detail("stopped"))
        assertEquals("Linked PR #12", sentence("link_pull_request").changeRequest("completed", "PR", "12"))
        assertNull(sentence("link_issue").changeRequest("completed", "PR", "12"))
    }
}
