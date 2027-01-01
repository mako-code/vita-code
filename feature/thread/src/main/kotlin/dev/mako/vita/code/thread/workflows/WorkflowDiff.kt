package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.kit.NameRow
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.layoutWider
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.WorkflowMerge
import dev.mako.vita.protocol.WorkflowSide
import dev.mako.vita.protocol.review.Change
import dev.mako.vita.protocol.review.DiffLine
import dev.mako.vita.protocol.workflowChanges
import dev.mako.vita.protocol.workflowMerge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun WorkflowDiff(title: String, before: String, after: String) {
    key(before, after) {
        Text(title, Vita.type.label)
        val lines = produceState<List<DiffLine>?>(null) {
            value = withContext(Dispatchers.Default) { workflowChanges(before, after) }
        }.value
        if (lines == null) Text(say(R.string.thread_loading), Vita.type.small, color = Vita.colors.muted)
        else Changes(lines)
    }
}

private fun visible(line: String) = line.replace('\r', '␍').ifEmpty { "↵" }

@Composable
private fun Changes(lines: List<DiffLine>, highlighted: Set<DiffLine> = emptySet()) {
    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 260.dp)) {
        items(lines) { line ->
            val warning = line in highlighted
            val color = if (line.change == Change.Add) Vita.colors.mint else Vita.colors.rose
            val tint = if (warning) Vita.colors.amber else color
            Row(Modifier.fillMaxWidth().background(tint.copy(alpha = if (warning) 0.18f else 0.1f)).padding(horizontal = 8.dp, vertical = 2.dp)) {
                if (warning) Text("! ", Vita.type.code, color = tint)
                Text("${line.change.marker} ${line.number}", Vita.type.code, Modifier.padding(end = 12.dp), color)
                SelectionContainer { Text(visible(line.text), Vita.type.code) }
            }
        }
    }
}

/** Choices belong only to these three revisions. Applying them updates the editor, never the computer. */
@Composable
internal fun WorkflowComparison(original: String, phone: String, computer: String, writes: Boolean, apply: (String) -> Unit) {
    key(original, phone, computer) {
        val result = produceState<WorkflowMerge?>(null) {
            value = withContext(Dispatchers.Default) { workflowMerge(original, phone, computer) }
        }.value
        if (result == null) {
            Text(say(R.string.thread_loading), Vita.type.small, color = Vita.colors.muted)
        } else {
            if (result.phone.isNotEmpty()) {
                Text(say(R.string.thread_workflow_local), Vita.type.label)
                Changes(result.phone, result.highlighted)
            }
            Text(say(R.string.thread_workflow_remote), Vita.type.label)
            Changes(result.computer, result.highlighted)
            if (writes) {
                if (result.phone.isNotEmpty()) MergeChoices(result, apply)
                Button(say(R.string.thread_workflow_replace), Modifier.fillMaxWidth(), tone = Tone.Quiet) { apply(phone) }
            }
        }
    }
}

@Composable
private fun MergeChoices(merge: WorkflowMerge, apply: (String) -> Unit) {
    val choices = remember(merge) { mutableStateMapOf<Int, WorkflowSide>() }
    val clean = merge.overlaps.isEmpty()
    Text(say(if (clean) R.string.thread_workflow_compatible else R.string.thread_workflow_overlap),
        Vita.type.small, color = if (clean) Vita.colors.muted else Vita.colors.amber)
    for ((index, overlap) in merge.overlaps.withIndex()) {
        val start = overlap.firstLine
        val last = overlap.lastLine
        val where = if (last < start) say(R.string.thread_workflow_insert, start)
        else say(R.string.thread_workflow_lines, if (last == start) start.toString() else "$start–$last")
        Rows(Modifier.layoutWider(24.dp), title = where, compact = true) {
            for (side in WorkflowSide.entries) {
                val local = side == WorkflowSide.Phone
                val lines = if (local) overlap.phone else overlap.computer
                val preview = if (lines.isEmpty()) say(R.string.thread_workflow_removed) else
                    lines.joinToString("\n", limit = 4, truncated = "…", transform = ::visible).let { if (it.length > 384) it.take(384) + "…" else it }
                NameRow(say(if (local) R.string.thread_workflow_phone else R.string.thread_workflow_computer),
                    note = preview, chosen = choices[index] == side) { choices[index] = side }
            }
        }
    }
    Button(say(R.string.thread_workflow_merge), Modifier.fillMaxWidth(), enabled = choices.size == merge.overlaps.size) {
        merge.resolve(choices)?.let(apply)
    }
}
