package dev.mako.vita.code.thread

import dev.mako.vita.protocol.Checkpoint
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.FeedStatus
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.ToolCallVisibility
import dev.mako.vita.protocol.WorkStatus
import dev.mako.vita.protocol.str

internal data class TurnResults(
    val checkpoint: Checkpoint?,
    val edits: List<FeedActivity>,
    val commands: List<FeedActivity>,
    val unresolved: Set<String>,
    val recovered: Boolean,
    val captures: Pair<String, String>?,
) {
    val failures get() = unresolved.size
    val hasFiles get() = checkpoint?.files?.isNotEmpty() == true || (checkpoint?.filesTotal?.count ?: 0) > 0
    val visible get() = hasFiles || edits.isNotEmpty() || commands.isNotEmpty() || captures != null
}

private data class CheckTarget(
    val chat: String, val attempt: String?, val scope: String?, val parent: String?, val node: String?, val input: String,
)

private val TestCommand = Regex(
    """^(?:(?:\./)?gradlew?\s+(?:[\w:-]+\s+)*[\w:]*(?:test[\w]*|check|lint[\w]*)|(?:npm|yarn|bun|pnpm)(?: run)? (?:test|check|lint|typecheck)|(?:go|swift|cargo|dotnet|make) test|(?:python3? -m )?pytest|node --test)(?:\s|$)""",
    RegexOption.IGNORE_CASE,
)

internal val FeedActivity.unsuccessful: Boolean get() = item.exitCode?.let { it != 0 } == true ||
    status == FeedStatus.Failure || lifecycle == WorkStatus.Failed

private val NoRun = Regex("""(?:^|\s)(?:--(?:dry-run|version|help|listTests|collect-only|list|no-run|exclude-task)|-[hmx])(?:[=\s]|$)""", RegexOption.IGNORE_CASE)

/** Only a known check with its own exit code can establish success. Compound shell commands
 * and descriptions such as "run tests" are insufficient evidence. */
private fun FeedActivity.checkedCommand(): CheckTarget? {
    val command = item.input.str()?.trim()?.takeIf { it.isNotEmpty() && it.length <= 2048 } ?: return null
    if (command.any { it in ";&|\n\r`$" } || item.exitCode == null || !TestCommand.containsMatchIn(command)) return null
    if (NoRun.containsMatchIn(command) || command.contains("testClasses") || command.contains("testFixtures")) return null
    return CheckTarget(row.sourceThreadId, attemptId, item.scopeId, item.parentItemId, item.nodeId, command)
}

private val CaptureName = Regex("""^(.*[/\\])?([^/\\]*?)(before|after)([^/\\]*\.(?:png|jpe?g|webp|avif))$""", RegexOption.IGNORE_CASE)

/** The directory, base name and extension must match. Never infer a pair from arrival order. */
internal fun matchingCaptures(paths: List<String>): Pair<String, String>? {
    if (paths.size < 2) return null
    val before = HashMap<String, String>()
    val after = HashMap<String, String>()
    for (path in paths) {
        val match = CaptureName.matchEntire(path) ?: continue
        val (folder, start, phase, end) = match.destructured
        if (start.lastOrNull()?.isLetterOrDigit() == true || end.first().isLetterOrDigit()) continue
        val key = "$folder$start\u0000$end"
        if (phase.equals("before", true)) before[key] = path else after[key] = path
    }
    return before.entries.mapNotNull { (key, path) -> after[key]?.let { path to it } }.singleOrNull()
}

/** Build on the feed worker. The UI never searches the transcript while drawing an answer. */
internal fun turnResults(state: ThreadState, feed: List<FeedEntry>, visibility: ToolCallVisibility): Map<String, TurnResults> {
    val steps = HashMap<String, MutableList<FeedActivity>>()
    if (visibility != ToolCallVisibility.hideAll && visibility != ToolCallVisibility.zen) {
        for (row in feed) if (row is FeedEntry.Group) {
            val run = row.runId ?: continue
            for (step in row.activities) {
                if (step.item.type == "command_execution" || step.item.type == "file_change" || step.item.viewedImagePath != null) {
                    steps.getOrPut(run) { ArrayList() }.add(step)
                }
            }
        }
    }
    val checkpoints = HashMap<String, Checkpoint>()
    for (point in state.checkpoints) {
        val run = point.runId ?: continue
        if (point.capturedAt > (checkpoints[run]?.capturedAt ?: Long.MIN_VALUE)) checkpoints[run] = point
    }
    return (checkpoints.keys + steps.keys).associateWith { run ->
        val all = steps[run].orEmpty()
        val files = visibility == ToolCallVisibility.showAll
        val edits = all.filter { files && it.item.type == "file_change" && it.lifecycle == WorkStatus.Completed && !it.unsuccessful && !it.item.diffStr.isNullOrBlank() }
        val captures = if (files) matchingCaptures(all.mapNotNull {
            it.item.viewedImagePath?.takeIf { _ -> it.lifecycle == WorkStatus.Completed && !it.unsuccessful && it.row.sourceThreadId == state.thread["id"].str() }
        }) else null
        val commands = ArrayList<FeedActivity>()
        val pending = HashMap<CheckTarget, MutableList<String>>()
        val unresolved = linkedSetOf<String>()
        var recovered = false
        for (step in all) {
            if (step.item.type != "command_execution") continue
            val key = step.checkedCommand()
            if (step.unsuccessful) {
                commands.add(step)
                unresolved.add(step.id)
                if (key != null) pending.getOrPut(key) { ArrayList() }.add(step.id)
            } else if (key != null && step.lifecycle == WorkStatus.Completed && step.item.exitCode == 0) {
                if (files) commands.add(step)
                pending.remove(key)?.let { unresolved.removeAll(it.toSet()); recovered = true }
            }
        }
        TurnResults(checkpoints[run], edits, commands, unresolved, recovered, captures)
    }
}
