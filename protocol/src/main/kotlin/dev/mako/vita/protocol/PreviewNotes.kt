package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** An error a page wrote to its console, and how often in a row. */
data class PageError(val message: String, val source: String? = null, val line: Int = 0, val times: Int = 1) {
    /** One line for the agent, as a browser's console has it. */
    val words: String get() = message + (if (source.isNullOrEmpty()) "" else "\n    at $source" + if (line > 0) ":$line" else "") + if (times > 1) "\n    ($times times)" else ""
}

/** A page that fails in a loop says the same thing without an end, so the same error is counted and only the last ones are kept. */
fun List<PageError>.with(message: String, source: String?, line: Int): List<PageError> {
    val next = PageError(message.trim().cut(ErrorMax).ifEmpty { return this }, source?.trim()?.cut(ErrorMax)?.ifEmpty { null }, line)
    val at = indexOfFirst { it.copy(times = 1) == next }
    if (at >= 0) return toMutableList().also { it[at] = it[at].copy(times = it[at].times + 1) }
    return (this + next).takeLast(ErrorsMax)
}

private const val ErrorMax = 1_000
private const val ErrorsMax = 30

/** What a page's console said, for the agent. T3 has no kind of its own for it, and reads this as it reads the output of a terminal. */
fun consoleRecord(contextId: String, pageUrl: String, errors: List<PageError>): JsonObject {
    val text = ("$pageUrl\n\n" + errors.joinToString("\n") { it.words }).cut(TerminalContextMax)
    return record("terminal", contextId, "Browser console · ${errors.size} ${if (errors.size == 1) "error" else "errors"}") {
        put("terminalId", "browser-console")
        put("terminalLabel", "Browser console")
        put("lineStart", 1)
        put("lineEnd", text.count { it == '\n' } + 1)
        put("text", text)
    }
}

/** Where something is on a page, as shares of what can be seen of it. */
data class PageRect(val left: Float, val top: Float, val right: Float, val bottom: Float)

/** Something on a page that somebody pointed at. */
data class PickedElement(
    val tagName: String, val selector: String?, val html: String, val styles: String, val text: String, val pageTitle: String?,
    val component: String?, val file: String?, val line: Int?, val column: Int?, val rect: PageRect,
) {
    /** A name somebody recognizes it by: its words, or else what it is. */
    val label: String get() = text.ifEmpty { "<$tagName>" }
}

/** Reads what the page says of one of its elements. The page is not trusted, so what makes no sense is nothing, and nothing is longer than T3 takes. */
fun pickedElement(answer: String?): PickedElement? {
    val json = runCatching { WireJson.parseToJsonElement(answer ?: return null) }.getOrNull().obj() ?: return null
    val tag = json["tag"].str()?.trim()?.cut(255)?.ifEmpty { null } ?: return null
    val at = json["rect"].obj() ?: return null
    fun side(name: String) = (at[name] as? JsonPrimitive)?.content?.toFloatOrNull()?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val rect = PageRect(side("left") ?: return null, side("top") ?: return null, side("right") ?: return null, side("bottom") ?: return null)
    if (rect.right <= rect.left || rect.bottom <= rect.top) return null
    fun words(name: String, most: Int) = json[name].str()?.trim()?.cut(most)?.ifEmpty { null }
    fun count(name: String) = json[name].long()?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
    return PickedElement(
        tag, words("selector", 2_048), words("html", 8_000).orEmpty(), words("styles", 8_000).orEmpty(), words("text", 80).orEmpty().replace(Regex("\\s+"), " "),
        words("title", 2_048), words("component", 2_048), words("file", 2_048), count("line"), count("column"), rect,
    )
}

/**
 * A page that somebody showed the agent, in the form of T3's own annotations: where it is, what they pointed at,
 * how many marks they drew and the picture those are on ([screenshotId] is the id of its record).
 */
fun annotationRecord(contextId: String, pageUrl: String, pageTitle: String?, element: PickedElement?, strokes: Int, screenshotId: String?): JsonObject {
    val address = pageUrl.cut(2_048)
    val title = pageTitle?.trim()?.cut(2_048)?.ifEmpty { null }
    val about = listOfNotNull(element?.let { "${it.selector ?: it.tagName}" }, if (strokes > 0) "$strokes drawn ${if (strokes == 1) "mark" else "marks"} on the screenshot" else null)
    return record("preview-annotation", contextId, element?.label ?: title ?: hostOf(address).ifEmpty { "Page" }) {
        put("annotationId", contextId)
        put("pageUrl", address)
        put("pageTitle", title)
        put("comment", "")
        put("targetSummary", about.joinToString(", ").cut(2_048))
        put("styleChanges", JsonArray(emptyList()))
        if (element != null) putJsonArray("elements") { addJsonObject { details(element, address, title) } }
        if (strokes > 0) put("strokeCount", strokes)
        if (screenshotId != null) put("screenshotContextId", screenshotId)
    }
}

private fun JsonObjectBuilder.details(element: PickedElement, address: String, title: String?) {
    put("pageUrl", address)
    put("pageTitle", title)
    put("tagName", element.tagName)
    put("selector", element.selector)
    put("htmlPreview", element.html)
    put("componentName", element.component)
    if (element.file == null) put("source", JsonNull) else putJsonObject("source") {
        put("functionName", element.component)
        put("fileName", element.file)
        put("lineNumber", element.line)
        put("columnNumber", element.column)
    }
    put("styles", element.styles)
}

/** Without half a letter at its end. */
private fun String.cut(most: Int): String = if (length <= most) this else take(letterEnd(this, most))
