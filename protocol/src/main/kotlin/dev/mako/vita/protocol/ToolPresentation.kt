package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

data class T3McpToolPresentation(val displayName: String, val logo: String = "t3-code")

private val ToolNoFields = JsonObject(emptyMap())

private fun toolFields(input: JsonElement?): JsonObject? = if (input is JsonArray) ToolNoFields else input.obj()

/** Some tools take an action. Each call is presented as the single-purpose tool the action stands for. */
private fun actionToolName(tool: String, action: String): String? = when (tool) {
    "preview_act" -> "preview_$action"
    "t3_queue" -> "t3_queue_$action"
    "t3_pending_request" -> "t3_pending_request_$action"
    "t3_thread_transfer" -> when (action) {
        "fork" -> "t3_thread_fork"
        "merge_back" -> "t3_thread_merge_back"
        "status" -> "t3_thread_transfers"
        else -> null
    }
    else -> null
}

/** Pass the call's [input] so a tool that takes an action resolves to that action. */
fun resolveT3McpToolDefinition(toolName: String?, input: JsonElement? = null): T3McpToolDefinition? {
    val name = resolveT3McpToolId(toolName) ?: return null
    val fields = toolFields(input)
    if (name == "pull_request_list") {
        val query = fields?.get("query")?.takeIf { it !is JsonNull } ?: fields?.get("args").obj()?.get("query")
        if (query.toolText() != null) return ToolPullRequestSearch
    }
    if (name == "t3_mcp_server_update" && fields?.get("server") is JsonNull) return ToolMcpServerRemove
    // Without a model to set, the call only asks how the thread is set up.
    if (name == "t3_thread_configure" && fields != null && !fields.sets("modelSelection")) return ToolDefinitions["t3_thread_configuration"]
    val actionTool = fields?.get("action").str()?.let { actionToolName(name, it) }
    return actionTool?.let(ToolDefinitions::get) ?: ToolDefinitions[name]
}

private fun JsonObject.sets(key: String): Boolean = sequenceOf(this, get("args").obj()).any { it?.get(key).let { value -> value != null && value !is JsonNull } }

/** Like the definition's own action, except for tools whose meaning depends on the fields a call sets. */
fun resolveT3McpSummaryAction(toolName: String?, input: JsonElement?): String? {
    val definition = resolveT3McpToolDefinition(toolName, input) ?: return null
    val fields = toolFields(input) ?: return definition.summaryAction
    return when (resolveT3McpToolId(toolName)) {
        "schedule_task" -> if ("scheduledTaskId" in fields) "schedule-update" else "schedule-create"
        else -> definition.summaryAction
    }
}

fun resolveT3McpToolPresentation(toolName: String?, input: JsonElement? = null): T3McpToolPresentation? =
    resolveT3McpToolDefinition(toolName, input)?.let { T3McpToolPresentation(threadWords.toolName(it.tool) ?: it.displayName) }
