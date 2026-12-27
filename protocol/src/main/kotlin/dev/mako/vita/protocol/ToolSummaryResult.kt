package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One call of the server's own tools. [outcome] is `completed`, `failed` or `unfinished`. */
data class T3ToolSummaryCall(val input: JsonElement?, val output: JsonElement?, val outcome: String)

internal class ToolResultData(val data: JsonObject?, val failed: Boolean)

private val ToolResultUnknown = ToolResultData(null, false)
private const val ToolResultMaxDepth = 4

internal fun JsonElement?.toolIsTrue(): Boolean = this == JsonPrimitive(true)
internal fun JsonElement?.toolIsFalse(): Boolean = this == JsonPrimitive(false)

/** Agents wrap a tool's result in content blocks or JSON text, so this looks through both for its fields. */
internal fun readToolResult(value: JsonElement?, depth: Int = 0): ToolResultData {
    if (depth > ToolResultMaxDepth) return ToolResultUnknown
    return when (value) {
        is JsonArray -> readToolBlocks(value, depth)
        is JsonObject -> readToolFields(value, depth)
        else -> readToolResult(value.str()?.let(::parseToolJson) ?: return ToolResultUnknown, depth + 1)
    }
}

/** Only JSON that can hold fields is worth parsing. Most output is plain text. */
private fun parseToolJson(text: String): JsonElement? {
    val first = text.firstOrNull { it != ' ' && it != '\n' && it != '\r' && it != '\t' }
    return if (first == '{' || first == '[' || first == '"') parseWorkJson(text) else null
}

private fun readToolBlocks(blocks: JsonArray, depth: Int): ToolResultData {
    var data: JsonObject? = null
    var failed = false
    for (block in blocks) {
        val fields = block.obj() ?: continue
        val text = fields.present("text") ?: fields["content"].obj()?.get("text")
        val result = readToolResult(text.obj()?.present("text") ?: text, depth + 1)
        if (data == null) data = result.data
        failed = failed || result.failed
    }
    return ToolResultData(data, failed)
}

private fun readToolFields(fields: JsonObject, depth: Int): ToolResultData {
    val tag = fields["_tag"].str()
    val failed = fields["isError"].toolIsTrue() || fields["is_error"].toolIsTrue() ||
        tag != null && (tag.endsWith("Error") || tag.endsWith("Failure")) ||
        fields.present("error") != null
    val content = fields.present("structuredContent") ?: fields["content"] ?: return ToolResultData(fields, failed)
    val result = readToolResult(content, depth + 1)
    return ToolResultData(result.data, failed || result.failed)
}

internal fun readToolInput(value: JsonElement?): JsonObject? {
    val input = readToolResult(value).data
    // Older Cursor entries keep the arguments inside an envelope.
    return if (input?.get("toolName").str() != null) input?.get("args").obj() else input
}

/** Tools can return an error as data even when the agent reports the call as completed. */
fun t3ToolResultIndicatesFailure(output: JsonElement?): Boolean = readToolResult(output).failed

/** What to say instead of "Opened a pull request" when the call reports that something else happened. */
fun t3ToolOutcomeLabel(action: String, call: T3ToolSummaryCall): String? {
    if (action != "create-pr" && action != "merge-pr" && action != "write-pr-guides" && action != "ci-rerun") return null
    val output = readToolResult(call.output).data
    val contradicted = when (action) {
        "create-pr" -> output?.get("created").toolIsFalse()
        "merge-pr" -> toolMergeIsQueued(readToolInput(call.input), output)
        "write-pr-guides" -> output?.get("guides").arr().orEmpty().any { it.obj()?.get("outcome").str() == "failed" }
        else -> output?.get("checks").arr()?.let { checks -> checks.isEmpty() || checks.any { !it.obj()?.get("rerun").toolIsTrue() } } == true
    }
    return if (contradicted) summarizeT3ToolCalls(action, listOf(call)).label else null
}

/** Auto-merge and merge queues leave the pull request open until it lands. */
internal fun toolMergeIsQueued(input: JsonObject?, output: JsonObject?): Boolean {
    val state = output?.get("state") ?: return input?.get("auto").toolIsTrue()
    return state.str() != "merged"
}
