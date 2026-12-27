package dev.mako.vita.code.review.code

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.key
import androidx.compose.ui.unit.coerceIn
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.review
import dev.mako.vita.protocol.review.Change
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.FileChange
import dev.mako.vita.protocol.review.FileNotice
import kotlinx.coroutines.flow.withIndex

/** A row of its own between two lines, or right under a file's name when [after] is -1. */
class CodeNote(val key: String, val path: String, val after: Int, val change: FileChange? = null, val content: @Composable () -> Unit)

sealed interface CodeItem {
    val key: String

    class Hunk(override val key: String, val text: String?) : CodeItem

    /** Neighboring lines drawn as one piece. In a split view each row has a left and a right line, or -1. */
    @Immutable
    class Lines(override val key: String, val file: Int, val left: IntArray, val right: IntArray?) : CodeItem {
        val size: Int get() = left.size
        fun has(line: Int): Boolean = left.any { it == line } || right?.any { it == line } == true
    }

    class Notice(override val key: String, @StringRes val text: Int, val actionable: Boolean) : CodeItem
    class Note(override val key: String, val note: CodeNote) : CodeItem
}

class CodeSection(val file: DiffFile, val index: Int, /** The same however many files come before it. */ val id: String, /** Position of its header in the list. */ val at: Int, val items: List<CodeItem>)

private const val Piece = 24
private const val MaxRows = 100_000

/**
 * Cuts files into the pieces a list shows. A piece keeps its key when a note is put behind one of
 * its lines, so opening a comment never moves what is being read.
 */
fun layoutCode(files: List<DiffFile>, folded: Set<String>, notes: List<CodeNote>, split: Boolean, piece: Int = Piece, headers: Boolean = true): List<CodeSection> {
    val byPath = notes.groupBy { it.path }
    var at = 0
    // A file that became a link has two entries under one path. A note belongs to just one of them.
    val times = HashMap<String, Int>()
    return files.mapIndexed { index, file ->
        val occurrence = times.merge(file.path, 1, Int::plus)
        val id = "${file.path}#$occurrence"
        val here = byPath[file.path]?.filter { if (it.change == null) occurrence == 1 else it.change == file.change }.orEmpty()
        val items = if (headers && file.path in folded) emptyList() else sectionItems(file, index, id, here, split, piece)
        CodeSection(file, index, id, at, items).also { at += items.size + if (headers) 1 else 0 }
    }
}

private fun sectionItems(file: DiffFile, index: Int, id: String, notes: List<CodeNote>, split: Boolean, piece: Int): List<CodeItem> {
    val out = ArrayList<CodeItem>()
    val after = notes.groupBy { it.after.coerceIn(-1, file.lines.lastIndex) }
    fun note(line: Int) = after[line]?.forEach { out += CodeItem.Note("note:${it.key}", it) }
    note(-1)
    val left = ArrayList<Int>(piece)
    val right = ArrayList<Int>(piece)
    fun flush() {
        if (left.isEmpty()) return
        val first = maxOf(left.first(), right.firstOrNull() ?: -1)
        out += CodeItem.Lines("$id:$first", index, left.toIntArray(), if (split) right.toIntArray() else null)
        left.clear()
        right.clear()
    }
    fun row(l: Int, r: Int) {
        left += l
        if (split) right += r
        val noted = (l >= 0 && l in after) || (r >= 0 && r != l && r in after)
        // Fixed boundaries, so that a note splits only the piece it sits in.
        if (noted || maxOf(l, r) % piece == piece - 1) flush()
        if (noted) {
            if (l >= 0) note(l)
            if (r >= 0 && r != l) note(r)
        }
    }
    for ((number, hunk) in file.hunks.withIndex()) {
        if (hunk.from >= MaxRows) break
        val start = file.lines.getOrNull(hunk.from)
        val fromTop = number == 0 && (start == null || (start.oldPosition <= 1 && start.newPosition <= 1))
        if (!fromTop) out += CodeItem.Hunk("$id:h$number", hunk.context)
        val until = minOf(hunk.until, MaxRows)
        if (!split) {
            for (line in hunk.from until until) row(line, -1)
        } else {
            var line = hunk.from
            while (line < until) {
                if (file.lines[line].change == Change.Context) {
                    row(line, line)
                    line++
                    continue
                }
                var added = line
                while (added < until && file.lines[added].change == Change.Delete) added++
                var end = added
                while (end < until && file.lines[end].change == Change.Add) end++
                for (step in 0 until maxOf(added - line, end - added)) {
                    row(if (line + step < added) line + step else -1, if (added + step < end) added + step else -1)
                }
                line = end
            }
        }
        flush()
    }
    fun tell(key: String, @StringRes text: Int, actionable: Boolean = false) { out += CodeItem.Notice("$id:$key", text, actionable) }
    if (file.lines.size > MaxRows) tell("long", R.string.review_file_too_long)
    when {
        file.notice != null -> tell("notice", when (file.notice!!) {
            FileNotice.Loading -> R.string.review_loading
            FileNotice.Large -> R.string.review_patch_large
            FileNotice.TooLarge -> R.string.review_patch_too_large
            FileNotice.Cut -> R.string.review_patch_cut
            FileNotice.NoText -> R.string.review_patch_no_text
            FileNotice.Failed -> R.string.review_patch_failed
        }, file.actionable)
        file.lines.isNotEmpty() -> Unit
        file.binary || dev.mako.vita.protocol.review.isNonText(file.path) -> tell("binary", R.string.review_not_text)
        file.change == dev.mako.vita.protocol.review.FileChange.Renamed -> tell("renamed", R.string.review_renamed_only)
        file.change == dev.mako.vita.protocol.review.FileChange.Added -> tell("empty", R.string.review_new_empty)
        file.change == dev.mako.vita.protocol.review.FileChange.Deleted -> tell("empty", R.string.review_deleted_empty)
        else -> tell("mode", R.string.review_no_lines_changed)
    }
    if (file.noNewlineOld || file.noNewlineNew) {
        tell("end", if (file.noNewlineOld && file.noNewlineNew) R.string.review_no_newline else if (file.noNewlineNew) R.string.review_no_newline_new else R.string.review_no_newline_old)
    }
    return out
}
