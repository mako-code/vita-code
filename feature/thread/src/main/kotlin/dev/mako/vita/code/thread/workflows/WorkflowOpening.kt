package dev.mako.vita.code.thread

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.highlight
import dev.mako.vita.code.ui.motion.Pulse
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.RuntimeSubagent
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.WorkflowMessage
import dev.mako.vita.protocol.resolveWorkflowOpening
import dev.mako.vita.protocol.subagentCardDetail
import dev.mako.vita.protocol.subagentCardPreview
import dev.mako.vita.protocol.subagentStatusLabel
import dev.mako.vita.protocol.subagentTitle
import dev.mako.vita.protocol.workflowOpeningHeadline
import dev.mako.vita.protocol.workflowOpeningParentThreadId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

private const val FoldedScriptLines = 10

private fun ThreadState.firstPrompt(): List<WorkflowMessage> =
    listOfNotNull(messages.firstOrNull { it.role == "user" }?.let { WorkflowMessage(it.id, it.role, it.text, it.workflowScript) })

/** The id of the message that holds the script a workflow's own thread opens with. Null in every other thread. */
fun workflowOpeningOf(state: ThreadState): String? = resolveWorkflowOpening(state.thread, state.firstPrompt(), null)?.messageId

/** What that workflow is called. */
internal fun workflowTitle(state: ThreadState): String? = resolveWorkflowOpening(state.thread, state.firstPrompt(), null)?.let { workflowOpeningHeadline(it).title }

/** What a workflow is about to do, in place of the script it was sent as. */
@Composable
fun WorkflowOpening(host: ThreadHost, item: TurnItem, modifier: Modifier = Modifier) {
    val state = host.states.value
    val prompt = remember(item.messageId, item.text) { listOf(WorkflowMessage(item.messageId ?: item.id, "user", item.text.orEmpty(), item.workflowScript)) }
    val parentId = remember(state.thread, prompt) { workflowOpeningParentThreadId(state.thread, prompt) }
    // Only the parent thread knows the phases and who works in them.
    val agents by remember(host, parentId) {
        if (parentId == null) flowOf(null)
        else host.connection.thread(parentId).map { parent -> if (parent.sequence < 0) null else parent.subagents }.distinctUntilChanged().flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(null)
    val opening = remember(state.thread, prompt, agents) { resolveWorkflowOpening(state.thread, prompt, agents) } ?: return
    val headline = remember(opening, LocalConfiguration.current.locales) { workflowOpeningHeadline(opening) }
    val colors = Vita.colors
    val type = Vita.type
    Column(modifier.fillMaxWidth().padding(vertical = 12.dp).animateContentSize(Springs.spatial())) {
        Column(Modifier.semantics(mergeDescendants = true) { heading() }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(say(R.string.thread_workflow_started), type.small, Modifier.weight(1f), color = colors.muted)
                ChatTime(item.startedAt ?: item.updatedAt, clockOnly = true)
            }
            Text(headline.title, type.title, maxLines = 2)
            headline.description?.let { Text(it, type.body, color = colors.muted) }
            headline.agents?.let { Text(it, type.small.copy(fontFeatureSettings = "tnum"), color = colors.muted) }
        }
        val group = opening.group
        group?.phases.orEmpty().filter { it.members.isNotEmpty() }.forEach { phase ->
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 2.dp).semantics(mergeDescendants = true) { heading() }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(phase.title, type.label, Modifier.weight(1f), color = colors.muted)
                Text(say(R.string.thread_of, phase.settledCount, phase.members.size), type.small.copy(fontFeatureSettings = "tnum"), color = colors.muted)
            }
            phase.members.forEach { WorkflowMember(host, it) }
        }
        group?.unphasedMembers.orEmpty().takeIf { it.isNotEmpty() }?.let { others ->
            Column(Modifier.padding(top = 12.dp)) { others.forEach { WorkflowMember(host, it) } }
        }
        Script(opening.script.trimEnd(), Modifier.padding(top = 18.dp))
    }
}

/** One agent of a workflow, leading to its own thread. */
@Composable
internal fun WorkflowMember(host: ThreadHost, member: RuntimeSubagent) {
    val colors = Vita.colors
    val threadId = member.childThreadId
    val title = remember(member.title, LocalConfiguration.current.locales) { subagentTitle(member.title, "") }
    val status = pulseOf(member.status)
    val word = subagentStatusLabel(member.status).let { if (member.cached) say(R.string.thread_agent_cached, it) else it }
    val detail = remember(member) { if (member.status == "failed") subagentCardDetail(member.error) else subagentCardPreview(member.status, member.result, member.progress) }
    Row(
        Modifier.fillMaxWidth()
            .then(if (threadId == null) Modifier else Modifier.touchRow(label = say(R.string.thread_open_this_agents_thread), inset = (-8).dp) { host.navigator.open(Route.Thread(host.environmentId, threadId, title)) })
            .heightIn(min = 48.dp).padding(vertical = 8.dp).semantics(mergeDescendants = true) { contentDescription = listOfNotNull(title, word, detail).joinToString(", ") },
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Pulse(status, Modifier.padding(top = 3.dp), size = 16.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, Vita.type.row, maxLines = 2)
            if (detail != null) Text(detail, Vita.type.small, color = if (member.status == "failed") colors.rose else colors.muted, maxLines = 2)
        }
        if (member.cached) Text(ThreadWords.current.cached(), Vita.type.small, Modifier.padding(top = 2.dp), color = colors.muted)
        else Elapsed(host, member.startedAt, member.completedAt, isRunning(member.status), Modifier.padding(top = 2.dp))
    }
}

@Composable
private fun Script(script: String, modifier: Modifier) {
    val colors = Vita.colors
    val lines = remember(script) { script.split('\n') }
    var open by rememberSaveable { mutableStateOf(false) }
    val folds = lines.size > FoldedScriptLines
    val shown = remember(script, open) { if (folds && !open) lines.take(FoldedScriptLines).joinToString("\n") else script }
    val colored by produceState(AnnotatedString(shown), shown, colors) { value = withContext(Dispatchers.Default) { highlight(shown, "javascript", colors) } }
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().background(colors.raised, Shapes.tile).horizontalScroll(rememberScrollState()).padding(14.dp)) {
            BasicText(if (colored.text == shown) colored else AnnotatedString(shown), style = Vita.type.code.copy(color = colors.ink), softWrap = false)
        }
        if (folds) Row(Modifier.touchRow(inset = (-8).dp) { open = !open }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (open) say(R.string.thread_show_less) else many(R.plurals.thread_show_all_lines, lines.size), Vita.type.label, color = colors.muted)
        }
    }
}
