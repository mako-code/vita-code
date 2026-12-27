package dev.mako.vita.protocol

private fun Char?.isBlankEdge(): Boolean = this == null || isWorkSpace()

private fun Char?.isPunctuation(): Boolean = this != null && when (Character.getType(this).toByte()) {
    Character.CONNECTOR_PUNCTUATION, Character.DASH_PUNCTUATION, Character.START_PUNCTUATION, Character.END_PUNCTUATION,
    Character.INITIAL_QUOTE_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION, Character.OTHER_PUNCTUATION,
    Character.MATH_SYMBOL, Character.CURRENCY_SYMBOL, Character.MODIFIER_SYMBOL, Character.OTHER_SYMBOL,
    -> true
    else -> false
}

private fun Char?.isPathSeparator(): Boolean = this == '/' || this == '\\'

private fun Char?.isLetterOrNumber(): Boolean = this != null && (isLetterOrDigit() || Character.getType(this).toByte().let {
    it == Character.LETTER_NUMBER || it == Character.OTHER_NUMBER
})

/** Code spans as start and end pairs: a run of backticks up to the next run of the same length. */
private fun codeSpans(text: String): List<IntRange> {
    if ('`' !in text) return emptyList()
    val runs = ArrayList<IntRange>()
    var index = text.indexOf('`')
    while (index >= 0) {
        var end = index
        while (end < text.length && text[end] == '`') end++
        runs += index until end
        index = text.indexOf('`', end)
    }
    val closers = IntArray(runs.size)
    val nextOfLength = HashMap<Int, Int>()
    for (run in runs.indices.reversed()) {
        val length = runs[run].last - runs[run].first
        closers[run] = nextOfLength[length] ?: -1
        nextOfLength[length] = run
    }
    val spans = ArrayList<IntRange>()
    var run = 0
    while (run < runs.size) {
        val closer = closers[run]
        if (closer >= 0) spans += runs[run].first..runs[closer].last
        run = if (closer >= 0) closer + 1 else run + 1
    }
    return spans
}

private val ParagraphBreak = Regex("\\n[ \\t]*\\n")

private class BoldOpener(val index: Int, val end: Int, val certain: Boolean, val path: Boolean, val unclosed: Boolean)

// Removes the double asterisks Markdown reads as bold and keeps those of code spans, exponents and
// globs. A pair whose ends could both be literal is bold around one word, or around a path with no
// other asterisk in it, unless its paragraph holds another glob.
private fun stripBoldMarkers(text: String): String {
    if ("**" !in text) return text
    val spans = codeSpans(text)
    var span = 0
    val removed = java.util.TreeSet<Int>()
    val pathPairs = LinkedHashSet<Int>()
    val pathRuns = ArrayList<Int>()
    val openers = ArrayList<BoldOpener>()

    // A thought is read while it streams, so bold that has not closed yet is still bold.
    fun endParagraph() {
        for (opener in openers) if (opener.unclosed) removed += opener.index
        if (pathRuns.all { it in removed || it in pathPairs }) removed += pathPairs
        openers.clear()
        pathPairs.clear()
        pathRuns.clear()
    }

    var scanned = 0
    var index = text.indexOf('*')
    while (index >= 0) {
        val start = index
        var end = start
        while (end < text.length && text[end] == '*') end++
        index = text.indexOf('*', end)
        if (end - start !in 2..3) continue
        while (span < spans.size && spans[span].last < start) span++
        if (span < spans.size && start > spans[span].first) continue
        if (ParagraphBreak.containsMatchIn(text.substring(scanned, start))) endParagraph()
        scanned = end
        val previous = text.getOrNull(start - 1)
        val next = text.getOrNull(end)
        if (previous.isPathSeparator() || next.isPathSeparator()) pathRuns += start
        // A backslash escapes the asterisk after it.
        if (previous == '\\' || (previous == '/' && next.isPathSeparator())) continue
        val leftFlanking = !next.isBlankEdge() && (!next.isPunctuation() || previous.isBlankEdge() || previous.isPunctuation())
        val rightFlanking = !previous.isBlankEdge() && (!previous.isPunctuation() || next.isBlankEdge() || next.isPunctuation())
        val opener = openers.lastOrNull()
        if (opener != null && rightFlanking) {
            val certain = opener.certain || (!leftFlanking && previous != '/')
            fun inner(test: (Char) -> Boolean) = (opener.end until start).any { test(text[it]) }
            val aroundPath = !certain && opener.path && previous == '/' && !inner { it == '*' }
            if (certain || aroundPath || !inner { it.isWorkSpace() }) {
                val pair = listOf(opener.index, start)
                if (aroundPath) pathPairs += pair else removed += pair
                openers.removeAt(openers.lastIndex)
                continue
            }
        }
        if (!leftFlanking) continue
        openers += BoldOpener(
            start,
            end,
            // After a closing bracket it is an exponent: `(a+b)**2`.
            certain = !rightFlanking && !next.isPathSeparator() && previous != ')' && previous != ']' && previous != '}',
            path = !rightFlanking && next.isPathSeparator(),
            unclosed = previous.isBlankEdge() && (next == '`' || next.isLetterOrNumber()),
        )
    }
    endParagraph()
    val stripped = StringBuilder(text.length)
    var from = 0
    for (at in removed) {
        stripped.append(text, from, at)
        from = at + 2
    }
    return stripped.append(text, from, text.length).toString()
}

/**
 * Removes pairs of [mark] that hug the words between them on one line. An underscore between two
 * word characters is part of a name such as `snake_case`.
 */
private fun stripEmphasis(text: String, mark: Char): String {
    fun wordAt(index: Int) = text.getOrNull(index)?.isWorkWord() == true
    fun closesOrBreaks(index: Int): Boolean {
        val char = text[index]
        return char == '\n' || (char == mark && (mark == '*' || !wordAt(index - 1) || !wordAt(index + 1)))
    }
    var open = text.indexOf(mark)
    if (open < 0) return text
    val out = StringBuilder(text.length)
    var cursor = 0
    while (open >= 0) {
        val previous = text.getOrNull(open - 1)
        val next = text.getOrNull(open + 1)
        val opens = (previous == null || (!previous.isWorkWord() && previous != mark)) && next != null && !next.isWorkSpace() && next != mark
        if (opens) {
            var close = open + 1
            while (close < text.length && !closesOrBreaks(close)) close++
            val before = text[close - 1]
            val closes = close < text.length && text[close] == mark && !before.isWorkSpace() && before != mark &&
                !wordAt(close + 1) && (mark != '*' || text.getOrNull(close + 1) != '*')
            if (closes) {
                out.append(text, cursor, open).append(text, open + 1, close)
                cursor = close + 1
                open = text.indexOf(mark, cursor)
                continue
            }
        }
        open = text.indexOf(mark, open + 1)
    }
    return if (cursor == 0) text else out.append(text, cursor, text.length).toString()
}

private val BlockMarker = Regex("$WorkLineStart[ \\t]*(?:#{1,6}|[-*+]|[0-9]+\\.)[ \\t]+")
private val CodeAndStrikeMarks = Regex("`+|~~")

private fun unlinkedText(markdown: String): String = unlinkMarkdown(markdown, emptyLabels = true).replace(BlockMarker, "")

private fun plainText(unlinked: String): String {
    val unmarked = stripBoldMarkers(unlinked).replace(CodeAndStrikeMarks, "")
    return stripEmphasis(stripEmphasis(unmarked, '*'), '_').collapseWorkSpace()
}

/** Files by a pattern: "*.kt", "src/" with a star behind it. */
private val FilePattern = Regex("\\*\\.\\w|/\\*|\\*/")

/**
 * All of [markdown] as one line of plain words. Every name an agent or a computer gives to something goes through here:
 * steps, summaries, notices and plans stand where nothing reads Markdown. A star that stands for any file stays.
 */
fun plainLine(markdown: String): String {
    val unmarked = stripBoldMarkers(unlinkedText(markdown)).replace(CodeAndStrikeMarks, "")
    val words = if (FilePattern.containsMatchIn(unmarked)) unmarked else stripEmphasis(unmarked, '*')
    return stripEmphasis(words, '_').collapseWorkSpace().toolTrim()
}

private const val MaxThoughtPrefix = 1024

// Chinese and Japanese sentences end in full-width marks with no space after them.
private val SentenceEnd = Regex("[.?!][\"'”’)]?(?=[$ToolSpace])|[。！？][\"'”’）」』]?")
private val MaybeSentenceEnd = Regex("[.?!][^$ToolSpace\\p{L}\\p{N}.?!]*[$ToolSpace]|[。！？]")
private val BoldHeading = Regex("[$ToolSpace]*\\*\\*([^*\\r\\n]+)\\*\\*[ \\t]*\\r?(?:\\n|\\z)")
private val HeadingLine = Regex(" {0,3}\\*\\*([^*\\r\\n]+)\\*\\*[ \\t]*\\r?")
private val FenceLine = Regex("( {0,3}(?:(?:[-+*]|\\d{1,9}[.)])[ \\t]{1,4})+)? {0,3}(`{3,}|~{3,})")

/**
 * The newest bold heading of a thought that begins with one, outside of code. Some agents put every section of a
 * thought into one text. The last line counts only once it has ended, since it can still be growing.
 */
private fun newestHeading(markdown: String): String? {
    var heading = BoldHeading.matchAt(markdown, 0)?.groupValues?.get(1) ?: return null
    var fence: String? = null
    var indent = 0
    var start = 0
    while (true) {
        val end = markdown.indexOf('\n', start)
        if (end == -1) return heading
        val line = markdown.substring(start, end)
        start = end + 1
        // Code inside of a list item ends where the item does.
        if (fence != null && indent > 0 && line.take(indent).isNotBlank()) fence = null
        val content = line.drop(if (fence == null) 0 else indent)
        val mark = FenceLine.matchAt(content, 0)
        val open = fence
        if (mark == null) {
            if (open == null) HeadingLine.matchEntire(line)?.let { heading = it.groupValues[1] }
            continue
        }
        val (item, ticks) = mark.destructured
        val info = content.substring(mark.range.last + 1)
        if (open == null) {
            if (ticks[0] == '~' || '`' !in info) {
                fence = ticks
                indent = item.length
            }
        } else if (item.isEmpty() && ticks.startsWith(open) && info.isBlank()) {
            fence = null
        }
    }
}

private fun firstSentence(text: String): String? = SentenceEnd.find(text)?.let { text.substring(0, it.range.last + 1) }

private fun withoutCodeSpans(text: String): String {
    val out = StringBuilder()
    var cursor = 0
    for (span in codeSpans(text)) {
        out.append(text, cursor, span.first)
        cursor = span.last + 1
    }
    return out.append(text, cursor, text.length).toString()
}

/** The one line a thought is shown by: its newest bold heading, or else its first sentence. */
fun liveThoughtLine(markdown: String): String {
    newestHeading(markdown)?.let { return plainText(unlinkedText(it)).toolTrim() }
    // Streaming thoughts grow without bound, so prefixes that end at a blank line are read first,
    // doubling in length, until one shows the first sentence. Only links and code spans reach across
    // a blank line, so a prefix with none left open reads the same as the whole text up to its end.
    var from = 0
    while (from <= markdown.length) {
        val end = (ParagraphBreak.find(markdown, from) ?: break).range.last + 1
        if (end > MaxThoughtPrefix || end * 2 >= markdown.length) break
        from = end * 2
        val prefix = markdown.substring(0, end)
        if (!MaybeSentenceEnd.containsMatchIn(prefix)) continue
        val unlinked = unlinkedText(prefix)
        if ('[' in unlinked) continue
        // Code spans only decide which `**` are kept, so they matter only when the prefix has some.
        if ("**" in unlinked && '`' in withoutCodeSpans(unlinked)) continue
        firstSentence(plainText(unlinked).toolTrimStart())?.let { return it }
    }
    val text = plainText(unlinkedText(markdown)).toolTrim()
    return firstSentence(text) ?: text
}
