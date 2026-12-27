package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.ChatAccess
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.confirm
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.WorkflowNode
import dev.mako.vita.protocol.WorkflowQuestion
import dev.mako.vita.protocol.WorkflowRow
import dev.mako.vita.protocol.WorkflowRun
import dev.mako.vita.protocol.answer
import dev.mako.vita.protocol.beats
import dev.mako.vita.protocol.pausedAt
import dev.mako.vita.protocol.standing
import dev.mako.vita.protocol.workflowResultLines
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A run of fewer lines is seen as a whole. */
private const val WorthASummary = 5

/** One run read from top to bottom: what each agent said, the question it asks, how it ended. */
@Composable
fun WorkflowRunScreen(route: Route.WorkflowRun) {
    val navigator = LocalNavigator.current
    val connection = LocalGraph.current.environments.find(route.environmentId)
    if (connection == null) {
        Page(say(R.string.thread_workflow_run), navigator::back) {
            item { Empty(say(R.string.thread_not_on_this_phone), say(R.string.thread_pair_with_the_computer_this_run), action = say(R.string.thread_add_a_computer)) { navigator.open(Route.Pair()) } }
        }
        return
    }
    val access = connection.chatAccess.collectAsStateWithLifecycle().value
    if (access == null) {
        Page(say(R.string.thread_workflow_run), navigator::back) {
            item {
                Empty(
                    say(R.string.thread_could_not_read_this_run), say(R.string.thread_workflow_read_access, connection.saved.label),
                    action = say(R.string.thread_open_connection),
                ) { navigator.open(Route.Environment(connection.id)) }
            }
        }
        return
    }
    key(access, route.runId) {
        val (tries, retry) = rememberTries()
        val view by remember(tries) { connection.workflowRun(route.runId, access) }.collectAsStateWithLifecycle(WorkflowRunView())
        val node = view.node
        if (node == null) Unread(connection, view, retry) else Run(connection, node, view, access)
    }
}

@Composable
private fun Unread(connection: EnvironmentConnection, view: WorkflowRunView, retry: () -> Unit) {
    val online = isOnline(connection)
    Page(say(R.string.thread_workflow_run), LocalNavigator.current::back) {
        item {
            when {
                view.error != null -> Empty(say(R.string.thread_could_not_read_this_run), view.error, action = say(R.string.thread_try_again), onAction = retry)
                view.settled -> Empty(say(R.string.thread_no_such_run), say(R.string.thread_no_longer_has_it, connection.saved.label))
                !online -> Empty(say(R.string.thread_is_offline, connection.saved.label), say(R.string.thread_the_run_shows_here_once_the))
                else -> Waiting { RunSkeleton() }
            }
        }
    }
}

/** Shows [content] only when loading takes long enough to notice. */
@Composable
internal fun Waiting(content: @Composable () -> Unit) {
    var late by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        delay(150)
        late = true
    }
    if (late) content()
}

@Composable
private fun RunSkeleton() {
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        listOf(0.5f, 0.7f, 0.4f, 0.6f).forEach { share ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Skeleton(Modifier.size(20.dp))
                Skeleton(Modifier.fillMaxWidth(share).height(20.dp))
            }
        }
    }
}

@Composable
private fun Run(connection: EnvironmentConnection, node: WorkflowNode, view: WorkflowRunView, access: ChatAccess) {
    val session = access.sessionId
    val navigator = LocalNavigator.current
    val run = node.run
    val rows = view.rows
    val now = rememberMinute()
    val act = rememberWorkflowActs(connection)
    val online = isOnline(connection)
    val may = mayOperate(connection)
    val abroad = remember(rows, node.questions) {
        rows?.beats().orEmpty().any { it.step.environmentId != null } || node.questions.any { it.thread?.environmentId != null }
    }
    val openPlace = rememberPlaceOpener(connection, abroad)
    val pausedAt = remember(rows, run.status) { rows?.pausedAt(run.status) }
    val lines = remember(rows, node, session, pausedAt) { rows?.let { timelineOf(node, it, session, pausedAt) } }
    val reasons = remember { mutableStateMapOf<String, QuestionReason>() }
    val latest = rememberUpdatedState(view)

    val question: @Composable (WorkflowQuestion, Boolean) -> Unit = { asked, alone ->
        // A step asked again is a new question, so what was typed for the last one does not follow.
        val key = "${asked.name}:${asked.askedAt}"
        WorkflowQuestionCard(
            asked, connection, act, reasons[key], { reasons[key] = it }, openPlace, askedAgo = if (alone) agoWords(asked.askedAt, now) else null,
        )
    }
    val pause: @Composable () -> Unit = {
        PauseCard(run, enabled = online && may && !act.busy) { act.run { connection.call("workflows.resume", buildJsonObject { put("runId", run.runId) }) } }
    }
    fun openStep(name: String) = navigator.sheet { close -> WorkflowStepSheet(name, latest.value, access, connection, openPlace, close) }

    val progress = remember(lines) { lines?.let(::progressOf) }
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val head = remember { intArrayOf(0) }

    Page(run.title, navigator::back, state = list) {
        item(key = "facts") { RunFacts(node, connection, now) }
        if (!online) item(key = "offline") {
            Text(say(R.string.thread_is_offline_this_is_what_was, connection.saved.label), Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 8.dp), color = Vita.colors.muted)
        }
        if (lines == null) {
            // What waits on a person comes with the run and not with its steps, so it can be answered at once.
            if (run.status == "paused") item(key = "pause") { Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { pause() } }
            items(node.questions, key = { "question:${it.name}" }) { Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) { question(it, true) } }
            item(key = "steps") {
                if (view.error != null) Text(view.error, Vita.type.small, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Vita.colors.rose)
                else if (online) Waiting { Column(Modifier.padding(top = 16.dp)) { RunSkeleton() } }
            }
        } else {
            if (progress != null && lines.size >= WorthASummary) stickyHeader(key = "progress", contentType = "progress") {
                // The title, the facts, the line about the connection and this one stand before the first step.
                val before = if (online) 3 else 4
                ProgressHeader(progress, Modifier.onSizeChanged { head[0] = it.height }, onFailure = progress.failure?.let { at ->
                    { scope.launch { list.animateScrollToItem(before + at, -head[0]) }; Unit }
                })
            }
            items(lines, key = { it.key }, contentType = { if (it.question != null || it.pause) "card" else "line" }) { line ->
                val below: (@Composable () -> Unit)? = when {
                    line.question != null -> ({ question(line.question, false) })
                    line.pause -> pause
                    else -> null
                }
                TimelineLineRow(line, Modifier.animateItem(Springs.settle(), Springs.spatial(), null), { openStep(it) }, below)
            }
            if (lines.isEmpty()) item(key = "nothing") {
                Text(if (run.endedAt == null) say(R.string.thread_its_first_step_has_not_started) else say(R.string.thread_it_ended_without_a_step), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), color = Vita.colors.muted)
            }
        }
        if (run.status == "completed") item(key = "result") { RunResult(view, rows.orEmpty()) }
        if (run.endedAt == null && may) item(key = "cancel") {
            Text(
                say(R.string.thread_cancel_run), Vita.type.label,
                Modifier.padding(top = 20.dp).fillMaxWidth().touchRow(online && !act.busy) {
                    navigator.confirm(say(R.string.thread_cancel_this_run), say(R.string.thread_its_agents_stop_and_the_run), say(R.string.thread_cancel_run)) {
                        act.run { connection.call("workflows.cancel", buildJsonObject { put("runId", run.runId) }) }
                    }
                }.heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 14.dp),
                color = if (!online || act.busy) Vita.colors.faint else Vita.colors.rose,
            )
        }
    }
}

@Composable
private fun RunFacts(node: WorkflowNode, connection: EnvironmentConnection, now: Long) {
    val run = node.run
    val standing = node.standing()
    Column(Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkflowMark(run.workflow)
            Text(say(R.string.thread_started, run.workflow, agoWords(run.startedAt, now)), Vita.type.small, Modifier.weight(1f), color = Vita.colors.muted, maxLines = 2)
            Text(standing.word, Vita.type.label, color = toneColor(standing.tone), maxLines = 1)
        }
        run.subject?.let { WorkflowAbout(it, connection, Modifier.heightIn(min = 48.dp), maxLines = 2) }
    }
}

@Composable
private fun PauseCard(run: WorkflowRun, enabled: Boolean, onResume: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(Vita.colors.raised, Shapes.card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(run.detail ?: say(R.string.thread_a_step_failed), Vita.type.body)
        Text(
            when {
                run.retired -> say(R.string.thread_it_cannot_go_on_until_its)
                run.resumesAt == null -> say(R.string.thread_it_waits_for_you_to_resume)
                else -> say(R.string.thread_it_tries_again_by_itself_or)
            },
            Vita.type.small, color = Vita.colors.muted,
        )
        Button(say(R.string.thread_resume_now), Modifier.fillMaxWidth().padding(top = 4.dp), enabled = enabled && !run.retired, onClick = onResume)
    }
}

/** What came of the run, unless it only repeats the last answer. */
@Composable
private fun RunResult(view: WorkflowRunView, rows: List<WorkflowRow>) {
    val run = view.node?.run ?: return
    val lines = remember(view) { workflowResultLines(view.detail?.run?.result ?: run.result) }
    val answered = remember(rows) { rows.beats().lastOrNull { it.kind == "ask" && it.step.status == "completed" }?.step?.answer }
    if (lines.isEmpty() || lines.size == 1 && answered != null && lines[0].value == answered.choice) return
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 24.dp)) {
        Text(say(R.string.thread_result), Vita.type.label, color = Vita.colors.muted)
        Spacer(Modifier.height(10.dp))
        WorkflowResult(lines)
    }
}
