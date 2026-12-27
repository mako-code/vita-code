package dev.mako.vita.protocol

// Sentences and words of a text that is spoken.

private const val Guillemet = "(?:[ \\u00a0\\u202f]*»[\"'”’)\\]]*)?"
private const val ClosingMarks = "[\"'”’“)\\]）」』]*$Guillemet"
private const val SpacedEnd = "[.!?۔।॥]$ClosingMarks"
private const val WideEnd = "[。！？][\"'”’）」』]?[”’）」』]*"
private const val ArabicQuestion = "؟[\"'”’)\\]]?[”’)\\]]*$Guillemet"
private val sentenceEnd = Regex("[.!?؟۔।॥…:;。！？：；]$ClosingMarks$")

/** An Arabic question can end without a space, but a piece of audio has to begin where a word does. */
private val pieceEnd = Regex("(?:$SpacedEnd|$ArabicQuestion)(?=[$ToolSpace])|$WideEnd")
private val restartEnd = Regex("$SpacedEnd[$ToolSpace]+|(?:$ArabicQuestion|$WideEnd)[$ToolSpace]*|\\n")

/** Words split at spaces and after a sentence end that no space has to follow. */
private val spokenWord = Regex("[^$ToolSpace。！？؟]*[。！？؟]+[\"'”’)\\]）」』]?[”’)\\]）」』]*|[^$ToolSpace。！？؟]+")

internal fun endsSentence(text: String): Boolean = sentenceEnd.containsMatchIn(text)

/** A piece of a longer text. [start] is where it begins there. */
data class AloudPiece(val start: Int, val text: String)

/** Splits at sentence ends below [limit], or at spaces where a sentence is longer. */
fun splitAloud(text: String, limit: Int = 3_500): List<AloudPiece> {
    val pieces = ArrayList<AloudPiece>()
    var start = text.indexOfFirst { !it.isWorkSpace() }
    if (start < 0) return pieces
    val end = text.indexOfLast { !it.isWorkSpace() } + 1
    while (end - start > limit) {
        val seen = text.substring(start, minOf(end, start + limit + 1))
        var at = pieceEnd.findAll(seen).map { it.range.last + 1 }.lastOrNull { it <= limit } ?: 0
        if (at == 0) at = seen.take(limit).lastIndexOf(' ')
        if (at <= 0) at = limit
        if (seen[at - 1].isHighSurrogate()) at--
        pieces += AloudPiece(start, seen.substring(0, at).toolTrimEnd())
        start += at
        while (start < end && text[start].isWorkSpace()) start++
    }
    if (start < end) pieces += AloudPiece(start, text.substring(start, end))
    return pieces
}

private const val MaxLeadIn = 400

/** Where to begin so that the word at [at] is heard in context: at its sentence, unless that starts too far back. */
fun aloudSentenceStart(text: String, at: Int): Int {
    val start = restartEnd.findAll(text.substring(0, at)).lastOrNull()?.let { it.range.last + 1 } ?: 0
    return if (at - start > MaxLeadIn) at else start
}

/** The word of [text] that holds [index], as its start and end. */
fun aloudWordAt(text: String, index: Int): IntRange {
    var at = index.coerceIn(0, text.length)
    while (at < text.length && text[at].isWorkSpace()) at++
    var start = at
    var end = at
    while (start > 0 && !text[start - 1].isWorkSpace()) start--
    while (end < text.length && !text[end].isWorkSpace()) end++
    val word = spokenWord.findAll(text.substring(start, end)).firstOrNull { start + it.range.last + 1 > at } ?: return start until end
    return start + word.range.first until start + word.range.last + 1
}
