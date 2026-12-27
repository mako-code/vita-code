package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.motion.Pulse
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.WorkflowNode
import dev.mako.vita.protocol.WorkflowQuestion
import dev.mako.vita.protocol.WorkflowRow
import dev.mako.vita.protocol.answer
import dev.mako.vita.protocol.now
import dev.mako.vita.protocol.summary
import dev.mako.vita.protocol.withdrawal
import dev.mako.vita.protocol.workflowOneLine
import dev.mako.vita.protocol.workflowResultLines
import dev.mako.vita.protocol.workflowStepTime

internal enum class StepTone { Working, Input, Quiet, Done, Failed, Ended }

/** Which lines run beside a row. The stem links every step. A branch leaves it for steps that ran at the same time. */
@Immutable
internal data class Rail(val above: Boolean, val below: Boolean, val branch: Branch? = null) {
    enum class Branch { Only, First, Middle, Last }
}

/** One line of a run's story, ready to be drawn. */
@Immutable
internal data class TimelineLine(
    val key: String,
    val rail: Rail,
    val tone: StepTone,
    val name: String,
    /** What came of it, or what it is doing. */
    val aside: String? = null,
    val asideTone: StepTone? = null,
    val time: String? = null,
    /** Bookkeeping, shown as a pill. */
    val quick: Boolean = false,
    /** The step a tap opens. */
    val opens: String? = null,
    val question: WorkflowQuestion? = null,
    val pause: Boolean = false,
    /** How many steps it stands for. */
    val steps: Int = 1,
)

private fun waits(beat: WorkflowRow.Beat) = beat.kind == "sleep" || beat.kind == "wait" || beat.kind == "queue"

/** The run as it went, read top to bottom. [session] is this phone's own, so its answers read as yours. */
internal fun timelineOf(node: WorkflowNode, rows: List<WorkflowRow>, session: String?, pausedAt: WorkflowRow.Beat?): List<TimelineLine> {
    val run = node.run
    val asked = HashSet<String>()
    fun questionOf(beat: WorkflowRow.Beat) =
        if (beat.kind == "ask" && beat.running) node.questions.find { it.name == beat.name }?.also { asked += it.name } else null

    fun tone(beat: WorkflowRow.Beat) = when {
        beat.failed -> StepTone.Failed
        !beat.running -> StepTone.Done
        beat.kind == "ask" -> StepTone.Input
        waits(beat) -> StepTone.Quiet
        else -> StepTone.Working
    }

    fun aside(beat: WorkflowRow.Beat, question: WorkflowQuestion?): String? {
        val step = beat.step
        if (beat.failed) return workflowOneLine(step.detail ?: say(R.string.thread_failed))
        if (beat.running) return when (beat.kind) {
            "ask" -> if (question == null) null else say(R.string.thread_needs_you)
            "agent" -> say(R.string.thread_working)
            "sleep" -> say(R.string.thread_sleeping)
            "wait" -> say(R.string.thread_waiting)
            "queue" -> (step.ahead ?: 0).let { if (it == 0) say(R.string.thread_queued_next_in_line) else many(R.plurals.thread_queued_ahead, it) }
            "run" -> node.children.find { it.run.runId == beat.child?.runId }?.now() ?: say(R.string.thread_under_way)
            else -> say(R.string.thread_under_way)
        }
        return when (beat.kind) {
            "agent" -> step.summary().said?.let(::workflowOneLine)
            "ask" -> step.answer.let { answer ->
                when {
                    answer == null -> step.withdrawal?.let { say(R.string.thread_withdrawn_by_2, it.by) } ?: say(R.string.thread_nobody_answered)
                    answer.session != null && answer.session == session -> say(R.string.thread_you_answered, answer.choice)
                    else -> answer.by?.let { say(R.string.thread_answered_3, it, answer.choice) } ?: say(R.string.thread_answered_2, answer.choice)
                }
            }
            "run" -> node.children.find { it.run.runId == beat.child?.runId }?.now()
            "step" -> workflowResultLines(step.result).firstOrNull()?.text
            else -> null
        }?.ifBlank { null }
    }

    fun line(beat: WorkflowRow.Beat, branch: Rail.Branch? = null): TimelineLine {
        val question = questionOf(beat)
        val tone = tone(beat)
        return TimelineLine(
            "step:${beat.name}", Rail(above = true, below = true, branch), tone, beat.child?.title ?: beat.name, aside(beat, question),
            tone.takeIf { it == StepTone.Input || it == StepTone.Failed || it == StepTone.Working },
            if (beat.running) null else workflowStepTime(beat.endMs - beat.startMs), opens = beat.name, question = question, pause = beat == pausedAt,
        )
    }

    val lines = ArrayList<TimelineLine>()
    for (row in rows) when (row) {
        is WorkflowRow.Beat -> lines += line(row)
        is WorkflowRow.Quick -> {
            val names = row.steps.map { it.name }
            lines += TimelineLine(
                "quick:${names.first()}", Rail(above = true, below = true), StepTone.Done,
                if (names.size <= 2) names.joinToString(" · ") else many(R.plurals.thread_names_and_more, names.size - 2, names.take(2).joinToString(" · ")),
                time = workflowStepTime(maxOf(0, row.endMs - row.startMs)), quick = true, opens = names.first(), steps = names.size,
            )
        }
        is WorkflowRow.Together -> {
            val running = row.beats.filter { it.running }
            val working = running.any { !waits(it) }
            val tones = row.beats.map(::tone)
            lines += TimelineLine(
                "together:${row.beats.first().name}", Rail(above = true, below = true),
                when {
                    StepTone.Input in tones -> StepTone.Input
                    working -> StepTone.Working
                    running.isNotEmpty() -> StepTone.Quiet
                    StepTone.Failed in tones -> StepTone.Failed
                    else -> StepTone.Done
                },
                many(R.plurals.thread_in_parallel, row.beats.size), if (working) many(R.plurals.thread_running, running.size) else null, StepTone.Working.takeIf { working },
                if (running.isEmpty()) workflowStepTime(row.endMs - row.startMs) else null,
            )
            row.beats.forEachIndexed { index, beat ->
                lines += line(beat, if (row.beats.size == 1) Rail.Branch.Only else if (index == 0) Rail.Branch.First else if (index == row.beats.lastIndex) Rail.Branch.Last else Rail.Branch.Middle)
            }
        }
    }
    val rail = Rail(above = true, below = true)
    for (question in node.questions) if (question.name !in asked) {
        lines += TimelineLine("question:${question.name}", rail, StepTone.Input, question.name, say(R.string.thread_needs_you), StepTone.Input, question = question)
    }
    if (run.status == "paused" && pausedAt == null) lines += TimelineLine("pause", rail, StepTone.Failed, say(R.string.thread_paused), pause = true)
    // A finished run needs no closing line. One that stopped another way says how.
    val ended = run.endedAt != null
    if (ended && run.status != "completed") {
        val how = when (run.status) { "stopped" -> say(R.string.thread_stopped); "skipped" -> say(R.string.thread_skipped); else -> say(R.string.thread_cancelled) }
        lines += TimelineLine("end", rail, StepTone.Ended, how, run.detail?.trim()?.ifEmpty { null })
    }
    if (lines.isEmpty()) return lines
    lines[0] = lines[0].let { it.copy(rail = it.rail.copy(above = false)) }
    if (ended) lines[lines.lastIndex] = lines.last().let { it.copy(rail = it.rail.copy(below = false)) }
    return lines
}

/** How far a run is, by its own steps. The line above parallel steps only sums them up and is none itself. */
internal data class RunProgress(val done: Int, val open: Int, val failed: Int, /** The line of the first step that went wrong. */ val failure: Int?)

internal fun progressOf(lines: List<TimelineLine>): RunProgress {
    var done = 0
    var open = 0
    var failed = 0
    var failure: Int? = null
    for ((at, line) in lines.withIndex()) {
        if (line.opens == null) continue
        when (line.tone) {
            StepTone.Done -> done += line.steps
            StepTone.Failed -> { failed++; if (failure == null) failure = at }
            StepTone.Working, StepTone.Input, StepTone.Quiet -> open++
            StepTone.Ended -> Unit
        }
    }
    return RunProgress(done, open, failed, failure)
}

/** Stays at the top while the steps go by below it. */
@Composable
internal fun ProgressHeader(progress: RunProgress, modifier: Modifier = Modifier, onFailure: (() -> Unit)?) {
    val colors = Vita.colors
    val type = Vita.type.label.copy(fontFeatureSettings = "tnum")
    Row(modifier.fillMaxWidth().background(colors.ground).padding(start = Margin, end = 12.dp, top = 10.dp).heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        FlowRow(Modifier.weight(1f).padding(vertical = 4.dp).semantics(mergeDescendants = true) { }, horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (progress.failed > 0) Text(many(R.plurals.thread_detail_steps_failed, progress.failed), type, color = colors.rose)
            if (progress.open > 0) Text(many(R.plurals.thread_detail_steps_open, progress.open), type, color = colors.iris)
            Text(many(R.plurals.thread_detail_steps_done, progress.done), type, color = colors.muted)
        }
        if (onFailure != null) Word(say(R.string.thread_detail_jump_failure), onClick = onFailure)
    }
}

private val Margin = 24.dp
private val MarkRoom = 20.dp
private val BranchIndent = 28.dp
private val TopPad = 12.dp

/** Where the text of a line begins, for what stands under it. */
internal fun textInset(line: TimelineLine): Dp = Margin + MarkRoom + 12.dp + if (line.rail.branch != null) BranchIndent else 0.dp

@Composable
internal fun TimelineLineRow(line: TimelineLine, modifier: Modifier = Modifier, onOpen: (String) -> Unit, below: (@Composable () -> Unit)? = null) {
    val colors = Vita.colors
    val type = Vita.type
    val firstLine = with(LocalDensity.current) { type.row.lineHeight.toDp() }
    val center = TopPad + firstLine / 2
    val opens = line.opens
    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().then(if (opens == null) Modifier.semantics(mergeDescendants = true) { } else Modifier.touchRow(label = say(R.string.thread_open_step)) { onOpen(opens) })
                .drawBehind { rail(line.rail, center.toPx(), colors.line, continues = below != null) }
                .heightIn(min = 48.dp)
                .padding(start = Margin + if (line.rail.branch != null) BranchIndent else 0.dp, end = Margin, top = TopPad, bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(Modifier.width(MarkRoom).height(firstLine), contentAlignment = Alignment.Center) { StepMark(line) }
            Column(Modifier.weight(1f)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) {
                        if (line.quick) {
                            Text(line.name, type.small, Modifier.background(colors.lifted, Shapes.mark).padding(horizontal = 10.dp, vertical = 3.dp), color = colors.muted, maxLines = 2)
                        } else {
                            Text(line.name, type.row, color = if (line.tone == StepTone.Done || line.tone == StepTone.Quiet) colors.ink.copy(alpha = 0.86f) else colors.ink, maxLines = 2)
                        }
                    }
                    line.time?.let { Text(it, type.small.copy(fontFeatureSettings = "tnum"), Modifier.padding(top = 3.dp), color = colors.muted, maxLines = 1) }
                }
                line.aside?.let { Text(it, type.small, Modifier.padding(top = 1.dp), color = line.asideTone?.let { tone -> stepColor(tone) } ?: colors.muted, maxLines = 2) }
            }
        }
        if (below != null) {
            Box(Modifier.fillMaxWidth().drawBehind { railBeside(line.rail, colors.line) }.padding(start = textInset(line), end = 12.dp, top = 2.dp, bottom = 14.dp)) { below() }
        }
    }
}

@Composable
private fun stepColor(tone: StepTone): Color = when (tone) {
    StepTone.Working -> Vita.colors.iris
    StepTone.Input -> Vita.asks
    StepTone.Failed -> Vita.colors.rose
    else -> Vita.colors.muted
}

@Composable
private fun StepMark(line: TimelineLine) {
    val size = if (line.rail.branch != null) 13.dp else 17.dp
    val state = when (line.tone) {
        StepTone.Working -> say(R.string.thread_working)
        StepTone.Input -> say(R.string.thread_needs_you)
        StepTone.Quiet -> say(R.string.thread_waiting)
        StepTone.Done -> say(R.string.thread_done)
        StepTone.Failed -> say(R.string.thread_failed)
        StepTone.Ended -> say(R.string.thread_ended)
    }
    Box(Modifier.semantics { stateDescription = state }) {
        when (line.tone) {
            StepTone.Working -> Pulse(ThreadStatus.Working, size = size)
            StepTone.Input -> Pulse(ThreadStatus.Input, size = size)
            StepTone.Failed -> Pulse(ThreadStatus.Failed, size = size)
            StepTone.Quiet -> Pulse(ThreadStatus.Ready, size = size)
            StepTone.Done -> Icon(Icons.Check, Modifier.clearAndSetSemantics { }.graphicsLayer { alpha = 0.9f }, size = size, color = Vita.colors.faint)
            StepTone.Ended -> Icon(Icons.Close, Modifier.clearAndSetSemantics { }, size = size, color = Vita.colors.faint)
        }
    }
}

private fun DrawScope.along(x: Dp): Float = x.toPx().let { if (layoutDirection == LayoutDirection.Rtl) size.width - it else it }

/** The lines leave room around the mark, so that it stands free. */
private fun DrawScope.rail(rail: Rail, center: Float, color: Color, continues: Boolean) {
    val width = 1.5.dp.toPx()
    val stem = along(Margin + MarkRoom / 2)
    fun line(x: Float, from: Float, to: Float) = drawLine(color, Offset(x, from), Offset(x, to), width, StrokeCap.Round)
    val branch = rail.branch
    if (branch == null) {
        val gap = 13.dp.toPx()
        if (rail.above) line(stem, 0f, center - gap)
        if (rail.below || continues) line(stem, center + gap, size.height)
        return
    }
    line(stem, 0f, size.height)
    val x = along(Margin + MarkRoom / 2 + BranchIndent)
    val gap = 10.dp.toPx()
    if (branch == Rail.Branch.First || branch == Rail.Branch.Only) curve(color, width, Offset(stem, 0f), Offset(x, center - gap)) else line(x, 0f, center - gap)
    if (branch == Rail.Branch.First || branch == Rail.Branch.Middle || continues) line(x, center + gap, size.height)
    else curve(color, width, Offset(x, center + gap), Offset(stem, size.height))
}

private fun DrawScope.railBeside(rail: Rail, color: Color) {
    val width = 1.5.dp.toPx()
    val stem = along(Margin + MarkRoom / 2)
    if (rail.below || rail.branch != null) drawLine(color, Offset(stem, 0f), Offset(stem, size.height), width)
    val x = along(Margin + MarkRoom / 2 + BranchIndent)
    when (rail.branch) {
        null -> Unit
        Rail.Branch.First, Rail.Branch.Middle -> drawLine(color, Offset(x, 0f), Offset(x, size.height), width)
        else -> {
            val turn = size.height - 20.dp.toPx()
            drawLine(color, Offset(x, 0f), Offset(x, turn), width)
            curve(color, width, Offset(x, turn), Offset(stem, size.height))
        }
    }
}

private fun DrawScope.curve(color: Color, width: Float, from: Offset, to: Offset) {
    val middle = (from.y + to.y) / 2
    drawPath(Path().apply { moveTo(from.x, from.y); cubicTo(from.x, middle, to.x, middle, to.x, to.y) }, color, style = Stroke(width, cap = StrokeCap.Round))
}
