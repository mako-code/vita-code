package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.Icons
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.FeedStatus
import dev.mako.vita.protocol.WorkStatus
import dev.mako.vita.protocol.isInspection
import dev.mako.vita.protocol.rowLabel
import dev.mako.vita.protocol.ToolGroupAction
import dev.mako.vita.protocol.summarizeToolGroup
import dev.mako.vita.protocol.toolGroupAction
import kotlinx.coroutines.flow.update

internal fun FeedActivity.symbol(): String? = when (toolGroupAction(entry)) {
    ToolGroupAction.Read -> Icons.File
    ToolGroupAction.Edit -> Icons.Pencil
    ToolGroupAction.FileSearch, ToolGroupAction.CodeSearch, ToolGroupAction.Search -> Icons.Search
    ToolGroupAction.Command -> Icons.Terminal
    else -> when (item.type) {
        "command_execution" -> Icons.Terminal
        "file_change" -> Icons.Pencil
        else -> null
    }
}

/** The steps that may share a row with their neighbours. A command that ran again shares one only with itself. */
private const val Looks = "looks"

/**
 * A command that passed, whole, since what stands around it says where it ran. Null for one that went wrong, still
 * runs or asked for something, since those always speak for themselves.
 */
internal fun FeedActivity.passedCheck(): String? {
    if (item.type != "command_execution" || runId == null || lifecycle != WorkStatus.Completed || status == FeedStatus.Failure) return null
    if (prominent || standIn?.waits == true || item.requestId != null || item.exitCode?.let { it != 0 } == true) return null
    return entry.command?.trim()?.ifEmpty { null }
}

private fun FeedActivity.sharing(): String? = if (isInspection()) Looks else passedCheck()?.let { "ran:$it" }

private fun Line.foldable(): FeedActivity? {
    val step = when (this) {
        is Line.Step -> if (peeks) null else activity
        is Line.Entry -> (entry as? FeedEntry.Group)?.single?.takeIf { onRail }
        else -> null
    } ?: return null
    return step
}

/**
 * Fold only adjacent inspections within one attempt, and a check that passed again right after itself. Reuse the
 * provider-aware, localized summary. The rows themselves, with their whole commands, come back when it is opened.
 */
internal fun groupInspections(lines: List<Line>, opened: Opened): List<Line> {
    var out: ArrayList<Line>? = null
    var at = 0
    var copied = 0
    while (at < lines.lastIndex) {
        val first = lines[at].foldable()
        val kind = first?.sharing()
        if (first == null || kind == null) {
            at++
            continue
        }
        var end = at + 1
        var reading = first.id in opened.steps || first.item.id == opened.revealed
        while (end < lines.size) {
            val next = lines[end].foldable() ?: break
            if (next.sharing() != kind || next.runId != first.runId || next.attemptId != first.attemptId ||
                next.row.sourceThreadId != first.row.sourceThreadId) break
            if (next.id in opened.steps || next.item.id == opened.revealed) reading = true
            end++
        }
        if (end - at > 1) {
            val key = "inspections:${lines[at].key}"
            val members = (at until end).map { requireNotNull(lines[it].foldable()) }
            val summary = summarizeToolGroup(members.map { it.entry })
            val label = if (kind == Looks) summary.summary else members.last().let { it.standIn?.label ?: rowLabel(it) }
            if (!summary.hasFailure && label.isNotBlank()) {
                val result = out ?: ArrayList<Line>(lines.size).also { out = it }
                result.addAll(lines.subList(copied, at))
                val open = key in opened.steps || reading
                result += Line.Inspections(key, label, open, members, times = members.size.takeIf { kind != Looks })
                copied = if (open) at else end
            }
        }
        at = end
    }
    return out?.apply { addAll(lines.subList(copied, lines.size)) } ?: lines
}

internal fun FeedModel.toggleInspections(row: Line.Inspections) = opened.update { before ->
    if (!row.open) before.copy(steps = before.steps + row.key)
    else before.copy(
        steps = before.steps - row.key - row.members.map { it.id }.toSet(),
        revealed = before.revealed?.takeUnless { id -> row.members.any { it.item.id == id } },
    )
}
