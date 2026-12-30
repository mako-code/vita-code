package dev.mako.vita.protocol.review

import java.security.MessageDigest

/** Whether the lines that are here are all it takes to undo a change. A new, moved or deleted file needs more than writing one. */
val DiffFile.undoable: Boolean get() = change == FileChange.Modified && !binary && notice == null && !withheld && hunks.isNotEmpty() && !path.startsWith("../")

/**
 * What [now] is without the change that [file] shows. Whatever else is in it stays, also what was written later. Null when
 * the changed lines are not there any more as they were, since undoing would then take somebody's newer work along.
 */
fun withoutChange(file: DiffFile, now: String): String? {
    val ended = now.endsWith('\n')
    val lines = if (now.isEmpty()) emptyList() else now.removeSuffix("\n").split('\n')
    val next = ArrayList<String>(lines.size)
    var at = 0
    var moved = 0
    var newline = ended
    file.hunks.forEachIndexed { index, hunk ->
        val part = file.lines.subList(hunk.from, hunk.until)
        val fresh = part.filter { it.new != null }.map { it.text }
        val old = part.filter { it.old != null }.map { it.text }
        if (part.isEmpty()) return null
        val meant = part.first().newPosition - 1
        val found = placeOf(fresh, lines, at, meant + moved) ?: return null
        moved = found - meant
        // Only the last lines of a file can lack the end of a line, and then they still have to be the last ones.
        if (index == file.hunks.lastIndex && file.noNewlineOld != file.noNewlineNew) {
            if (found + fresh.size != lines.size || lines.isNotEmpty() && ended == file.noNewlineNew) return null
            newline = !file.noNewlineOld
        }
        next += lines.subList(at, found)
        next += old
        at = found + fresh.size
    }
    next += lines.subList(at, lines.size)
    // A file that was empty has no last line to say how it ended.
    if (lines.isEmpty() && file.noNewlineOld == file.noNewlineNew) newline = true
    return if (next.isEmpty()) "" else next.joinToString("\n") + if (newline) "\n" else ""
}

/** Where [part] stands in [lines] from [from] on: where it is [meant] to be, or else in the only place that has it. */
private fun placeOf(part: List<String>, lines: List<String>, from: Int, meant: Int): Int? {
    fun fits(at: Int) = at >= from && at + part.size <= lines.size && part.indices.all { lines[at + it] == part[it] }
    // Nothing is left of the lines, so nothing says where they were, unless nothing else is there.
    if (part.isEmpty()) return if (lines.isEmpty()) 0 else null
    if (fits(meant)) return meant
    var only: Int? = null
    for (at in from..lines.size - part.size) if (fits(at)) { if (only != null) return null; only = at }
    return only
}

/** Names the text of a file as a computer does, so that it can refuse to write over any other. */
fun fileRevision(contents: String): String =
    "${contents.length}:" + MessageDigest.getInstance("SHA-256").digest(contents.toByteArray()).joinToString("") { "%02x".format(it) }
