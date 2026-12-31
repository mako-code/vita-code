package dev.mako.vita.protocol.review

/** Highlighted stretches of a line as start and end pairs, packed so that thousands stay cheap. */
typealias Ranges = IntArray

private const val MaxLine = 1_000
private const val MaxRanges = 4
private const val MaxCoverage = 0.45
const val MaxWordComparisons = 1_000

/**
 * The changed words of every compared pair of lines in a file, by line index. Pairs where most of
 * the line changed are left out, since marking nearly everything points at nothing.
 */
fun wordChanges(file: DiffFile, limit: Int = file.lines.size): Map<Int, Ranges> {
    val found = HashMap<Int, Ranges>()
    var comparisons = 0
    for (index in 0 until minOf(limit, file.lines.size)) {
        if (comparisons >= MaxWordComparisons) break
        val line = file.lines[index]
        val other = file.pairs[index]
        if (line.change != Change.Delete || other < 0 || other >= limit) continue
        val old = line.text
        val new = file.lines[other].text
        if (old.isEmpty() || new.isEmpty()) continue
        comparisons++
        val (gone, fresh) = wordRanges(old, new)
        // Where only spaces changed, both lines would look the same without a mark.
        if (old.filterNot(Char::isWhitespace) == new.filterNot(Char::isWhitespace)) {
            if (gone.isNotEmpty()) found[index] = gone
            if (fresh.isNotEmpty()) found[other] = fresh
            continue
        }
        useful(old, gone)?.let { found[index] = it }
        useful(new, fresh)?.let { found[other] = it }
    }
    return found
}

/** What changed between two lines, before the rules that decide whether showing it helps. */
fun wordRanges(old: String, new: String): Pair<Ranges, Ranges> {
    val none = IntArray(0)
    if (old.length > MaxLine || new.length > MaxLine) return none to none
    val a = tokens(old)
    val b = tokens(new)
    val steps = steps(compareTokens(a, b).orEmpty(), a, b)
    return ranges(steps.filter { it.kind != Change.Add }) to ranges(steps.filter { it.kind != Change.Delete })
}

private class Step(val kind: Change, val length: Int, val last: Boolean)

private fun ranges(steps: List<Step>): Ranges {
    // A single unchanged character between two changes joins them, so the marks do not flicker.
    val spans = ArrayList<IntArray>()
    for (step in steps) {
        val neutral = step.kind == Change.Context
        val previous = spans.lastOrNull()
        val previousNeutral = previous?.get(0) == 0
        if (previous != null && !step.last && (neutral == previousNeutral || (neutral && step.length == 1))) {
            previous[1] += step.length
        } else {
            spans += intArrayOf(if (neutral) 0 else 1, step.length)
        }
    }
    val out = ArrayList<Int>()
    var offset = 0
    for ((changed, length) in spans.map { it[0] to it[1] }) {
        if (changed == 1 && length > 0) {
            if (out.isNotEmpty() && offset - out.last() <= 1) out[out.size - 1] = offset + length else { out += offset; out += offset + length }
        }
        offset += length
    }
    return out.toIntArray()
}

private fun useful(text: String, ranges: Ranges): Ranges? {
    val trimmed = ArrayList<Int>()
    for (at in ranges.indices step 2) {
        var start = ranges[at]
        var end = minOf(ranges[at + 1], text.length)
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        if (end > start) { trimmed += start; trimmed += end }
    }
    if (trimmed.isEmpty() || trimmed.size / 2 > MaxRanges) return null
    val total = text.count { !it.isWhitespace() }
    if (total == 0) return null
    var marked = 0
    for (at in trimmed.indices step 2) for (index in trimmed[at] until trimmed[at + 1]) if (!text[index].isWhitespace()) marked++
    return if (marked.toDouble() / total <= MaxCoverage) trimmed.toIntArray() else null
}

private fun word(code: Int): Boolean = when (code) {
    in 'a'.code..'z'.code, in 'A'.code..'Z'.code, in '0'.code..'9'.code, '_'.code, 0xAD -> true
    in 0xC0..0xD6, in 0xD8..0xF6, in 0xF8..0x2C6, in 0x2C8..0x2D7, in 0x2DE..0x2FF, in 0x1E00..0x1EFF -> true
    else -> false
}

/** Words, runs of spaces and single symbols. */
private fun tokens(text: String): List<String> {
    val out = ArrayList<String>()
    var at = 0
    while (at < text.length) {
        val code = text.codePointAt(at)
        var end = at + Character.charCount(code)
        if (word(code)) {
            while (end < text.length && word(text[end].code)) end++
        } else if (Character.isWhitespace(code) || code == 0xA0 || code == 0xFEFF) {
            if (code != '\n'.code && code != '\r'.code) {
                while (end < text.length && (text[end].isWhitespace() || text[end] == '\u00a0') && text[end] != '\n' && text[end] != '\r') end++
            }
        }
        out += text.substring(at, end)
        at = end
    }
    return out
}

internal class EditRun(val kind: Change, val count: Int, val before: EditRun?)
private class Path(var old: Int, var last: EditRun?)

/** The shortest edit from [a] to [b], preferring deletions first, so marks match those on other clients. */
internal fun compareTokens(a: List<String>, b: List<String>, maxEdits: Int = a.size + b.size): List<EditRun>? {
    fun runs(path: Path) = generateSequence(path.last) { it.before }.toList().asReversed()
    val paths = HashMap<Int, Path?>()
    fun common(path: Path, diagonal: Int): Int {
        var new = path.old - diagonal
        var count = 0
        while (new + 1 < b.size && path.old + 1 < a.size && a[path.old + 1] == b[new + 1]) {
            new++
            path.old++
            count++
        }
        if (count > 0) path.last = EditRun(Change.Context, count, path.last)
        return new
    }
    fun step(path: Path, kind: Change): Path {
        val last = path.last
        val moved = path.old + if (kind == Change.Delete) 1 else 0
        return if (last?.kind == kind) Path(moved, EditRun(kind, last.count + 1, last.before)) else Path(moved, EditRun(kind, 1, last))
    }
    val start = Path(-1, null)
    paths[0] = start
    if (common(start, 0) + 1 >= b.size && start.old + 1 >= a.size) return runs(start)
    var low = Int.MIN_VALUE
    var high = Int.MAX_VALUE
    for (edits in 1..maxEdits) {
        var diagonal = maxOf(low, -edits)
        // Diagonals of one round share the parity of the number of edits.
        if ((diagonal + edits) % 2 != 0) diagonal++
        while (diagonal <= minOf(high, edits)) {
            val remove = paths[diagonal - 1]
            val add = paths[diagonal + 1]
            if (remove != null) paths[diagonal - 1] = null
            val canAdd = add != null && add.old - diagonal in 0 until b.size
            val canRemove = remove != null && remove.old + 1 < a.size
            if (!canAdd && !canRemove) {
                paths[diagonal] = null
                diagonal += 2
                continue
            }
            val path = if (!canRemove || (canAdd && remove!!.old < add!!.old)) step(add!!, Change.Add) else step(remove!!, Change.Delete)
            val new = common(path, diagonal)
            if (path.old + 1 >= a.size && new + 1 >= b.size) return runs(path)
            paths[diagonal] = path
            if (path.old + 1 >= a.size) high = minOf(high, diagonal - 1)
            if (new + 1 >= b.size) low = maxOf(low, diagonal + 1)
            diagonal += 2
        }
    }
    return null
}

private fun steps(links: List<EditRun>, a: List<String>, b: List<String>): List<Step> {
    var old = 0
    var new = 0
    return links.mapIndexed { index, link ->
        var length = 0
        repeat(link.count) {
            if (link.kind == Change.Delete) length += a[old++].length else length += b[new++].length
            if (link.kind == Change.Context) old++
        }
        Step(link.kind, length, index == links.lastIndex)
    }
}
