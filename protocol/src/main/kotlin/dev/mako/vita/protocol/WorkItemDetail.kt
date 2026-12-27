package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private const val MaxTextBlockDepth = 4

data class ThreadReadTarget(val environmentId: String, val threadId: String, val title: String?)

private const val V2ThreadLink = "t3-thread://v2/"
private const val HostedThreadLink = "https://app.t3.codes/threads/"

/** The machine a `[title](link)` to [threadId] names, or null. */
private fun linkedEnvironment(link: String, threadId: String): String? {
    val destination = link.substring(link.lastIndexOf("](").let { if (it < 0) 0 else it + 2 })
    val href = if (destination.startsWith('<')) destination.substring(1).substringBefore('>') else destination.removeSuffix(")")
    val hosted = href.startsWith(HostedThreadLink)
    val path = href.removePrefix(if (hosted) HostedThreadLink else V2ThreadLink)
    val slash = path.indexOf('/')
    if (path.length == href.length || slash < 0) return null
    val environment = path.substring(0, slash).let { if (hosted) decodeUriComponent(it) else it }.toolText() ?: return null
    val written = path.substring(slash + 1)
    val decoded = decodeUriComponent(written)
    return environment.takeIf { decoded == threadId || (!hosted && written == threadId) }
}

/** The thread a `t3_thread_read` call opened, so its row can open it too. */
fun threadReadTarget(item: TurnItem?, sourceEnvironmentId: String): ThreadReadTarget? {
    if (item?.type != "dynamic_tool" || resolveT3McpToolId(item.toolName) != "t3_thread_read") return null
    val input = item.input.obj()
    val args = input?.get("args").obj() ?: input
    val returned = compactDynamicToolOutput(item.output, item.toolName)?.takeUnless { it.isError }?.thread
    val threadId = args?.get("threadId").toolText() ?: returned?.threadId ?: return null
    val thread = returned?.takeIf { it.threadId == threadId }
    val linked = thread?.link?.let { linkedEnvironment(it, threadId) }
    val environmentId = args?.get("environmentId").toolText() ?: linked ?: sourceEnvironmentId
    return ThreadReadTarget(environmentId, threadId, thread?.title.takeIf { linked == null || linked == environmentId })
}

/** The server replaced a value too large to send by a summary of it. */
private fun isSummarized(value: JsonElement?): Boolean {
    val fields = value.obj() ?: return false
    return fields["truncated"].let { it.str() == null && it.bool() == true } && fields["summary"].str() != null
}

/** The text of a result made of content blocks, or null when any part of it is something else. */
internal fun textFromBlocks(value: JsonElement?, imageBlocks: List<JsonElement>, depth: Int = 0): String? {
    if (depth > MaxTextBlockDepth) return null
    if (value is JsonArray) {
        val parts = value.map { textFromBlocks(it, imageBlocks, depth + 1) ?: return null }
        return parts.filter { it.isNotEmpty() }.joinToString("\n")
    }
    if (value !is JsonObject) return value.str()
    val type = value["type"].str()
    val text = value["text"].str()
    if (type == "text" && text != null) return text
    val content = value["content"]
    if (type == "content" && content is JsonObject) return textFromBlocks(content, imageBlocks, depth + 1)
    if (type == "image") return if (imageBlocks.any { it === value }) "" else "[image]"
    if (type == "resource_link") value["uri"].str()?.let { return it }
    if (type == "resource") value["resource"].obj()?.let { resource -> (resource["text"].str() ?: resource["uri"].str())?.let { return it } }
    val keys = value.keys.filter { it != "isError" && it != "is_error" && it != "_meta" }
    if ("content" !in keys) return null
    if (keys.size == 1) return textFromBlocks(content, imageBlocks, depth + 1)
    if (keys.size != 2 || "structuredContent" !in keys) return null
    val shown = textFromBlocks(content, imageBlocks, depth + 1)
    val images = content.arr().orEmpty().filter { it.obj()?.get("type").str() == "image" }
    val structured = formatJsonValue(value["structuredContent"])
    if (structured == null || (images.isEmpty() && shown.toolText() != null)) return shown
    val markers = textFromBlocks(JsonArray(images), imageBlocks, depth + 1)
    return if (markers.isNullOrEmpty()) structured else "$structured\n$markers"
}

private val JsonStart = Regex("[\\[{\"0-9ntf-]")
private val BlankLines = Regex("\\n[$ToolSpace]*\\n")
private val LineBreaks = Regex("\\n[$ToolSpace]*")

fun isJsonToolText(text: String): Boolean {
    if (parseWorkJson(text) != null) return true
    val trimmed = text.toolTrim()
    if (JsonStart.matchAt(trimmed, 0) == null) return false
    val documents = trimmed.split(BlankLines)
    if (documents.size > 1 && documents.all { parseWorkJson(it) != null }) return true
    return trimmed.split(LineBreaks).all { (it.startsWith('[') || it.startsWith('{')) && parseWorkJson(it) != null }
}

/** One argument of a call. [inlineJson] marks a plain value to colour as code on its own line. */
data class ToolArgument(val key: String, val text: String, val inlineJson: Boolean)

/** `html`, `typescript`, `json` or null for plain text. */
fun toolArgumentLanguage(argument: ToolArgument, tool: TurnItem? = null): String? {
    if (argument.inlineJson) return "json"
    if (argument.key == "html") return "html"
    val runsCode = isJavaScriptReplTool(tool?.toolName) || (tool?.toolName == "execute" && tool.nativeDriver == "opencode")
    if (argument.key == "code" && runsCode) return "typescript"
    val text = argument.text.toolTrim()
    val candidate = text.startsWith('[') || text.startsWith('{') || '\n' in text
    return if (candidate && isJsonToolText(text)) "json" else null
}

internal val TurnItem.nativeDriver: String? get() = nativeItemRef?.get("driver").str()

/** Indents JSON for reading. Text stays as it is when that would drop a key or change a number. */
private fun prettyJsonText(text: String): String {
    val trimmed = text.toolTrim()
    if (!trimmed.startsWith('[') && !trimmed.startsWith('{')) return text
    val parser = WorkJsonParser(trimmed)
    parser.document()?.let { return if (parser.lossy) text else it.toWorkJson(pretty = true) }
    val documents = ArrayList<JsonElement>()
    for (line in trimmed.split('\n')) {
        if (line.toolText() == null) continue
        val lineParser = WorkJsonParser(line.toolTrim())
        documents += lineParser.document() ?: return text
        if (lineParser.lossy) return text
    }
    return documents.joinToString("\n\n") { it.toWorkJson(pretty = true) }
}

private fun formatJsonValue(value: JsonElement?): String? {
    if (value == null || value is JsonNull) return null
    if ((value is JsonObject && value.isEmpty()) || (value is JsonArray && value.isEmpty())) return null
    if (value.str() != null && value.toolText() == null) return null
    return value.toWorkJson(pretty = true)
}

private fun formatToolValue(
    value: JsonElement?,
    hasImagePreview: Boolean = false,
    previewedImageBlocks: List<JsonElement> = toolOutputImageBlocks(value),
): String? {
    if (value == null || value is JsonNull) return null
    if (hasImagePreview && value is JsonObject) {
        if (value["type"].str() == "image") return null
        // Claude pairs the picture it read with the result blocks it came from.
        if (value["structuredContent"].obj()?.get("type").str() == "image") {
            return formatToolValue(value["content"], true, previewedImageBlocks)
        }
    }
    val text = textFromBlocks(value, previewedImageBlocks) ?: return formatJsonValue(value)
    return if (text.toolText() == null) null else prettyJsonText(text)
}

data class ToolCallLines(val command: String? = null, val args: List<ToolArgument>? = null, val argsText: String? = null)

private fun isInlineValue(key: String, value: JsonElement): Boolean = when (value) {
    is JsonNull -> true
    is JsonPrimitive -> !value.isString
    is JsonArray -> key == "include" && value.all { it.str() != null }
    is JsonObject -> false
}

/** What a call was given: a command's text, named arguments, or one block of text. */
fun toolCallLines(command: String? = null, args: JsonElement? = null): ToolCallLines {
    if (command != null) return ToolCallLines(command = command.toolText())
    if (args !is JsonObject || isSummarized(args)) return ToolCallLines(argsText = formatToolValue(args))
    return ToolCallLines(args = args.map { (key, value) ->
        // An empty string or null can be the point of a call, such as a reset, so it shows.
        val text = value.str()?.takeIf { it.isNotEmpty() } ?: value.toWorkJson(pretty = false)
        ToolArgument(key, text, isInlineValue(key, value))
    }.ifEmpty { null })
}

/** Whether [toolCallLines] would show anything, without writing it all out for every row. */
private fun hasArguments(args: JsonElement?): Boolean =
    if (args is JsonObject && !isSummarized(args)) args.isNotEmpty() else formatToolValue(args) != null

private val LiveStatuses = setOf("idle", "pending", "running", "waiting")

/** A running item keeps one key, so an open row fetches once while it streams and again at its end. */
fun turnItemDetailRevision(item: TurnItem): String = if (item.status in LiveStatuses) "live" else isoMillis(item.updatedAt)

/** Whether the server left out part of the item that an open row needs. */
fun turnItemNeedsDetailFetch(item: TurnItem): Boolean = when (item.type) {
    "reasoning" -> item.textOmitted
    "subagent" -> item.promptOmitted || item.resultOmitted
    "checkpoint" -> item.filesOmitted
    "command_execution" -> item.outputOmitted
    "dynamic_tool" -> item.outputOmitted || isSummarized(item.input)
    "notification" -> item.detailTruncated ||
        (item.detail.toolText() == null && item.runId != null && truncatedCommandNotificationPrefix(item) != null)
    else -> false
}

private const val RawBashResultsEnd = 1_791_417_600_000L // 2026-10-08T00:00:00Z

/** A command's output. Early rows of one provider stored the shell tool's raw envelope, which this unwraps. */
fun commandItemOutput(item: TurnItem): String? {
    val output = item.output.str() ?: return null
    if (item.nativeDriver != "claudeAgent" || (item.startedAt ?: item.updatedAt) >= RawBashResultsEnd) return output
    if (!output.toolTrimStart().startsWith("{\"stdout\"")) return output
    val envelope = parseWorkJson(output).obj() ?: return output
    val stdout = envelope["stdout"].str() ?: return output
    val stderr = envelope["stderr"].str() ?: return output
    if (envelope["interrupted"].let { it.str() != null || it.bool() == null }) return output
    val out = if (stdout.toolText() == null) "" else stdout
    val err = if (stderr.toolText() == null) "" else stderr
    return if (out.isNotEmpty() && err.isNotEmpty() && !out.endsWith("\n")) "$out\n$err" else out + err
}

/** An app call stores the provider's result beside the app. Its pictures get no preview. */
private fun dynamicToolOutputText(item: TurnItem): String? {
    val output = item.output.obj()
    if (output == null || MCP_APP_OUTPUT_KEY !in output || "result" !in output) {
        fileReadOutput(item)?.let { return it.ifEmpty { null } }
        return formatToolValue(item.output, viewedImagePreviewPath(item.viewedImagePath) != null)
    }
    val result = output["result"]
    return formatToolValue(if (result is JsonObject) mcpToolResultOutput(result) else result, false, emptyList())
}

data class FileSearchResult(val fileName: String, val line: Long? = null, val column: Long? = null, val preview: String? = null)

data class FileSearchResultGroup(val fileName: String, val results: List<FileSearchResult>)

fun fileSearchResults(item: TurnItem): List<FileSearchResult> = item.results.orEmpty().mapNotNull { entry ->
    val fields = entry.obj() ?: return@mapNotNull null
    FileSearchResult(fields["fileName"].str() ?: return@mapNotNull null, fields["line"].safeInteger(), fields["column"].safeInteger(), fields["preview"].str())
}

/** Results under one heading per file, in the order the files first appear. */
fun groupFileSearchResults(results: List<FileSearchResult>): List<FileSearchResultGroup> =
    results.groupBy { it.fileName }.map { (fileName, grouped) -> FileSearchResultGroup(fileName, grouped) }

private fun fileSearchResultsText(results: List<FileSearchResult>): String {
    val groups = groupFileSearchResults(results).map { group ->
        listOf(group.fileName) + group.results.mapNotNull { result ->
            val preview = result.preview?.toolTrimEnd().orEmpty()
            if (result.line == null) preview.takeIf { it.toolText() != null }
            else "${result.line}${result.column?.let { ":$it" }.orEmpty()}: $preview".toolTrimEnd()
        }
    }
    // A plain list of files stays one path a line; files with matches get a blank line between them.
    return if (groups.all { it.size == 1 }) groups.joinToString("\n") { it[0] } else groups.joinToString("\n\n") { it.joinToString("\n") }
}

/** Providers record a failed search as a single preview under the folder it searched. */
fun fileSearchFailureText(item: TurnItem): String? {
    if (item.type != "file_search" || item.status != "failed" || item.results?.size != 1) return null
    val result = fileSearchResults(item).singleOrNull()?.takeIf { it.line == null && it.column == null } ?: return null
    val preview = result.preview.toolText() ?: return null
    val error = if (preview.startsWith('{')) parseWorkJson(preview).obj() else null
    return error?.takeIf { it.size == 1 }?.get("message").toolText() ?: preview
}

private fun webSearchResultsText(results: JsonArray): String? = results.mapNotNull { it.obj() }.joinToString("\n\n") { result ->
    val url = result["url"].str().orEmpty()
    val title = result["title"].str()
    listOf(title.toolText() ?: url, if (title.isNullOrEmpty()) null else url, result["snippet"].toolText())
        .filterNot { it.isNullOrEmpty() }.joinToString("\n")
}.ifEmpty { null }

/** The result an open row shows, or null when there is none or the server left it out. */
fun turnItemOutputText(item: TurnItem): String? = when (item.type) {
    "notification" -> item.detail.toolText()
    "command_execution" -> commandItemOutput(item)?.takeIf { it.toolText() != null }
    "dynamic_tool" -> if (item.outputOmitted) null else dynamicToolOutputText(item)
    "file_search" -> fileSearchFailureText(item) ?: fileSearchResults(item).ifEmpty { null }?.let(::fileSearchResultsText)
    "web_search" -> item.results?.let(::webSearchResultsText)
    else -> null
}

/** One picture of a tool's result, which the server serves by its [index]. */
data class ToolOutputImageAsset(val threadId: String, val itemId: String, val index: Int)

fun turnItemOutputImages(item: TurnItem): List<ToolOutputImageAsset> {
    if (item.type != "dynamic_tool" || item.outputOmitted || viewedImagePreviewPath(item.viewedImagePath) != null) return emptyList()
    return toolOutputImageBlocks(item.output).indices.map { ToolOutputImageAsset(item.threadId, item.id, it) }
}

/** Whether opening the row would show more than the row itself. */
fun turnItemHasDetail(item: TurnItem): Boolean = when (item.type) {
    "reasoning" -> item.text.toolText() != null || item.textOmitted
    "command_execution" -> item.input.toolText() != null || item.outputOmitted || item.output.toolText() != null ||
        (item.exitCode != null && item.exitCode != 0)
    "file_change", "checkpoint", "fork", "handoff" -> true
    "file_search" -> !item.results.isNullOrEmpty() || item.pattern.toolText() != null
    "web_search" -> !item.results.isNullOrEmpty() || item.patterns.isNotEmpty()
    "dynamic_tool" -> item.outputOmitted || hasArguments(item.input)
    "approval_request" -> item.prompt.toolText() != null
    "user_input_request" -> item.questions.isNotEmpty()
    "notification" -> item.detail.toolText() != null || turnItemNeedsDetailFetch(item)
    "system_notice" -> item.message.toolText() != null
    "error" -> item.failure.obj()?.get("message").toolText() != null
    "proposed_plan" -> item.markdown.toolText() != null
    "todo_list" -> item.steps.isNotEmpty()
    "subagent" -> item.childThreadId != null || item.promptOmitted || item.resultOmitted
    else -> false
}
