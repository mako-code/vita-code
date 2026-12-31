package dev.mako.vita.protocol.review

import kotlinx.serialization.Serializable

/** A stretch of a line, its end not included. */
@Serializable
data class MatchRange(val start: Int, val end: Int)

/** A line of a file that has the words somebody looked for, and where in it they stand. */
@Serializable
data class ContentMatch(val path: String, val lineNumber: Int, val lineContent: String = "", val matchRanges: List<MatchRange> = emptyList())

@Serializable
data class ContentMatches(
    val matches: List<ContentMatch> = emptyList(),
    val truncated: Boolean = false,
    /** The computer searched for literal text because it couldn't use the pattern. */
    val regexFallbackError: String? = null,
)

/** The part of a line worth showing, with the found words in it. */
data class Excerpt(val text: String, val ranges: List<MatchRange>)

/** What stands around the first match, without the indent. A minified file has lines nobody could read as a whole. */
fun ContentMatch.excerpt(most: Int = 160): Excerpt {
    val indent = lineContent.indexOfFirst { !it.isWhitespace() }.coerceAtLeast(0)
    val first = (matchRanges.firstOrNull()?.start ?: indent).coerceIn(0, lineContent.length)
    var from = if (first - indent < most / 2) minOf(indent, first) else first - most / 4
    if (from > 0 && from < lineContent.length && lineContent[from].isLowSurrogate()) from--
    var to = minOf(lineContent.length, from + most)
    if (to < lineContent.length && lineContent[to].isLowSurrogate()) to--
    val before = if (from > indent) "…" else ""
    val text = before + lineContent.substring(from, to).trimEnd() + if (to < lineContent.trimEnd().length) "…" else ""
    val moved = before.length - from
    return Excerpt(text, matchRanges.mapNotNull { range ->
        val start = (range.start + moved).coerceIn(before.length, text.length)
        val end = (range.end + moved).coerceIn(start, text.length)
        if (end > start) MatchRange(start, end) else null
    })
}
