package dev.mako.vita.code.thread

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.LiveKind
import dev.mako.vita.code.ui.strand.LiveSign
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.formatWorkDuration
import dev.mako.vita.protocol.taskList
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/** The whole list, kept current while it is open. */
internal fun ThreadHost.openTasks() = navigator.sheet {
    val tasks by remember { states.map { it.taskList() }.distinctUntilChanged().flowOn(Dispatchers.Default) }.collectAsStateWithLifecycle(states.value.taskList())
    val now = tasks
    Panel(say(R.string.thread_steps), now?.let { say(R.string.thread_of_done, it.done, it.steps.size) }) {
        if (now == null) return@Panel Note(say(R.string.thread_when_the_agent_writes_itself_a))
        val parts = remember(now) { taskParts(now.steps) }
        // With everything done the list is all there is to see.
        var picked by rememberSaveable { mutableStateOf<Boolean?>(null) }
        val open = picked ?: (parts.current == null && parts.rest.isEmpty())
        parts.current?.let { step ->
            // It stays in sight above the list, and a long one leaves the list its room.
            Column(Modifier.heightIn(max = 168.dp).verticalScroll(rememberScrollState())) {
                Text(say(if (step.status == Running) R.string.thread_detail_current_step else R.string.thread_detail_next_step), Vita.type.small, Modifier.padding(horizontal = 24.dp), color = Vita.colors.teal)
                TaskRow(step, 24.dp)
            }
        }
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 8.dp)) {
            now.explanation?.takeIf { it.isNotBlank() }?.let { explanation -> item { Note(explanation) } }
            if (parts.done.isNotEmpty()) {
                item(key = "completed", contentType = "completed") { CompletedRow(parts.done.size, open) { picked = !open } }
                if (open) items(parts.done, key = { it.id }) { TaskRow(it, 24.dp) }
            }
            items(parts.rest, key = { it.id }) { TaskRow(it, 24.dp) }
        }
    }
}

private const val Running = "running"
private val wentWrong = setOf("failed", "error", "cancelled", "canceled")

/** A list of steps as it is read: what goes on now or comes next, what is done, and the rest in its order, with what went wrong. */
internal class TaskParts(val current: PlanStep?, val done: List<PlanStep>, val rest: List<PlanStep>)

internal fun taskParts(steps: List<PlanStep>): TaskParts {
    val current = steps.firstOrNull { it.status == Running } ?: steps.firstOrNull { it.status != "completed" && it.status !in wentWrong }
    val (done, rest) = steps.filter { it !== current }.partition { it.status == "completed" }
    return TaskParts(current, done, rest)
}

@Composable
private fun CompletedRow(count: Int, open: Boolean, onToggle: () -> Unit) {
    val turned by animateFloatAsState(if (open) 0f else -90f, Springs.spatial(), label = "completed")
    Row(
        Modifier.fillMaxWidth().touchRow(label = say(if (open) R.string.thread_hide_the_steps else R.string.thread_show_the_steps), onClick = onToggle).heightIn(min = 48.dp)
            .padding(horizontal = 24.dp).semantics(mergeDescendants = true) { stateDescription = say(if (open) R.string.thread_open_state else R.string.thread_closed_state) },
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Check, size = 17.dp, color = Vita.colors.muted)
        Text(many(R.plurals.thread_detail_completed_steps, count), Vita.type.label, Modifier.weight(1f, fill = false), color = Vita.colors.muted)
        Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = turned }, 16.dp, Vita.colors.faint)
    }
}

/** One step of the agent's own list. */
@Composable
internal fun TaskRow(step: PlanStep, inset: Dp = 12.dp) {
    val colors = Vita.colors
    val done = step.status == "completed"
    val running = step.status == Running
    val failed = step.status in wentWrong
    Row(
        Modifier.cardRow(inset + 29.dp).fillMaxWidth().padding(horizontal = inset, vertical = 9.dp).semantics(mergeDescendants = true) { stateDescription = if (done) say(R.string.thread_done) else if (running) say(R.string.thread_in_progress) else if (failed) say(R.string.thread_failed) else say(R.string.thread_not_started) },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(17.dp).height(with(LocalDensity.current) { Vita.type.row.lineHeight.toDp() }).semantics { contentDescription = "" }, contentAlignment = Alignment.Center) {
            if (done) Icon(Icons.Check, size = 17.dp, color = colors.muted)
            else if (running) LiveSign(LiveKind.Works)
            else if (failed) Icon(Icons.Warning, size = 17.dp, color = colors.rose)
            else Spacer(Modifier.size(9.dp).drawBehind { drawCircle(colors.faint, size.minDimension / 2 - 0.8.dp.toPx(), style = Stroke(1.6.dp.toPx())) })
        }
        Text(step.text, Vita.type.row, Modifier.weight(1f), color = if (done) colors.muted else if (failed) colors.rose else colors.ink)
        step.durationMs?.takeIf { done && it >= 1_000 }?.let { Text(formatWorkDuration(it), Vita.type.small, Modifier.padding(top = 2.dp), color = colors.faint) }
    }
}
