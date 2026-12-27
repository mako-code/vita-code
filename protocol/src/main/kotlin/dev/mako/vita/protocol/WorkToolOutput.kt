package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

const val SEND_TO_USER_TOOL_NAME = "send_to_user"
const val SEND_TO_USER_MAX_LENGTH = 4_000
private const val HomeWidgetSetToolName = "t3_widget_set"

/** A script that calls tools reports them as one item with the script's own result. */
private const val CodeModeToolName = "execute"

private const val MaxParsedBytes = 16_384
private const val MaxThreadReadBytes = 128 * 1024
private const val MaxMetadataBytes = 8_192
private const val MaxIdLength = 256
private const val MaxListEntries = 100
private const val MaxContentBlocks = 32
private const val MaxEnvelopeDepth = 4
private const val MaxEnvelopeNodes = 128
private const val TerminalOutputMarker = "\nCommand output:\n"

/** The few facts a row, a summary or a card reads out of a tool's result. */
data class CompactToolOutput(
    val isError: Boolean = false,
    val threadId: String? = null,
    val messageId: String? = null,
    val taskId: String? = null,
    val scheduledTaskId: String? = null,
    /** `rolled_back` or null. */
    val status: String? = null,
    val htmlRender: HtmlRenderReference? = null,
    val mcpApp: McpAppReference? = null,
    val thread: ReadThread? = null,
    val threads: List<CreatedThread>? = null,
    val linkedCount: Long? = null,
    val unlinkedCount: Long? = null,
    val created: Boolean? = null,
    val state: String? = null,
    val guideOutcomes: List<String>? = null,
    val checkReruns: List<Boolean>? = null,
    val sentMessage: String? = null,
    val homeWidgetId: String? = null,
) {
    data class ReadThread(val threadId: String, val title: String? = null, val link: String? = null)
    data class CreatedThread(val threadId: String?, val rolledBack: Boolean)
}

private class ReadBudget(var bytes: Int) {
    var nodes = MaxEnvelopeNodes
    var exceeded = false

    fun exceed(): ResultEnvelope {
        exceeded = true
        return Unread
    }
}

private class ResultEnvelope(val data: JsonObject?, val failed: Boolean)

private val Unread = ResultEnvelope(null, false)

private fun utf8Length(text: String): Int {
    var bytes = 0
    var index = 0
    while (index < text.length) {
        val char = text[index]
        bytes += when {
            char < '\u0080' -> 1
            char < '\u0800' -> 2
            char.isHighSurrogate() && index + 1 < text.length && text[index + 1].isLowSurrogate() -> {
                index++
                4
            }
            else -> 3
        }
        index++
    }
    return bytes
}

/** Unwraps the envelopes providers put around an MCP tool's result, within [budget]. */
private fun readResult(value: JsonElement?, budget: ReadBudget, depth: Int = 0): ResultEnvelope {
    if (depth > MaxEnvelopeDepth || budget.nodes-- <= 0) return budget.exceed()
    when (value) {
        is JsonArray -> {
            if (value.size > MaxContentBlocks) return budget.exceed()
            var data: JsonObject? = null
            var failed = false
            for (block in value) {
                val text = block.obj()?.get("text")
                val result = readResult(if (text is JsonObject) text.present("text") ?: text else text, budget, depth + 1)
                if (data == null) data = result.data
                failed = failed || result.failed
                if (budget.exceeded) break
            }
            return ResultEnvelope(data, failed)
        }
        is JsonObject -> {
            val failed = isTrue(value["isError"]) || isTrue(value["is_error"]) ||
                value["_tag"].str() == "OrchestratorMcpFailure" || value.present("error") != null
            val content = value.present("structuredContent") ?: value.present("content")
                ?: value["output"].str()?.let { terminal ->
                    val marker = terminal.indexOf(TerminalOutputMarker)
                    if (marker < 0) null else JsonPrimitive(terminal.substring(marker + TerminalOutputMarker.length))
                }
                ?: return ResultEnvelope(value, failed)
            val nested = readResult(content, budget, depth + 1)
            return ResultEnvelope(nested.data, failed || nested.failed)
        }
        else -> {
            val text = value.str() ?: return Unread
            if (text.length > budget.bytes) return budget.exceed()
            val bytes = utf8Length(text)
            if (bytes > budget.bytes) return budget.exceed()
            budget.bytes -= bytes
            val first = text.firstOrNull { it != ' ' && it != '\t' && it != '\n' && it != '\r' }
            if (first != '{' && first != '[' && first != '"') return Unread
            return readResult(parseWorkJson(text) ?: return Unread, budget, depth + 1)
        }
    }
}

private fun isTrue(value: JsonElement?): Boolean = value.flag() == true

/** A JSON boolean. [bool] would also accept the text "true". */
private fun JsonElement?.flag(): Boolean? = (this as? JsonPrimitive)?.takeIf { !it.isString }.bool()

private fun boundedId(value: JsonElement?): String? =
    value.str()?.takeIf { it.length <= MaxIdLength && it.toolText() != null }

/** All or nothing: a partial list would make a summary report wrong counts. */
private fun <T : Any> readEntries(value: JsonElement?, read: (JsonObject) -> T?): List<T>? {
    val entries = value.arr()?.takeIf { it.size <= MaxListEntries } ?: return null
    return entries.map { entry -> entry.obj()?.let(read) ?: return null }
}

private val GuideOutcomes = setOf("started", "running", "failed")
private val PullRequestStates = setOf("open", "closed", "merged")

fun compactDynamicToolOutput(value: JsonElement?, toolName: String? = null): CompactToolOutput? {
    val readsThread = resolveT3McpToolId(toolName) == "t3_thread_read"
    // A page of a thread can be larger than any other result before it is unescaped.
    val budget = ReadBudget(if (readsThread) MaxThreadReadBytes else MaxParsedBytes)
    val result = readResult(value, budget)
    var output = CompactToolOutput(isError = result.failed)
    val data = result.data?.takeUnless { budget.exceeded }
    if (data != null) {
        val thread = data["thread"].obj()
        val nestedId = boundedId(thread?.get("threadId"))
        output = output.copy(
            threadId = boundedId(data["threadId"]),
            messageId = boundedId(data["messageId"]),
            taskId = boundedId(data["taskId"]),
            scheduledTaskId = boundedId(data["scheduledTaskId"]),
            status = data["status"].str()?.takeIf { it == "rolled_back" },
            linkedCount = data["linkedCount"].safeInteger(),
            unlinkedCount = data["unlinkedCount"].safeInteger(),
            created = data["created"].flag(),
            state = data["state"].str()?.takeIf { it in PullRequestStates },
            guideOutcomes = readEntries(data["guides"]) { guide -> guide["outcome"].str()?.takeIf { it in GuideOutcomes } },
            checkReruns = readEntries(data["checks"]) { it["rerun"].flag() },
            sentMessage = data["sentMessage"].str()?.takeIf { it.length <= SEND_TO_USER_MAX_LENGTH && it.toolText() != null },
            homeWidgetId = boundedId(data["widget"].obj().let { if (it != null) it["id"] else data["homeWidgetId"] }),
            htmlRender = readHtmlRenderReference(data["htmlRender"]),
            mcpApp = readMcpAppReference(data[MCP_APP_OUTPUT_KEY]),
            thread = nestedId?.let { id ->
                val details = thread?.takeIf { readsThread && !result.failed }
                CompactToolOutput.ReadThread(
                    id,
                    title = details?.get("title").toolText()?.takeIf { it.length <= 1024 },
                    link = details?.get("link").str()?.takeIf { it.length <= 2048 },
                )
            },
        )
        if (data["threads"] is JsonArray) {
            val threads = readEntries(data["threads"]) { entry ->
                CompactToolOutput.CreatedThread(boundedId(entry["threadId"]), entry["status"].str() == "rolled_back")
                    .takeIf { it.threadId != null || it.rolledBack }
            }
            output = if (threads != null) output.copy(threads = threads) else output.copy(threadId = null, status = null)
        }
    }
    if (output.isOversized()) {
        output = output.copy(threads = null, threadId = null, status = null, guideOutcomes = null, checkReruns = null)
        if (output.mcpApp?.csp != null && output.isOversized()) output = output.copy(mcpApp = output.mcpApp?.copy(csp = null))
        if (output.isOversized()) output = output.copy(mcpApp = null)
        if (readsThread && output.thread != null && output.isOversized()) {
            output = output.copy(thread = output.thread?.copy(title = null, link = null))
        }
    }
    return output.takeIf { it != CompactToolOutput() }
}

private fun CompactToolOutput.isOversized(): Boolean = utf8Length(toJson().toWorkJson(pretty = false)) > MaxMetadataBytes

/** The form the server sends, which reads back as the same [CompactToolOutput]. */
internal fun CompactToolOutput.toJson(): JsonObject = buildJsonObject {
    fun text(key: String, value: String?) = value?.let { put(key, it) }
    if (isError) put("isError", true)
    text("threadId", threadId)
    text("messageId", messageId)
    text("taskId", taskId)
    text("scheduledTaskId", scheduledTaskId)
    text("status", status)
    linkedCount?.let { put("linkedCount", it) }
    unlinkedCount?.let { put("unlinkedCount", it) }
    created?.let { put("created", it) }
    text("state", state)
    guideOutcomes?.let { all -> put("guides", buildJsonArray { all.forEach { add(buildJsonObject { put("outcome", it) }) } }) }
    checkReruns?.let { all -> put("checks", buildJsonArray { all.forEach { add(buildJsonObject { put("rerun", it) }) } }) }
    text("sentMessage", sentMessage)
    text("homeWidgetId", homeWidgetId)
    htmlRender?.let { render ->
        put("htmlRender", buildJsonObject {
            put("attachmentId", render.attachmentId)
            put("title", render.title)
            put("height", render.height)
            render.heights?.let { all ->
                put("heights", buildJsonArray { all.forEach { add(JsonArray(listOf(JsonPrimitive(it.width), JsonPrimitive(it.height)))) } })
            }
        })
    }
    mcpApp?.let { put(MCP_APP_OUTPUT_KEY, it.toJson()) }
    thread?.let {
        put("thread", buildJsonObject {
            put("threadId", it.threadId)
            it.title?.let { title -> put("title", title) }
            it.link?.let { link -> put("link", link) }
        })
    }
    threads?.let { all ->
        put("threads", buildJsonArray {
            for (thread in all) add(buildJsonObject {
                thread.threadId?.let { put("threadId", it) }
                if (thread.rolledBack) put("status", "rolled_back")
            })
        })
    }
}

private fun McpAppReference.toJson(): JsonObject = buildJsonObject {
    put("attachmentId", attachmentId)
    put("server", server)
    put("tool", tool)
    put("resourceUri", resourceUri)
    csp?.let { csp ->
        put("csp", buildJsonObject {
            fun domains(key: String, value: List<String>?) = value?.let { put(key, JsonArray(it.map(::JsonPrimitive))) }
            domains("connectDomains", csp.connectDomains)
            domains("resourceDomains", csp.resourceDomains)
            domains("frameDomains", csp.frameDomains)
            domains("baseUriDomains", csp.baseUriDomains)
        })
    }
    permissions?.let { allowed ->
        put("permissions", buildJsonObject {
            val granted = JsonObject(emptyMap())
            if (allowed.camera) put("camera", granted)
            if (allowed.microphone) put("microphone", granted)
            if (allowed.geolocation) put("geolocation", granted)
            if (allowed.clipboardWrite) put("clipboardWrite", granted)
        })
    }
    prefersBorder?.let { put("prefersBorder", it) }
}

private fun compactOutputOf(item: TurnItem, tool: String): CompactToolOutput? {
    if (item.output == null || (item.toolName != CodeModeToolName && resolveT3McpToolId(item.toolName) != tool)) return null
    return compactDynamicToolOutput(item.output)?.takeUnless { it.isError }
}

fun htmlRenderFromToolItem(item: TurnItem): HtmlRenderReference? = compactOutputOf(item, HTML_RENDER_TOOL_NAME)?.htmlRender

/** The text `send_to_user` showed the user, which reads as the agent's own words. */
fun sentMessageFromToolItem(item: TurnItem): String? = compactOutputOf(item, SEND_TO_USER_TOOL_NAME)?.sentMessage

/** The widget `t3_widget_set` saved, shown as a card the user can place. */
fun homeWidgetIdFromToolItem(item: TurnItem): String? = compactOutputOf(item, HomeWidgetSetToolName)?.homeWidgetId

/** Accepts an app only when its server and tool match the item, so a tool cannot pass as another's app. */
fun mcpAppFromToolItem(item: TurnItem): McpAppReference? {
    val toolName = item.toolName ?: return null
    if (item.output == null || ('.' !in toolName && !toolName.startsWith("mcp__"))) return null
    val app = compactDynamicToolOutput(item.output)?.mcpApp ?: return null
    return app.takeIf { toolName == "${it.server}.${it.tool}" || toolName == claudeMcpToolName(it.server, it.tool) }
}

// Failure text

private val FailurePhrases = listOf(
    "file not found", "no files found", "enoent", "no such file", "commandnotfoundexception", "command not found",
    "is not recognized as the name of a cmdlet", "a parameter cannot be found that matches parameter name",
)

private val ExitWithExitCode = Regex("exit(?:ed)? with exit code[$ToolSpace]+[1-9]", RegexOption.IGNORE_CASE)
private val ExitWithCodeLine = Regex(
    "$WorkLineStart[ \\t]*(?:(?:command|process)[ \\t]+)?exit(?:ed)? with code[ \\t]+[1-9][0-9]*\\.?[ \\t]*\\r?$WorkLineEnd",
    RegexOption.IGNORE_CASE,
)
private val ExitCode =
    Regex("exit code(?:[$ToolSpace]*:[$ToolSpace]*|[$ToolSpace]+)[1-9][0-9]*$WorkWordEnd", RegexOption.IGNORE_CASE)

/** One scan that rejects most outputs, since every phrase below holds one of these. */
private fun hintsAtFailure(text: String): Boolean {
    fun at(index: Int, word: String) = text.regionMatches(index, word, 0, word.length, ignoreCase = true)
    for (index in text.indices) {
        val hint = when (text[index]) {
            'e', 'E' -> at(index, "enoent") || at(index, "exit")
            'n', 'N' -> at(index, "no such") || at(index, "no files found") || at(index, "not found") || at(index, "not recognized")
            'c', 'C' -> at(index, "commandnotfound") || at(index, "cannot find path") || at(index, "cannot be found")
            else -> false
        }
        if (hint) return true
    }
    return false
}

/** Some providers report completion even when a command's output describes a failure. */
fun toolOutputIndicatesFailure(text: String): Boolean {
    if (!hintsAtFailure(text)) return false
    fun has(phrase: String) = text.contains(phrase, ignoreCase = true)
    return FailurePhrases.any(::has) ||
        (has("cannot find path") && has("because it does not exist")) ||
        (has("is not recognized") && has("the term '")) ||
        ExitWithExitCode.containsMatchIn(text) || ExitWithCodeLine.containsMatchIn(text) || ExitCode.containsMatchIn(text)
}

private const val FailureScanLength = 32_768

/** Whether a command failed. A reported exit code outranks the text of its output. */
fun commandIndicatesFailure(exitCode: Int?, outputIndicatesFailure: Boolean, output: String?): Boolean {
    if (exitCode != null) return exitCode != 0
    if (outputIndicatesFailure) return true
    val text = output.orEmpty()
    // Exit markers print last, so the end counts as well as the start.
    return toolOutputIndicatesFailure(text.take(FailureScanLength)) ||
        (text.length > FailureScanLength && toolOutputIndicatesFailure(text.takeLast(FailureScanLength)))
}

// Images in a tool's result

data class ToolOutputImage(val mimeType: String, val data: String? = null)

const val MAX_TOOL_OUTPUT_IMAGES = 8
private val InlineImageTypes = setOf("image/gif", "image/jpeg", "image/png", "image/webp")

/** Only pictures without scripts, so an agent's SVG is never shown inline. */
fun readToolOutputImage(block: JsonElement?): ToolOutputImage? {
    val fields = block.obj()?.takeIf { it["type"].str() == "image" } ?: return null
    val source = fields["source"].obj()
    if (source != null && source["type"].str() != "base64") return null
    val mimeType = (if (source == null) fields["mimeType"] else source["media_type"]).str()?.lowercase() ?: return null
    if (mimeType !in InlineImageTypes) return null
    return ToolOutputImage(mimeType, (source ?: fields)["data"].str())
}

fun toolOutputImageBlocks(value: JsonElement?): List<JsonElement> {
    val blocks = value.arr() ?: value.obj()?.get("content").arr() ?: listOfNotNull(value)
    return blocks.asSequence().filter { readToolOutputImage(it) != null }.take(MAX_TOOL_OUTPUT_IMAGES).toList()
}

/** The order is the index the server serves each image under. */
fun toolOutputImages(value: JsonElement?): List<ToolOutputImage> = toolOutputImageBlocks(value).mapNotNull(::readToolOutputImage)

fun mcpToolResultOutput(result: JsonObject): JsonElement? {
    val content = result["content"]
    val structured = result.present("structuredContent")?.takeUnless { (it as? JsonObject)?.isEmpty() ?: (it as? JsonArray)?.isEmpty() ?: false }
        ?: return content?.takeIf { it !is JsonNull }
    if (toolOutputImages(content).isEmpty()) return structured
    return JsonObject(mapOf("content" to (content ?: JsonNull), "structuredContent" to structured))
}
