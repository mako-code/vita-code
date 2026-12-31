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
    val a = lines(before)
    val b = lines(after)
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
