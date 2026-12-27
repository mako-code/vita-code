package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

private const val MaxLines = 2_000
private const val MaxOutputLines = 100_000

/** The part of a file a call read. [startLine] is null for a whole file, which needs no line numbers. */
data class FileReadExcerpt(val path: String, val startLine: Long?, val lines: List<String>, val note: String? = null)

private fun positiveLine(value: JsonElement?): Long? = value.safeInteger()?.takeIf { it > 0 }

/** Null when there are too many lines, or not the number the result promised. */
private fun splitLines(text: String, expected: Double? = null, limit: Int = MaxLines): List<String>? {
    val lines = ArrayList<String>()
    var start = 0
    while (lines.size < limit + 2) {
        val end = text.indexOf('\n', start)
        if (end < 0) {
            lines += text.substring(start)
            break
        }
        lines += text.substring(start, if (end > start && text[end - 1] == '\r') end - 1 else end)
        start = end + 1
    }
    if (lines.last().isEmpty() && lines.size.toDouble() != expected) lines.removeAt(lines.lastIndex)
    return lines.takeIf { it.size <= limit && (expected == null || it.size.toDouble() == expected) }
}

private val ColonLine = Regex(" *([0-9]+): ?([\\s\\S]*)")
private val TabLine = Regex(" *([0-9]+) *\\t([\\s\\S]*)")

private fun Regex.lineNumber(line: String?): Long? = line?.let(::matchEntire)?.groupValues?.get(1)?.toLongOrNull()

/** The lines without their numbers, or null when those do not count up from [startLine]. */
private fun numberedLines(lines: List<String>, prefix: Regex, startLine: Long): List<String>? {
    if (startLine < 1 || !isSafeInteger(startLine + lines.size - 1)) return null
    return lines.mapIndexed { index, line ->
        val match = prefix.matchEntire(line) ?: return null
        if (match.groupValues[1].toLongOrNull() != startLine + index) return null
        match.groupValues[2]
    }
}

private val FileEnvelope = Regex(
    "<file name=\"([^\"\\r\\n]+)\"(?: language=\"[^\"\\r\\n]+\")?[ \\t]*>\\r?\\n<content>\\r?\\n([\\s\\S]*)\\r?\\n</content>\\r?\\n</file>\\r?\\n?",
)
private val RangeHeader = Regex("Read file ($ToolAnyChar+), lines ([0-9]+)-([0-9]+)\\r?\\n")
private val PathHeader = Regex("<path>([^\\r\\n]+)</path>\\r?\\n<content>\\r?\\n")
private val ContentEnd = Regex("(?:\\r?\\n)?</content>(?:\\r?\\n)?\\z")
private val ShowingNote = Regex("(?:^|\\r?\\n)(\\.\\.\\. \\[showing [^\\r\\n]+\\])\\r?\\n?\\z")
private const val Reminder = "<system-reminder>[\\s\\S]*</system-reminder>"
private val EndOfFile = Regex("\\r?\\n\\r?\\n\\(End of file - total ([0-9]+) lines\\)(?:\\r?\\n\\r?\\n($Reminder))?\\r?\\n?\\z")
private val Continuation = Regex(
    "\\r?\\n\\r?\\n(\\[(?:Showing lines ([0-9]+)-[0-9]+ of [0-9]+(?: \\([^)\\r\\n]*\\))?\\.|[0-9]+ more lines in file\\.) Use offset=[0-9]+ to continue\\.\\]|" +
        "\\((?:Output capped at [^)\\r\\n]+\\. )?Showing lines ([0-9]+)-[0-9]+(?: of [0-9]+)?\\. Use offset=[0-9]+ to continue\\.\\)" +
        "(?:\\r?\\n\\r?\\n$Reminder)?)\\r?\\n?\\z",
)

private fun MatchResult.group(index: Int): String? = groups[index]?.value

private val StartKeys = listOf("offset", "startLine", "start_line", "line")
private val LimitKeys = listOf("limit", "endLine", "end_line", "line_count")
private val ColonPathKeys = listOf("Path", "AbsolutePath", "absolute_path")

/** The lines a file read returned, without what the provider wrapped around them. Null for any other result. */
fun fileReadExcerpt(item: TurnItem): FileReadExcerpt? = fileReadExcerpt(item, MaxLines)

/** Opening a structured result can show more lines than its inline preview. */
internal fun fileReadOutput(item: TurnItem): String? {
    val result = item.output.obj() ?: return null
    if ("file" !in result && "FileContent" !in result && "fileSize" !in result && "message" !in result) return null
    if (textFromBlocks(result, emptyList()) != null) return null
    return fileReadExcerpt(item, MaxOutputLines)?.lines?.joinToString("\n")
}

private fun fileReadExcerpt(item: TurnItem, limit: Int): FileReadExcerpt? {
    if (item.type != "dynamic_tool" || item.status != "completed" || item.outputOmitted) return null
    val input = item.input.obj()
    val path = collectToolFilePaths(JsonObject(mapOf("input" to (item.input ?: JsonNull)))).singleOrNull()
    val start = StartKeys.firstNotNullOfOrNull { positiveLine(input?.get(it)) } ?: 1
    val bounded = start > 1 || LimitKeys.any { positiveLine(input?.get(it)) != null }
    val output = item.output.obj()

    val grok = if (output?.get("type").str() == "ReadFile") output?.get("FileContent").obj() else null
    val grokPath = grok?.get("absolute_path").str()?.ifEmpty { null }
    val grokText = grok?.get("raw_output").str()
    if (grokPath != null && grokText != null) {
        val lines = splitLines(grokText, limit = limit) ?: return null
        val first = positiveLine(grok?.get("offset")) ?: start
        if (!isSafeInteger(first + lines.size - 1)) return null
        // The total counts the empty line after a trailing newline.
        val returned = lines.size + if (grokText.endsWith("\n")) 1 else 0
        val total = positiveLine(grok?.get("total_lines"))
        val partial = lines.isNotEmpty() && (first > 1 || if (total == null) bounded else returned < total)
        return FileReadExcerpt(grokPath, first.takeIf { partial }, lines)
    }

    val file = if (output?.get("type").str() == "text") output?.get("file").obj() else null
    val filePath = file?.get("filePath").str()?.ifEmpty { null }
    val content = file?.get("content").str()
    if (filePath != null && content != null) {
        val startLine = positiveLine(file?.get("startLine")) ?: return null
        val lines = splitLines(content, file?.get("numLines").number(), limit) ?: return null
        if (!isSafeInteger(startLine + lines.size - 1)) return null
        val total = positiveLine(file?.get("totalLines"))
        val partial = lines.isNotEmpty() && (startLine > 1 || if (total != null) lines.size < total else bounded)
        return FileReadExcerpt(filePath, startLine.takeIf { partial }, lines)
    }

    val wholeText = output?.get("content").str()
    if (path != null && wholeText != null && output?.get("totalLines").number() != null && output?.get("fileSize").number() != null) {
        return splitLines(wholeText, limit = limit)?.let { FileReadExcerpt(path, null, it) }
    }

    val raw = textFromBlocks(item.output, emptyList())
    FileEnvelope.matchEntire(output?.get("message").str() ?: raw.orEmpty())?.let { envelope ->
        val lines = splitLines(envelope.groupValues[2], limit = limit) ?: return null
        return FileReadExcerpt(path ?: envelope.groupValues[1], start.takeIf { lines.isNotEmpty() && bounded }, lines)
    }
    if (raw == null) return null

    RangeHeader.matchAt(raw, 0)?.let { header ->
        val first = header.groupValues[2].toLongOrNull() ?: return null
        val last = header.groupValues[3].toLongOrNull() ?: return null
        val text = splitLines(raw.substring(header.value.length), (last - first + 1).toDouble()) ?: return null
        val lines = numberedLines(text, ColonLine, first) ?: return null
        return FileReadExcerpt(header.groupValues[1], first.takeIf { lines.isNotEmpty() && (first > 1 || bounded) }, lines)
    }

    PathHeader.matchAt(raw, 0)?.let { header ->
        val closed = ContentEnd.find(raw, header.value.length)
        val body = raw.substring(header.value.length, closed?.range?.first ?: raw.length)
        val note = ShowingNote.find(body)
        val text = splitLines(body.substring(0, note?.range?.first ?: body.length)) ?: return null
        val first = TabLine.lineNumber(text.firstOrNull()) ?: start
        val lines = numberedLines(text, TabLine, first) ?: return null
        val partial = lines.isNotEmpty() && (first > 1 || closed == null || note != null)
        return FileReadExcerpt(path ?: header.groupValues[1], first.takeIf { partial }, lines, note?.group(1))
    }
    return if (path == null) null else plainExcerpt(item, input, raw, path, start, bounded)
}

private fun plainExcerpt(item: TurnItem, input: JsonObject?, raw: String, path: String, start: Long, bounded: Boolean): FileReadExcerpt? {
    val end = EndOfFile.find(raw)
    val continuation = Continuation.find(raw)
    val note = (continuation?.group(1) ?: end?.group(2)?.toolTrim())?.ifEmpty { null }
    val text = splitLines(raw.substring(0, (end ?: continuation)?.range?.first ?: raw.length)) ?: return null
    val openCodeRead = item.nativeDriver == "opencode" && item.toolName == "read" && input?.get("filePath").str() != null
    val prefix = when {
        end != null || continuation?.group(3) != null || openCodeRead || ColonPathKeys.any { input?.get(it).str() != null } -> ColonLine
        item.toolName == "Read" && input?.get("file_path").str() != null -> TabLine
        else -> null
    }
    val first = prefix?.lineNumber(text.firstOrNull()) ?: continuation?.group(2)?.toLongOrNull() ?: start
    val lines = prefix?.let { numberedLines(text, it, first) } ?: text
    val total = end?.group(1)?.toLongOrNull()
    val partial = lines.isNotEmpty() && (first > 1 || continuation != null || if (total != null) lines.size < total else bounded)
    return FileReadExcerpt(path, first.takeIf { partial && isSafeInteger(it + lines.size - 1) }, lines, note)
}
