package dev.mako.vita.protocol

import java.text.Normalizer

/** A place in a reply on screen: characters [start] until [end] of a block's plain text. */
data class AloudPlace(val block: Int, val start: Int, val end: Int)

/** Something read without a pause for thought: a paragraph, a table row. [start] and [end] count in the spoken text. */
data class AloudPart(val block: Int, val start: Int, val end: Int)

/**
 * What a reply sounds like, with one sentence per line, and where on screen each spoken character stands.
 * Voices read line ends as spaces, so every heading, paragraph, item and row ends in punctuation to keep its pause.
 */
class AloudSpeech internal constructor(
    val text: String,
    val parts: List<AloudPart>,
    /** The place of each character: a block's base plus a position in its plain text, or [Added]. */
    private val sources: IntArray,
    private val bases: IntArray,
    /** Shown as one thing and said as other words: files, formulas, addresses, emoji. */
    private val wholes: List<IntRange>,
) {
    /** What to mark while the spoken characters from [start] until [end] are heard. */
    fun placeOf(start: Int, end: Int): AloudPlace? {
        val part = partAt(start) ?: return null
        var first = Int.MAX_VALUE
        var last = -1
        for (index in start until minOf(end, sources.size)) {
            val source = sources[index]
            if (source == Added) continue
            first = minOf(first, source)
            last = maxOf(last, source)
        }
        if (last < 0) return AloudPlace(part.block, 0, 0)
        for (whole in wholes) if (whole.first <= last && whole.last >= first) {
            first = minOf(first, whole.first)
            last = maxOf(last, whole.last)
        }
        val base = bases[part.block]
        return AloudPlace(part.block, first - base, last + 1 - base)
    }

    private fun partAt(at: Int): AloudPart? {
        val index = parts.binarySearch { if (at < it.start) 1 else if (at >= it.end) -1 else 0 }
        return parts.getOrNull(index)
    }

    /** The spoken word at a place on screen, or the next one after it. Null when nothing after it is read. */
    fun wordFrom(block: Int, offset: Int): Int? = wordIn(sourceOf(block, offset), Int.MAX_VALUE)

    /**
     * What a tap reads from: the word there or next on its line, else the start of what the line belongs to.
     * Null when nothing on the line is read.
     */
    fun tapped(block: Int, offset: Int, plainText: String): Int? {
        val at = offset.coerceIn(0, plainText.length)
        val lineStart = plainText.lastIndexOf('\n', at - 1) + 1
        val lineEnd = plainText.indexOf('\n', at).let { if (it < 0) plainText.length else it }
        val base = bases[block]
        wordIn(sourceOf(block, at), base + lineEnd)?.let { return it }
        return wordIn(base + lineStart, base + lineEnd)?.let { partAt(it)?.start }
    }

    private fun sourceOf(block: Int, offset: Int): Int = (bases[block] + offset).let { at -> wholes.find { at in it }?.first ?: at }

    private fun wordIn(from: Int, until: Int): Int? {
        val at = sources.indices.firstOrNull { sources[it] in from until until && !text[it].isWorkSpace() } ?: return null
        return aloudWordAt(text, at).first
    }

    companion object {
        /** Marks a character that is only spoken, such as an added full stop. */
        internal const val Added = -1
    }
}

/** The formulas of a reply in the order they are asked for. */
data class AloudFormula(val tex: String, val display: Boolean)

fun aloudFormulas(blocks: List<MdBlock>): List<AloudFormula> = blocks.flatMap { block ->
    when (block) {
        is MdBlock.Math -> listOf(AloudFormula(block.tex, true))
        is MdBlock.Paragraph -> block.text.formulas()
        is MdBlock.Heading -> block.text.formulas()
        is MdBlock.Table -> (block.header + block.rows.flatten()).flatMap { it.formulas() }
        else -> emptyList()
    }
}

private fun List<MdSpan>.formulas() = filter { it.math }.map { AloudFormula(it.text, it.display) }

/** [formula] gives the words for TeX. Without words the TeX itself is read. */
fun aloudSpeech(blocks: List<MdBlock>, skipCode: Boolean, formula: (String) -> String? = { null }): AloudSpeech =
    SpeechWriter(blocks, skipCode, formula).write()

private class Piece(val text: String, val sources: IntArray)

private const val Added = AloudSpeech.Added

private fun added(text: String) = Piece(text, IntArray(text.length) { Added })

/** Words said for something shown another way, spread over the characters that show it. */
private fun spread(words: String, start: Int, end: Int): Piece {
    val span = maxOf(end - start, 1)
    return Piece(words, IntArray(words.length) { start + (it.toLong() * span / maxOf(words.length, 1)).toInt() })
}

/** On a Mac the key symbols of shortcuts such as ⌘K. */
private fun keyName(symbol: Char): String? = when (symbol) {
    '⌘' -> threadWords.keyCommand()
    '⌥' -> threadWords.keyOption()
    '⇧' -> threadWords.keyShift()
    '⌃' -> threadWords.keyControl()
    '⎋' -> threadWords.keyEscape()
    '⏎', '↵', '↩' -> threadWords.keyReturn()
    '⌤' -> threadWords.keyEnter()
    '⌫' -> threadWords.keyDelete()
    '⌦' -> threadWords.keyForwardDelete()
    '⇥' -> threadWords.keyTab()
    '⇪' -> threadWords.keyCapsLock()
    '⇞' -> threadWords.keyPageUp()
    '⇟' -> threadWords.keyPageDown()
    '↑' -> threadWords.keyUp()
    '↓' -> threadWords.keyDown()
    '←' -> threadWords.keyLeft()
    '→' -> threadWords.keyRight()
    else -> null
}

/** An arrow is a key only after a modifier. Elsewhere, as in "a → b", the voice reads it. ↩ can also be an emoji. */
private val keySymbols = Regex("[⌘⌥⇧⌃]+[↑↓←→]?|[⎋⏎↵⌤⌫⌦⇥⇪⇞⇟]|↩(?!\uFE0F)")
private const val PauseMarks = ",.;:!?…"

private class SpeechWriter(private val blocks: List<MdBlock>, private val skipCode: Boolean, private val formula: (String) -> String?) {
    private val out = StringBuilder()
    private var sources = IntArray(1_024)
    private val parts = ArrayList<AloudPart>()
    private val wholes = ArrayList<IntRange>()

    fun write(): AloudSpeech {
        val bases = IntArray(blocks.size)
        var base = 0
        blocks.forEachIndexed { index, block ->
            bases[index] = base
            block(block, index, base)
            // One apart, so a position at a block's end is not the start of the next.
            base += block.plainText.length + 1
        }
        return AloudSpeech(out.toString(), parts, sources.copyOf(out.length), bases, wholes)
    }

    private fun block(block: MdBlock, index: Int, base: Int) {
        when (block) {
            is MdBlock.Heading -> speak(spans(block.text, base), index)
            is MdBlock.Paragraph -> speak(spans(block.text, base), index)
            is MdBlock.Table -> table(block, index, base)
            is MdBlock.Math -> {
                wholes += base until base + maxOf(block.tex.length, 1)
                speak(listOf(spread(formula(block.tex) ?: block.tex, base, base + block.tex.length)), index)
            }
            is MdBlock.Code -> if (!skipCode) speak(listOf(Piece(block.code, IntArray(block.code.length) { base + it })), index)
            // A diagram's source says nothing a listener can follow. The rest shows no text of the reply's own.
            is MdBlock.Diagram, is MdBlock.AlertTitle, is MdBlock.Fold, is MdBlock.Media, is MdBlock.Rule -> Unit
        }
    }

    private fun table(table: MdBlock.Table, index: Int, base: Int) {
        var at = base
        for (row in if (table.header.isEmpty()) table.rows else listOf(table.header) + table.rows) {
            val cells = ArrayList<Piece>()
            for (cell in row) {
                val spoken = joined(spans(cell, at)).trimmed()
                if (spoken.text.isNotEmpty()) {
                    if (cells.isNotEmpty()) cells += added(", ")
                    cells += spoken
                }
                // The tab or line end after the cell.
                at += cell.sumOf { it.text.length } + 1
            }
            speak(cells, index)
        }
    }

    private fun spans(spans: List<MdSpan>, base: Int): List<Piece> {
        val pieces = ArrayList<Piece>()
        var at = base
        var index = 0
        while (index < spans.size) {
            val span = spans[index]
            val link = span.link
            if (link.isNullOrEmpty()) {
                pieces += alone(span, at)
                at += span.text.length
                index++
                continue
            }
            var end = index
            while (end < spans.size && spans[end].link == link) end++
            val group = spans.subList(index, end)
            val length = group.sumOf { it.text.length }
            val said = linked(link, group.joinToString("") { if (it.note || it.image != null) "" else it.text }, at, at + length)
            if (said != null) {
                wholes += at until at + length
                pieces += said
                at += length
            } else {
                for (part in group) {
                    pieces += alone(part, at)
                    at += part.text.length
                }
            }
            index = end
        }
        return pieces
    }

    private fun alone(span: MdSpan, at: Int): Piece = when {
        span.note || span.image != null || span.text.isEmpty() -> added("")
        span.math -> {
            wholes += at until at + span.text.length
            padded(spread(formula(span.text) ?: span.text, at, at + span.text.length))
        }
        else -> symbols(Piece(span.text, IntArray(span.text.length) { at + it }), span.code)
    }

    /** Files show as chips and bare addresses in full. Both are read the way a person would say them. */
    private fun linked(link: String, label: String, start: Int, end: Int): Piece? {
        if (label.isEmpty()) return null
        if (isFileLinkLabel(label, link)) return parseFileLink(link)?.let { spread(it.spoken(), start, end) }
        if (link != label && link != "http://$label" && link != "https://$label") return null
        return spokenAddress(link)?.let { padded(spread(it, start, end)) }
    }

    private fun symbols(piece: Piece, code: Boolean): Piece {
        val found = keySymbols.findAll(piece.text)
            .map { AloudEmoji.Found(it.range.first, it.range.last + 1, it.value.mapNotNull(::keyName).joinToString(" ")) }.toMutableList()
        if (!code && threadWords.namesEmoji) found += AloudEmoji.find(piece.text).filter { emoji -> found.none { it.start < emoji.end && emoji.start < it.end } }
        if (found.isEmpty()) return piece
        found.sortBy { it.start }
        val pieces = ArrayList<Piece>()
        var from = 0
        fun until(end: Int) = Piece(piece.text.substring(from, end), piece.sources.copyOfRange(from, end))
        for (symbol in found) {
            pieces += until(symbol.start)
            val at = piece.sources[symbol.start]
            wholes += at until at + symbol.end - symbol.start
            pieces += padded(spread(symbol.name, at, at + symbol.end - symbol.start))
            from = symbol.end
        }
        pieces += until(piece.text.length)
        return joined(pieces)
    }

    private fun joined(pieces: List<Piece>): Piece {
        if (pieces.size == 1) return pieces[0]
        val text = StringBuilder()
        val from = IntArray(pieces.sumOf { it.text.length })
        for (piece in pieces) {
            piece.sources.copyInto(from, text.length)
            text.append(piece.text)
        }
        return Piece(text.toString(), from)
    }

    /** Set apart by spaces the reply does not have. */
    private fun padded(piece: Piece) = joined(listOf(added(" "), piece, added(" ")))

    private fun Piece.trimmed(): Piece {
        val start = text.indexOfFirst { !it.isWorkSpace() }
        if (start < 0) return added("")
        val end = text.indexOfLast { !it.isWorkSpace() } + 1
        return Piece(text.substring(start, end), sources.copyOfRange(start, end))
    }

    private fun append(char: Char, source: Int) {
        if (out.length == sources.size) sources = sources.copyOf(sources.size * 2)
        sources[out.length] = source
        out.append(char)
    }

    private fun speak(pieces: List<Piece>, block: Int) {
        val run = joined(pieces)
        var spokenStart = -1
        var lineStart = 0
        while (lineStart <= run.text.length) {
            val lineEnd = run.text.indexOf('\n', lineStart).let { if (it < 0) run.text.length else it }
            val line = tidied(run, lineStart, lineEnd).trimmed()
            if (line.text.isNotEmpty()) {
                if (out.isNotEmpty()) append('\n', Added)
                if (spokenStart < 0) spokenStart = out.length
                line.text.forEachIndexed { index, char -> append(char, line.sources[index]) }
                if (!endsSentence(line.text)) append('.', Added)
            }
            lineStart = lineEnd + 1
        }
        if (spokenStart >= 0) parts += AloudPart(block, spokenStart, out.length)
    }

    /** One space where there were several, and none of the added ones before a comma or full stop. */
    private fun tidied(run: Piece, start: Int, end: Int): Piece {
        val text = StringBuilder()
        val from = IntArray(end - start)
        for (index in start until end) {
            val char = run.text[index]
            val space = char.isWorkSpace()
            if (space && text.endsWith(' ')) {
                // A space the reply has itself is not one that may go.
                if (run.sources[index] != Added) from[text.length - 1] = run.sources[index]
                continue
            }
            val pauses = char in PauseMarks && (index + 1 >= end || run.text[index + 1].isWorkSpace())
            if (pauses && text.endsWith(' ') && from[text.length - 1] == Added && text.getOrNull(text.length - 2)?.let { it in ",.;:!?…" } != true) {
                text.setLength(text.length - 1)
            }
            from[text.length] = run.sources[index]
            text.append(if (space) ' ' else char)
        }
        return Piece(text.toString(), from.copyOf(text.length))
    }
}

/** A file as it is said: its name, then the lines a chip shows after it. */
private fun FileSpot.spoken(): String {
    val name = Normalizer.normalize(pathName(path), Normalizer.Form.NFC)
    return when {
        line == null -> name
        endLine == null -> threadWords.spokenLine(name, line)
        else -> threadWords.spokenLines(name, line, endLine)
    }
}

private val webAddress = Regex("^https?://(?:[^@/?#]*@)?(\\[[0-9a-f.]*:[0-9a-f:.]*\\]|[^/?#:\\[\\]]+)(?::\\d*)?(/[^?#]*)?([?#].*)?$", RegexOption.IGNORE_CASE)

/** A host and one short name after it, such as `t3.codes/docs`, is read whole. */
private const val ShortAddress = 32

/** A bare web address in words: a place on a code host, a short address, or else its host. */
private fun spokenAddress(url: String): String? {
    val (host, path, rest) = webAddress.find(url)?.destructured ?: return null
    val name = host.lowercase().removePrefix("www.")
    val steps = path.split('/').filter { it.isNotEmpty() }
    spokenPlace(name, steps)?.let { return it }
    val step = steps.firstOrNull() ?: return name
    if (rest.isNotEmpty() || steps.size > 1 || "$name/$step".length > ShortAddress) return name
    return "$name/${percentDecoded(step).replace(controlRuns, " ")}"
}

private val controlRuns = Regex("\\p{Cntrl}+")

private fun spokenPlace(host: String, path: List<String>): String? {
    val gitlab = host == "gitlab.com"
    if (!gitlab && host != "github.com" || path.isEmpty()) return null
    // GitLab nests groups, and puts `-` between a project and its pages.
    val dash = if (gitlab) path.indexOf("-") else -1
    val project = if (dash > 0) path.take(dash) else if (gitlab) path else path.take(2)
    val page = if (dash > 0) path.drop(dash + 1) else path.drop(project.size)
    val repository = project.last()
    val kind = page.getOrNull(0)
    val id = page.getOrNull(1)
    val file = page.drop(2).lastOrNull()
    return when {
        kind == "pull" && id != null -> threadWords.spokenPull(repository, id)
        kind == "merge_requests" && id != null -> threadWords.spokenMergeRequest(repository, id)
        kind == "issues" && id != null -> threadWords.spokenIssue(repository, id)
        kind == "commit" && id != null -> threadWords.spokenCommit(repository, id.take(7))
        kind == "blob" && file != null -> threadWords.spokenFileIn(percentDecoded(file).replace(controlRuns, " "), repository)
        else -> threadWords.spokenRepository(repository, if (gitlab) "GitLab" else "GitHub")
    }
}
