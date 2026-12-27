package dev.mako.vita.protocol

// The JVM and Android disagree with JavaScript, and with each other, on `\s`, `\w`, `\d`, `\b`, `.`,
// `^` and `$`. Patterns ported from the server's own rules therefore spell these out.

/** What `\w` matches in JavaScript, for use inside a character class. */
internal const val WorkWord = "A-Za-z0-9_"

private const val LineEnds = """\n\r\u2028\u2029"""

/** `^` and `$` with JavaScript's multiline flag. */
internal const val WorkLineStart = "(?<![^$LineEnds])"
internal const val WorkLineEnd = "(?![^$LineEnds])"

/** `\b` after a word character. */
internal const val WorkWordEnd = "(?![$WorkWord])"

private val WhitespaceRun = Regex("[$ToolSpace]+")

internal fun Char.isWorkSpace(): Boolean = when (this) {
    in '\u0009'..'\u000D', ' ', '\u00A0', '\u1680', in '\u2000'..'\u200A',
    '\u2028', '\u2029', '\u202F', '\u205F', '\u3000', '\uFEFF',
    -> true
    else -> false
}

internal fun Char.isWorkWord(): Boolean = this in 'a'..'z' || this in 'A'..'Z' || this in '0'..'9' || this == '_'

internal fun String.collapseWorkSpace(): String = replace(WhitespaceRun, " ")

internal fun String.toolTrimStart(): String = dropWhile { it.isWorkSpace() }
internal fun String.toolTrimEnd(): String = dropLastWhile { it.isWorkSpace() }

private val GraphemeCluster = Regex("\\X")

/** The last place at or before [end] where [text] can be cut without splitting a character as people see it. */
internal fun graphemeCut(text: String, end: Int): Int {
    var cut = 0
    for (cluster in GraphemeCluster.findAll(text)) {
        val next = cluster.range.last + 1
        if (next > end) break
        cut = next
    }
    return cut
}

/** "1 file" or "3 files": [one] and [many] hold `#` where the number goes. */
internal fun workCount(count: Int, one: String, many: String): String =
    (if (count == 1) one else many).replace("#", count.toString())

/** "A", "A and B" or "A, B, and C", as the language puts it. */
fun formatConjunctionList(items: List<String>): String = threadWords.list(items)

internal fun englishList(items: List<String>): String = when (items.size) {
    0 -> ""
    1 -> items[0]
    2 -> "${items[0]} and ${items[1]}"
    else -> items.dropLast(1).joinToString(", ") + ", and ${items.last()}"
}

/**
 * Replaces each Markdown link or image by its label. Brackets that are no link stay as they are.
 * [emptyLabels] says whether `[](…)` counts as a link.
 */
internal fun unlinkMarkdown(markdown: String, emptyLabels: Boolean): String {
    var open = markdown.indexOf('[')
    if (open < 0) return markdown
    val out = StringBuilder(markdown.length)
    var cursor = 0
    while (open >= 0) {
        val close = markdown.indexOf(']', open + 1)
        if (close < 0) break
        if (close == open + 1 && !emptyLabels) {
            open = markdown.indexOf('[', open + 1)
            continue
        }
        val end = linkDestinationEnd(markdown, close + 1)
        if (end >= 0) {
            val start = if (open > cursor && markdown[open - 1] == '!') open - 1 else open
            out.append(markdown, cursor, start).append(markdown, open + 1, close)
            cursor = end
            open = markdown.indexOf('[', end)
        } else {
            open = markdown.indexOf('[', close + 1)
        }
    }
    return if (cursor == 0) markdown else out.append(markdown, cursor, markdown.length).toString()
}

/** Where a `(destination)` that starts at [start] ends, or -1. It may hold one level of parentheses. */
private fun linkDestinationEnd(text: String, start: Int): Int {
    if (text.getOrNull(start) != '(') return -1
    var index = start + 1
    var nested = false
    while (index < text.length) {
        when (text[index]) {
            '\\' -> {
                val escaped = text.getOrNull(index + 1) ?: return -1
                if (escaped == '\n' || escaped == '\r' || escaped == '\u2028' || escaped == '\u2029') return -1
                index++
            }
            '(' -> if (nested) return -1 else nested = true
            ')' -> if (nested) nested = false else return index + 1
        }
        index++
    }
    return -1
}
