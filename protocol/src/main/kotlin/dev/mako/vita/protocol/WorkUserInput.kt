package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement

/** One answered question as its card shows it. */
data class QuestionAnswerEntry(
    val id: String,
    val question: String?,
    val text: String,
    val attachments: List<Attachment> = emptyList(),
)

data class QuestionAnswerHistory(val entries: List<QuestionAnswerEntry>, val preview: String)

fun userInputRequestQuestions(item: TurnItem?): List<Question>? = item?.takeIf { it.type == "user_input_request" }?.questions

fun getQuestionAnswerText(value: JsonElement?, question: Question? = null): String = answerText(value, question, 0)

private fun answerText(value: JsonElement?, question: Question?, depth: Int): String = when {
    depth > 8 -> ""
    value is JsonArray -> value.map { answerText(it, question, depth + 1) }.filter { it.isNotEmpty() }.joinToString(", ")
    value is JsonObject -> answerText(value["answers"], question, depth + 1)
    else -> value.str()?.let { text ->
        // An option with a value of its own was submitted as that value, not as its label.
        question?.options?.find { it.value == text }?.label ?: composerContextProviderTextForDisplay(text)
    }.orEmpty()
}

private const val QuotedText = "\"(?:[^\"\\\\]++|\\\\.)*+\""
private val AttachmentPathSuffix = Regex("($QuotedText)(?: \\(text extracted to: $QuotedText\\))?")

/** Stored files are named by their attachment's id, so typed text that only names the file is kept. */
private fun isStoredAttachmentPath(quoted: String, attachmentId: String): Boolean {
    val path = parseWorkJson(quoted).str() ?: return false
    val fileName = path.substring(path.lastIndexOfAny(charArrayOf('/', '\\')) + 1)
    return fileName == attachmentId || fileName.startsWith("$attachmentId.")
}

private fun isAttachmentPathBlock(lines: List<String>, attachments: List<Attachment>): Boolean =
    lines.size == attachments.size && lines.indices.all { index ->
        val attachment = attachments[index]
        val prefix = "Attached ${attachment.type} ${JsonPrimitive(attachment.name)}: "
        val line = lines[index]
        line.startsWith(prefix) &&
            AttachmentPathSuffix.matchEntire(line.substring(prefix.length))?.let { isStoredAttachmentPath(it.groupValues[1], attachment.id) } == true
    }

/** The server appends the paths of attached files for the agent. They are not the user's words. */
private fun stripAttachmentPathLines(value: JsonElement?, attachments: List<Attachment>): JsonElement? {
    if (attachments.isEmpty()) return value
    if (value is JsonArray) {
        val last = value.lastOrNull().str() ?: return value
        if (!isAttachmentPathBlock(last.split('\n'), attachments)) return value
        return if (value.size == 1) JsonPrimitive("") else JsonArray(value.dropLast(1))
    }
    val lines = value.str()?.split('\n') ?: return value
    if (isAttachmentPathBlock(lines, attachments)) return JsonPrimitive("")
    val start = lines.size - attachments.size
    if (start < 2 || lines[start - 1].isNotEmpty() || !isAttachmentPathBlock(lines.drop(start), attachments)) return value
    return JsonPrimitive(lines.take(start - 1).joinToString("\n"))
}

private fun decodeAttachments(value: JsonElement?): List<Attachment> =
    value.arr().orEmpty().mapNotNull { runCatching { WireJson.decodeFromJsonElement<Attachment>(it) }.getOrNull() }

fun getQuestionAnswerHistory(answer: JsonObject, questions: List<Question>?): QuestionAnswerHistory {
    val questionText = answer["questionTextById"].obj().orEmpty()
    val answers = answer["answers"].obj().orEmpty()
    val files = answer["attachmentsByQuestionId"].obj().orEmpty()
    val entries = (LinkedHashSet(questionText.keys) + answers.keys + files.keys).map { id ->
        val question = questions?.find { it.id == id }
        val attachments = decodeAttachments(files[id])
        val value = stripAttachmentPathLines(answers[id], attachments)
        val noneSelected = question?.multiSelect == true && question.required != true && (value as? JsonArray)?.isEmpty() == true
        QuestionAnswerEntry(
            id,
            questionText[id].str()?.ifEmpty { null } ?: question?.question,
            if (noneSelected) threadWords.noneSelected() else getQuestionAnswerText(value, question),
            attachments,
        )
    }
    val preview = entries.map { it.text }.filter { it.isNotEmpty() }.joinToString(" · ")
        .ifEmpty { entries.flatMap { entry -> entry.attachments.map { it.name } }.joinToString(", ") }
    return QuestionAnswerHistory(entries, preview.collapseWorkSpace().toolTrim())
}

fun getQuestionTextPreview(answer: JsonObject): String =
    answer["questionTextById"].obj().orEmpty().values.mapNotNull { it.str()?.collapseWorkSpace().toolText() }.joinToString(" · ")

private const val EnvelopeClose = "</t3_context>"
private const val MarkerEnvelopePrefix = "\n\n<t3_context version=\"1\">\n<context kind=\""

// A semicolon belongs to the label only as the end of `&lt;`.
private const val MarkerText = "[^\\[\\];\\n]*+"
private val ProviderMarker = Regex("\\[([A-Z][^\\[\\]:;\\n]*): ($MarkerText(?:(?<=&lt);$MarkerText)*); ref=([^\\[\\]$ToolSpace]+)\\]")
private val EscapedEnvelopeTag = Regex("&lt;(?=/?(?:t3_context|context)$WorkWordEnd)", RegexOption.IGNORE_CASE)

/**
 * An answer with a context chip is stored as the agent reads it: a marker followed by the chip's
 * content. This puts back the marker alone. Tags the user typed stay.
 */
fun composerContextProviderTextForDisplay(text: String): String {
    if (MarkerEnvelopePrefix !in text) return text
    val result = StringBuilder()
    var cursor = 0
    for (match in ProviderMarker.findAll(text)) {
        val (kind, label, reference) = match.destructured
        if (match.range.first < cursor || "&lt;" in label.replace(EscapedEnvelopeTag, "")) continue
        val markerEnd = match.range.last + 1
        if (!text.startsWith(MarkerEnvelopePrefix, markerEnd)) continue
        val kindEnd = text.indexOf('"', markerEnd + MarkerEnvelopePrefix.length)
        val id = reference.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")
        if (kindEnd < 0 || !text.startsWith(" id=\"$id\"", kindEnd + 1)) continue
        val close = text.indexOf(EnvelopeClose, kindEnd)
        if (close < 0) break
        result.append(text, cursor, match.range.first).append("[$kind: ${label.replace(EscapedEnvelopeTag, "<")}]")
        cursor = close + EnvelopeClose.length
    }
    return result.append(text, cursor, text.length).toString()
}
