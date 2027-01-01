package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.WorkflowPlace
import dev.mako.vita.protocol.WorkflowRow
import dev.mako.vita.protocol.answer
import dev.mako.vita.protocol.beats
import dev.mako.vita.protocol.summary
import dev.mako.vita.protocol.withdrawal
import dev.mako.vita.protocol.workflowResultLines

/** All of one step: what it said, its facts, and where to read more. It follows the run while it is open. */
@Composable
internal fun WorkflowStepSheet(
    name: String,
    view: WorkflowRunView,
    access: ChatAccess,
    connection: EnvironmentConnection,
    openPlace: (WorkflowPlace) -> (() -> Unit)?,
    close: () -> Unit,
) {
    // The navigator can keep a sheet alive after the run that opened it has gone.
    if (connection.chatAccess.collectAsStateWithLifecycle().value !== access) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val rows = view.rows.orEmpty()
    val beat = rows.beats().find { it.name == name }
    // Quick steps open together, and a step can join them once it ends.
    val quick = rows.firstNotNullOfOrNull { row -> (row as? WorkflowRow.Quick)?.steps?.takeIf { steps -> steps.any { it.name == name } } }
    SheetBody(if (quick != null && quick.size > 1) many(R.plurals.thread_quick_steps, quick.size) else beat?.child?.title ?: name) {
        val details: @Composable () -> Unit = {
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = 4.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                when {
                    quick != null -> quick.forEach { step ->
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (quick.size > 1) Text(step.name, Vita.type.row)
                            val lines = workflowResultLines(step.result)
                            if (lines.isEmpty()) Text(say(R.string.thread_done_with_nothing_to_report), Vita.type.small, color = Vita.colors.muted) else WorkflowResult(lines)
                        }
                    }
                    beat == null -> Text(say(R.string.thread_this_step_is_not_in_the), Vita.type.body, color = Vita.colors.muted)
                    else -> SelectionContainer { Column(verticalArrangement = Arrangement.spacedBy(16.dp)) { Beat(beat, access.sessionId) } }
                }
            }
            if (beat != null && quick == null) Ways(beat, connection, openPlace, close)
        }
        if (beat != null && beat.failed && quick == null && view.node != null) {
            Investigate(view.node.run, beat.step, connection, access, close, details)
        } else details()
    }
}

@Composable
private fun Beat(beat: WorkflowRow.Beat, session: String?) {
    val colors = Vita.colors
    val type = Vita.type
    val step = beat.step
    val answer = if (beat.kind == "ask") step.answer else null
    val withdrawal = if (beat.kind == "ask") step.withdrawal else null
    val summary = step.summary()
    Text(
        if (beat.running) say(R.string.thread_working) else if (beat.failed) say(R.string.thread_failed) else say(R.string.thread_done), type.small,
        color = if (beat.failed) colors.rose else if (beat.running) colors.iris else colors.muted,
    )
    if (answer != null) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(answer.reason?.let { say(R.string.thread_answered, answer.choice, it) } ?: say(R.string.thread_answered_2, answer.choice), type.body)
        val who = if (answer.session != null && answer.session == session) say(R.string.thread_by_you) else answer.by?.let { say(R.string.thread_by, it) }
        val at = answer.at?.let { agoWords(it, rememberMinute()) }
        val line = listOfNotNull(who, at).joinToString(", ")
        if (line.isNotEmpty()) Text(line.replaceFirstChar(Char::uppercaseChar), type.small, color = colors.muted)
    }
    withdrawal?.let { Text(it.reason?.let { reason -> say(R.string.thread_withdrawn_by, it.by, reason) } ?: say(R.string.thread_withdrawn_by_2, it.by), type.body) }
    // An answer is data too, and has been told already.
    if (answer == null && withdrawal == null) {
        summary.said?.let { Text(withoutEmphasis(it), type.body) }
        WorkflowFacts(summary.facts)
        if (beat.kind == "step" && summary.said == null && summary.facts.isEmpty()) workflowResultLines(step.result).takeIf { it.isNotEmpty() }?.let { WorkflowResult(it) }
    }
    if (beat.failed) step.detail?.let { Text(it, type.body, color = colors.rose) }
}

@Composable
private fun ColumnScope.Ways(beat: WorkflowRow.Beat, connection: EnvironmentConnection, openPlace: (WorkflowPlace) -> (() -> Unit)?, close: () -> Unit) {
    val navigator = LocalNavigator.current
    beat.thread?.let(openPlace)?.let { open ->
        Button(if (beat.running) say(R.string.thread_watch_live) else say(R.string.thread_transcript), Modifier.fillMaxWidth().padding(top = 20.dp)) {
            close()
            open()
        }
    }
    beat.child?.let { child ->
        Button(say(R.string.thread_open_run), Modifier.fillMaxWidth().padding(top = 12.dp), tone = Tone.Quiet) {
            close()
            navigator.open(Route.WorkflowRun(connection.id, child.runId))
        }
    }
}
