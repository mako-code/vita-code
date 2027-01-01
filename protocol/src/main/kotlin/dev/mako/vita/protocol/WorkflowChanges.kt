package dev.mako.vita.protocol

import dev.mako.vita.protocol.review.Change
import dev.mako.vita.protocol.review.DiffLine
import dev.mako.vita.protocol.review.compareTokens

/** The editor numbers removals in the original file and additions in the edited one. */
fun workflowChanges(before: String, after: String): List<DiffLine> {
    if (before == after) return emptyList()
    // Keep an empty last line when the final newline itself is the change. Preserve CRs as well.
    val sameEnd = before.endsWith('\n') == after.endsWith('\n') || before.isEmpty() || after.isEmpty()
    fun lines(text: String): List<String> = when {
        text.isEmpty() -> emptyList()
        sameEnd -> text.removeSuffix("\n").split('\n')
        else -> text.split('\n')
    }
    return changes(lines(before), lines(after))
}

private fun changes(a: List<String>, b: List<String>): List<DiffLine> {
    val common = minOf(a.size, b.size)
    var first = 0
    var tail = 0
    while (first < common && a[first] == b[first]) first++
    while (tail < common - first && a[a.lastIndex - tail] == b[b.lastIndex - tail]) tail++
    val old = a.subList(first, a.size - tail)
    val new = b.subList(first, b.size - tail)
    // Bound the search on large rewrites. A replacement still shows every affected line.
    val edits = if (old.isEmpty() || new.isEmpty()) null else compareTokens(old, new, maxEdits = 256)
    val result = ArrayList<DiffLine>()
    var left = first + 1
    var right = first + 1
    fun append(change: Change, count: Int) {
        when (change) {
            Change.Context -> { left += count; right += count }
            Change.Delete -> repeat(count) { result += DiffLine(change, left, null, left, right, a[left - 1]); left++ }
            Change.Add -> repeat(count) { result += DiffLine(change, null, right, left, right, b[right - 1]); right++ }
        }
    }
    if (edits == null) {
        append(Change.Delete, old.size)
        append(Change.Add, new.size)
    } else for (edit in edits) append(edit.kind, edit.count)
    return result
}

enum class WorkflowSide { Phone, Computer }

/** Original line numbers, inclusive. For two insertions the range is empty at the insertion point. */
class WorkflowOverlap internal constructor(
    val firstLine: Int, val lastLine: Int, val phone: List<String>, val computer: List<String>,
)

class WorkflowMerge internal constructor(
    val phone: List<DiffLine>,
    val computer: List<DiffLine>,
    val overlaps: List<WorkflowOverlap>,
    val highlighted: Set<DiffLine>,
    /** Uncontested lines before, between and after the overlaps. */
    private val parts: List<List<String>>,
) {
    /** No implicit winner, and no conflict markers that might be saved as code. */
    fun resolve(choices: Map<Int, WorkflowSide> = emptyMap()): String? {
        if (overlaps.indices.any { it !in choices }) return null
        return buildList {
            addAll(parts.first())
            overlaps.forEachIndexed { index, overlap ->
                addAll(if (choices.getValue(index) == WorkflowSide.Phone) overlap.phone else overlap.computer)
                addAll(parts[index + 1])
            }
        }.joinToString("\n")
    }
}

/** Half-open offsets in the original. Insertions occupy a gap, with start == end. */
private class Patch(val start: Int, val end: Int, val side: WorkflowSide, val lines: List<String>, val diff: List<DiffLine>)

private fun patches(diff: List<DiffLine>, side: WorkflowSide): List<Patch> = buildList {
    var i = 0
    while (i < diff.size) {
        val from = i
        val start = diff[i].oldPosition - 1
        var end = start
        val lines = ArrayList<String>()
        while (i < diff.size && diff[i].oldPosition - 1 == end) {
            val line = diff[i++]
            if (line.change == Change.Delete) end++ else lines.add(line.text)
        }
        add(Patch(start, end, side, lines, diff.subList(from, i)))
    }
}

/** Compare both sides in the same coordinate system, including the final newline and any CRs. */
fun workflowMerge(original: String, phone: String, computer: String): WorkflowMerge {
    fun lines(text: String) = if (text.isEmpty()) emptyList() else text.split('\n')
    val base = lines(original)
    val local = changes(base, lines(phone))
    val remote = changes(base, lines(computer))
    // At an edit boundary, an insertion comes before the next replacement. Two insertions in
    // the same gap need a choice unless identical. An insertion inside a deletion overlaps it.
    val all = (patches(local, WorkflowSide.Phone) + patches(remote, WorkflowSide.Computer))
        .sortedWith(compareBy({ it.start }, { it.end }))
    val overlaps = ArrayList<WorkflowOverlap>()
    val highlighted = HashSet<DiffLine>()
    val parts = ArrayList<List<String>>()
    var stable = ArrayList<String>()
    var offset = 0
    var i = 0
    while (i < all.size) {
        val first = all[i]
        val start = first.start
        var end = first.end
        var next = i + 1
        // Grow the entire connected group, even when one side crosses several changes on the other.
        while (next < all.size && (all[next].start < end || start == end && all[next].start == start && all[next].end == start)) {
            end = maxOf(end, all[next++].end)
        }
        stable.addAll(base.subList(offset, start))
        if (next == i + 1) {
            stable.addAll(first.lines)
        } else {
            fun version(side: WorkflowSide) = buildList {
                var at = start
                for (j in i until next) {
                    val patch = all[j]
                    if (patch.side != side) continue
                    addAll(base.subList(at, patch.start))
                    addAll(patch.lines)
                    at = patch.end
                }
                addAll(base.subList(at, end))
            }
            val mine = version(WorkflowSide.Phone)
            val theirs = version(WorkflowSide.Computer)
            if (mine == theirs) stable.addAll(mine) else {
                for (j in i until next) highlighted.addAll(all[j].diff)
                parts.add(stable)
                stable = ArrayList()
                overlaps.add(WorkflowOverlap(start + 1, end, mine, theirs))
            }
        }
        offset = end
        i = next
    }
    stable.addAll(base.subList(offset, base.size))
    parts.add(stable)
    return WorkflowMerge(local, remote, overlaps, highlighted, parts)
}
