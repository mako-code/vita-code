package dev.mako.vita.code.thread

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.StepTrack
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.OverCardHost
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.strand.LiveKind
import dev.mako.vita.code.ui.strand.LiveSign
import dev.mako.vita.code.ui.strand.of
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.TaskList
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.currentStep
import dev.mako.vita.protocol.endedEarly
import dev.mako.vita.protocol.failed
import dev.mako.vita.protocol.formatWorkDuration
import dev.mako.vita.protocol.running

/** The title follows the selected checklist even as the chat moves on to another request. */
internal fun State<FeedView>.stepsTitle(runId: String?): State<String> {
    val steps = say(R.string.thread_steps)
    val previous = say(R.string.thread_past_steps)
    return derivedStateOf {
        val feed = value
        val earlier = when (runId) {
            null, feed.tasks?.runId -> feed.earlierSteps
            else -> runId != feed.latest?.runId
        }
        if (earlier) previous else steps
    }
}

internal fun TaskList.countLabel(): String = say(R.string.thread_of_done, done, steps.size)

/** Tapping a previous turn always opens that turn's list, even if another run has already started. */
internal fun ThreadHost.openTasks(from: Origin? = null, runId: String? = null) {
    if (stepsCard.shown && stepsRun == runId) return stepsCard.close()
    stepsRun = runId
    stepsCard.open(from)
}

@Composable
internal fun StepsCard(host: ThreadHost, view: State<FeedView>) {
    DisposableEffect(host) { onDispose { host.stepsCard.close() } }
    if (!host.stepsCard.there) return
    val runId = host.stepsRun
    val title by remember(view, runId) { view.stepsTitle(runId) }
    OverCardHost(host.stepsCard, title, enough = 228.dp) {
        StepsPanel(view, title, runId, close = host.stepsCard::close)
    }
}

/** A plan has a stable place directly under the request. Tool visibility never hides it. */
@Composable
internal fun PlanRow(host: ThreadHost, plan: TaskList, live: Boolean, modifier: Modifier) {
    val origin = rememberOrigin(16.dp, 12.dp)
    PlanSummary(plan, live, modifier.padding(horizontal = 16.dp, vertical = 6.dp)
        .menuOrigin(origin).background(Vita.colors.raised, Shapes.tile)) {
        host.openTasks(origin, plan.runId)
    }
}

@Composable
internal fun PlanSummary(plan: TaskList, live: Boolean, modifier: Modifier, detail: String? = null, onClick: () -> Unit) {
    val colors = Vita.colors
    val accent = if (plan.finished || live) Vita.of(ThreadStatus.Working) else colors.muted
    Row(
        modifier.fillMaxWidth().touchRow(label = say(R.string.thread_show_all_steps), inset = 0.dp, onClick = onClick)
            .heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(if (plan.finished) Icons.Check else Icons.Steps, size = 19.dp, color = accent)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, itemVerticalAlignment = Alignment.CenterVertically) {
                Text(say(R.string.thread_steps), Vita.type.label, Modifier.padding(end = 10.dp))
                Text(plan.countLabel(), Vita.type.small, color = colors.muted)
            }
            if (detail != null) Text(detail, Vita.type.row, maxLines = 2)
            StepTrack(plan.done, plan.steps.size, live, steps = plan.steps)
        }
        Icon(Icons.Next, size = 16.dp, color = colors.faint)
    }
}

/** All entry points share this list. The header has its own Back row and height limit. */
@Composable
internal fun StepsPanel(
    view: State<FeedView>, title: String?, runId: String? = null,
    back: (() -> Unit)? = null, close: (() -> Unit)? = null,
) {
    val plan by remember(view, runId) { derivedStateOf {
        val feed = view.value
        if (runId == null) feed.tasks else feed.plans?.get(runId)
    } }
    val list = plan
    val stacked = LocalDensity.current.fontScale > 1.3f || LocalConfiguration.current.screenWidthDp < 360
    val live by remember(view, list) { derivedStateOf { list != null && view.value.activeSteps == list && !view.value.waitsForUser } }
    val colors = Vita.colors
    Column(Modifier.fillMaxWidth().heightIn(max = if (title == null) 380.dp else 452.dp)) {
        if (title != null) Row(
            Modifier.fillMaxWidth().padding(start = if (back == null) 24.dp else 6.dp, end = 8.dp, top = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (back != null) IconButton(Icons.Back, say(R.string.thread_back), onClick = back)
            Text(title, Vita.type.title, Modifier.weight(1f).semantics { heading() }, maxLines = 2)
            if (close != null) IconButton(Icons.Close, say(R.string.thread_close), tint = colors.muted, onClick = close)
        }
        if (list == null) return@Column Note(say(R.string.thread_no_steps_for_request))
        val progress = Modifier.padding(start = 24.dp, end = 24.dp, top = 4.dp, bottom = 10.dp)
        if (!stacked) Row(
            progress,
            horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            StepTrack(list.done, list.steps.size, live, Modifier.weight(1f), list.steps)
            Text(list.countLabel(), Vita.type.small, color = colors.muted)
        }
        key(list.runId) {
            val parts = remember(list, live) { taskParts(list.steps, live) }
            // A provider can reuse a step id. In that case let the list fall back to positions.
            val stepKey = remember(list) {
                val ids = HashSet<String>()
                if (list.steps.all { it.id.isNotBlank() && ids.add(it.id) }) ({ step: PlanStep -> "step:${step.id}" }) else null
            }
            val scroll = rememberLazyListState()
            var expanded by rememberSaveable { mutableStateOf(false) }
            // A long current step or explanation must scroll with the other steps on a short screen.
            LazyColumn(
                Modifier.weight(1f, fill = false).softEnds(colors.sheet, scroll, 12.dp),
                state = scroll, contentPadding = PaddingValues(bottom = 14.dp),
            ) {
                // On narrow screens and at large text sizes, leave the list enough room for both lines of a step.
                if (stacked) item(key = "progress", contentType = "progress") {
                    Column(progress, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(list.countLabel(), Vita.type.small, color = colors.muted)
                        StepTrack(list.done, list.steps.size, live, steps = list.steps)
                    }
                }
                parts.current?.let { step ->
                    item(key = "current", contentType = "current") {
                        if (live) Text(say(if (step.running) R.string.thread_detail_current_step else R.string.thread_detail_next_step),
                            Vita.type.label, Modifier.padding(start = 24.dp, top = 6.dp), color = Vita.of(ThreadStatus.Working))
                        TaskRow(step, live, stacked)
                    }
                }
                list.explanation?.takeIf { it.isNotBlank() }?.let { explanation -> item { Note(explanation) } }
                if (parts.done.isNotEmpty()) {
                    if (!list.finished) item(key = "completed", contentType = "completed") {
                        CompletedRow(parts.done.size, expanded) { expanded = !expanded }
                    }
                    if (expanded || list.finished) items(parts.done, key = stepKey) { TaskRow(it, live, stacked) }
                }
                items(parts.rest, key = stepKey) { TaskRow(it, live, stacked) }
            }
        }
    }
}

/** A list of steps as it is read: what goes on now or comes next, what is done, and the rest in its order, with what went wrong. */
internal class TaskParts(val current: PlanStep?, val done: List<PlanStep>, val rest: List<PlanStep>)

internal fun taskParts(steps: List<PlanStep>, live: Boolean): TaskParts {
    // When work stops, a pending item must not jump above the step that failed or was interrupted.
    val current = if (live) steps.currentStep() else null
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
private fun TaskRow(step: PlanStep, live: Boolean, stacked: Boolean) {
    val colors = Vita.colors
    val done = step.status == "completed"
    val failed = step.failed
    val duration = step.durationMs?.takeIf { done && it >= 1_000 }?.let(::formatWorkDuration)
    val showStatus = step.endedEarly || (step.running && !live)
    val words = say(when {
        done -> R.string.thread_done
        failed -> R.string.thread_failed
        step.endedEarly -> R.string.thread_stopped
        step.running && !live -> R.string.thread_step_last_progress
        step.running -> R.string.thread_in_progress
        else -> R.string.thread_not_started
    })
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 9.dp)
            .semantics(mergeDescendants = true) { if (!showStatus) stateDescription = words },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.width(17.dp).height(with(LocalDensity.current) { Vita.type.row.lineHeight.toDp() }), contentAlignment = Alignment.Center) {
            when {
                done -> Icon(Icons.Check, size = 17.dp, color = Vita.of(ThreadStatus.Working))
                step.running && live -> LiveSign(LiveKind.Works)
                failed -> Icon(Icons.Warning, size = 17.dp, color = colors.rose)
                step.endedEarly -> Icon(Icons.Close, size = 16.dp, color = colors.faint)
                else -> Spacer(Modifier.size(10.dp).drawBehind {
                    drawCircle(colors.faint, size.minDimension / 2 - 0.8.dp.toPx(), style = Stroke(1.6.dp.toPx()))
                    if (step.running) drawCircle(colors.muted, 2.dp.toPx())
                })
            }
        }
        Column(Modifier.weight(1f)) {
            Text(step.text, Vita.type.row, color = if (failed) colors.rose else if (done || step.endedEarly) colors.muted else colors.ink)
            if (showStatus) Text(words, Vita.type.small, color = colors.muted)
            if (stacked && duration != null) Text(duration, Vita.type.small, color = colors.faint)
        }
        if (!stacked && duration != null) Text(duration, Vita.type.small, Modifier.padding(top = 2.dp), color = colors.faint)
    }
}
