package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The words of a message, and the review comments that were sent with it as records. */
data class ReviewCommentSplit(val text: String, val comments: List<JsonObject>)

private val opening = Regex("<review_comment\\b([^<>]*)>")
private val attribute = Regex("([A-Za-z]+)=\"([^\"]*)\"")
private val fence = Regex("(?m)^(`{3,})([^\\n`]*)\\n([\\s\\S]*?)\\n?^\\1`*[ \\t]*$")
private const val Closing = "</review_comment>"

private fun unescaped(text: String) = text.replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

/** Takes review comments out of a message, so they show as cards. Reads the block older clients wrote, too. */
fun splitReviewComments(source: String, context: JsonObject?): ReviewCommentSplit {
    val records = context?.get("records").arr().orEmpty().mapNotNull { it.obj() }.filter { it["kind"].str() == "review-comment" && it["diff"].str() != null }.associateBy { it["contextId"].str() }
    val comments = ArrayList<JsonObject>()
    val withoutRecords = if (records.isEmpty()) source else replaceReferences(source) { reference ->
        val record = records[reference.id]
        if (record == null) reference.source else "".also { comments += record }
    }
    if (Closing !in withoutRecords) return ReviewCommentSplit(if (comments.isEmpty()) source else withoutRecords.trim(), comments)
    val text = StringBuilder()
    var cursor = 0
    while (true) {
        val open = opening.find(withoutRecords, cursor) ?: break
        val end = withoutRecords.indexOf(Closing, open.range.last)
        val names = attribute.findAll(open.groupValues[1]).associate { it.groupValues[1] to unescaped(it.groupValues[2]) }
        val path = names["filePath"] ?: names["file"] ?: names["path"]
        if (end == -1) break
        if (path == null) {
            text.append(withoutRecords, cursor, open.range.last + 1)
            cursor = open.range.last + 1
            continue
        }
        val body = withoutRecords.substring(open.range.last + 1, end).trim('\n')
        val code = fence.find(body)
        comments += buildJsonObject {
            put("kind", "review-comment")
            put("contextId", "legacy_${comments.size}")
            put("label", pathName(path))
            put("filePath", path)
            names["sectionTitle"]?.let { put("sectionTitle", it) }
            names["rangeLabel"]?.let { put("rangeLabel", it) }
            put("text", (if (code == null) body else body.removeRange(code.range)).trim())
            put("diff", code?.groupValues?.get(3).orEmpty())
            put("fenceLanguage", code?.groupValues?.get(2)?.trim()?.ifEmpty { null } ?: "diff")
        }
        text.append(withoutRecords, cursor, open.range.first)
        cursor = end + Closing.length
    }
    return ReviewCommentSplit(text.append(withoutRecords, cursor, withoutRecords.length).toString().trim(), comments)
}
