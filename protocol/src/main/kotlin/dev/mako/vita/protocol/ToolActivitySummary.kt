package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** The call's own description, unless it is blank. */
fun commandDescription(input: JsonElement?): String? =
    input.obj()?.get("description").str()?.takeIf { it.toolText() != null }

/**
 * Applies a later update of a call to an earlier one. A null field clears that field. An empty
 * rawInput keeps the previous one, because later updates often resend an empty object.
 */
fun mergeToolActivityData(previous: JsonElement?, next: JsonElement?): JsonObject? {
    val before = previous.obj()
    val after = next.obj() ?: return before
    val merged = (before.orEmpty() + after).filterValues { it !is JsonNull }.toMutableMap()
    if (before != null && after["rawInput"] !is JsonNull) {
        val rawInput = after["rawInput"].obj()?.takeIf { it.isNotEmpty() } ?: before["rawInput"].obj()
        if (rawInput.isNullOrEmpty()) merged -= "rawInput" else merged["rawInput"] = rawInput
    }
    return JsonObject(merged)
}

data class ToolActivityPresentation(val summary: String, val detail: String? = null)

fun deriveToolActivityPresentation(
    itemType: String? = null,
    title: String? = null,
    detail: String? = null,
    data: JsonElement? = null,
    fallbackSummary: String? = null,
): ToolActivityPresentation {
    val shownTitle = title.toolText()
    val fields = data.obj()
    return when (classifyToolActivity(itemType = itemType, data = fields)) {
        "command" -> ToolActivityPresentation(threadWords.ranCommand(), toolCommand(fields, shownTitle))
        "read" -> ToolActivityPresentation(formatReadToolLabel(collectToolFilePaths(fields).firstOrNull().orEmpty()))
        "file_change" -> ToolActivityPresentation(threadWords.changedFiles(), collectToolFilePaths(fields).firstOrNull())
        "search" -> ToolActivityPresentation(formatSearchToolLabel(fields) ?: threadWords.searchedFiles())
        else -> {
            val fallback = fallbackSummary.toolText() ?: threadWords.tool()
            val shownDetail = detail.toolText()?.let(::withoutExitCode)
                ?.takeUnless { sameToolText(it, shownTitle) || sameToolText(it, fallback) }
            ToolActivityPresentation(shownTitle ?: fallback, shownDetail)
        }
    }
}

private val ToolQuotedCommand = Regex("`([^`]+)`")

private fun toolCommand(fields: JsonObject?, title: String?): String? {
    val item = fields?.get("item").obj()
    val rawInput = fields?.get("rawInput").obj()
    return commandText(item?.get("command"))
        ?: commandText(item?.get("input").obj()?.get("command"))
        ?: commandText(item?.get("result").obj()?.get("command"))
        ?: commandText(fields?.get("command"))
        ?: commandText(rawInput?.get("command"))
        ?: rawInput?.get("executable").toolText()?.let { listOfNotNull(it, commandText(rawInput?.get("args"))).joinToString(" ") }
        ?: title?.let(ToolQuotedCommand::find)?.groupValues?.get(1).toolText()
}

private fun commandText(value: JsonElement?): String? =
    if (value is JsonArray) value.mapNotNull { it.toolText() }.joinToString(" ").ifEmpty { null } else value.toolText()

private const val ToolExitCodeStart = "<exited with exit code "

private fun withoutExitCode(text: String): String? {
    val start = text.lastIndexOf(ToolExitCodeStart, ignoreCase = true)
    val code = if (start < 0 || !text.endsWith('>')) "" else text.substring(start + ToolExitCodeStart.length, text.length - 1)
    val ends = code.isNotEmpty() && code.all { it in '0'..'9' }
    return (if (ends) text.substring(0, start) else text).toolText()
}

private val ToolSpaces = Regex("[$ToolSpace]+")

private fun comparableToolText(text: String?): String? =
    text.toolText()?.replace(ToolSpaces, " ")?.toolWithoutLastWord("completed", "complete", "started")?.lowercase()

private fun sameToolText(left: String?, right: String?): Boolean =
    comparableToolText(left).let { it != null && it == comparableToolText(right) }
