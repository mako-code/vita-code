package dev.mako.vita.protocol

private const val Asks = ":::question_for_user"
private val asking = Regex("$Asks(?:\\{[^{}\\n]*\\})?[ \\t\\r]*")
private val codeFence = Regex("(?m)^ {0,3}(`{3,}|~{3,})(.*)$")

/**
 * Codex ends a reply that asks something with a block between two `:::` lines. This takes both lines out and
 * leaves the question. Until a reply is [finished], its first line is out as soon as it is there, and what may
 * still become one of the two is held back.
 */
internal fun withoutQuestionLines(source: String, finished: Boolean = true): String {
    if (":::" !in source) return source
    val lastLine = source.trimEnd().lastIndexOf('\n') + 1
    val last = source.substring(lastLine).trimEnd()
    val closed = last == ":::"
    if (finished && !closed) return source
    val first = askingLine(source, if (closed) lastLine else source.length)
    if (first == null) {
        val growing = !finished && '\n' !in source.substring(lastLine)
        val begins = last.length >= 3 && Asks.startsWith(last) || last.startsWith(Asks)
        return if (growing && begins && !endsInCode(source.substring(0, lastLine))) source.substring(0, lastLine) else source
    }
    val before = source.substring(0, first.first)
    val question = source.substring(first.last + 1, if (closed || last == ":" || last == "::") lastLine else source.length)
    return before + if (before.isBlank()) question.trimStart('\r', '\n') else question
}

/** The line that opens the block whose text goes on until [end]. */
private fun askingLine(source: String, end: Int): IntRange? {
    val start = source.lastIndexOf(Asks)
    if (start < 0 || start > 0 && source[start - 1] != '\n') return null
    val until = source.indexOf('\n', start)
    if (until < 0 || !asking.matches(source.substring(start, until))) return null
    // Another line of colons in between belongs to a block nobody here knows.
    if (source.indexOf("\n:::", until) in 0 until end - 1 || endsInCode(source.substring(0, start))) return null
    return start until until
}

private fun endsInCode(text: String): Boolean {
    var open: String? = null
    for (match in codeFence.findAll(text)) {
        val (mark, info) = match.destructured
        val now = open
        if (now == null) {
            if (mark[0] == '~' || '`' !in info) open = mark
        } else if (mark[0] == now[0] && mark.length >= now.length && info.isBlank()) {
            open = null
        }
    }
    return open != null
}
