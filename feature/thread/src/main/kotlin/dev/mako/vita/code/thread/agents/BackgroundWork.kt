package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.cardRow
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.highlight
import dev.mako.vita.code.ui.motion.Pulse
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.subagentStatusLabel
import dev.mako.vita.protocol.BackgroundEntry
import dev.mako.vita.protocol.ChildAsk
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.PullWatch
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.backgroundEntries
import dev.mako.vita.protocol.commandDisplayText
import dev.mako.vita.protocol.commandHighlightLanguage
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.pullFacts
import dev.mako.vita.protocol.pullWatches
import dev.mako.vita.protocol.pulls
import dev.mako.vita.protocol.str
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

@Immutable
private data class WorkNow(val agents: List<WorkAgent>, val commands: List<BackgroundEntry>, val watches: List<PullWatch>) {
    val empty: Boolean get() = agents.isEmpty() && commands.isEmpty() && watches.isEmpty()
}

@Immutable
private data class WorkAgent(val id: String, val sentence: AgentSentence, val ask: ChildAsk?)

private fun workOf(environmentId: String, shell: ThreadShell?, items: List<TurnItem>, now: AgentsNow?, asks: List<ChildAsk>): WorkNow {
    val tasks = shell?.pendingBackgroundTasks.orEmpty()
    val (agents, commands) = backgroundEntries(tasks, items).partition { it.task.kind == "subagent" }
    return WorkNow(
        agents.map { entry ->
            val item = entry.item?.takeIf { it.type == "subagent" }
            val place = placeOf(environmentId, entry.childThreadId, item?.remoteChild)
            val sentence = item?.let { agentSentence(environmentId, it, now?.forItem(it)) } ?: AgentSentence(entry.task.label, say(R.string.thread_agent_works, entry.task.label), subagentStatusLabel("running"), ThreadStatus.Working, true, null, null, place)
            WorkAgent(entry.task.taskId, sentence.copy(place = place), asks.find { it.key == place?.key })
        }.sortedBy { it.ask == null },
        commands, pullWatches(tasks, shell?.pulls.orEmpty()),
    )
}

/** Raises what still runs after the agent's turn: agents, commands and watched pull requests. */
fun ThreadHost.openBackgroundWork() = navigator.sheet { close ->
    val work by remember {
        combine(parts.shell, states.map { it.items }.distinctUntilChanged { a, b -> a === b }, parts.agents, parts.asks) { shell, items, now, asks -> workOf(environmentId, shell, items, now, asks) }
            .distinctUntilChanged().flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(null)
    val link by connection.link.collectAsStateWithLifecycle()
    var all by rememberSaveable { mutableStateOf(true) }
    Panel(say(R.string.thread_background_work), if (link == Link.Online) null else say(R.string.thread_isnt_connected_this_is_how_it, machine)) {
        val now = work ?: return@Panel LoadingRows(2)
        if (now.empty) return@Panel Note(say(R.string.thread_nothing_running_in_the_background))
        val repositories = remember(now.watches) { now.watches.mapTo(HashSet()) { it.link?.repository }.size > 1 }
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 8.dp)) {
            val (waiting, running) = now.commands.partition { it.task.needsUserAction }
            if (waiting.isNotEmpty()) item("waiting") { Section(say(R.string.thread_needs_you)) }
            items(waiting, key = { "work:${it.task.taskId}" }) { Command(this@openBackgroundWork, it) }
            if (now.agents.isNotEmpty()) item("agents") { Section(say(R.string.thread_subagents)) }
            items(now.agents, key = { "agent:${it.id}" }) { agent ->
                WorkAgentRow(this@openBackgroundWork, agent) { place ->
                    close()
                    openPlace(place, agent.sentence.title)
                }
            }
            if (running.isNotEmpty() && (now.agents.isNotEmpty() || waiting.isNotEmpty())) item("commands") { Section(say(R.string.thread_commands)) }
            items(running, key = { "work:${it.task.taskId}" }) { Command(this@openBackgroundWork, it) }
            if (now.watches.isNotEmpty()) item("watches") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Section(many(R.plurals.thread_watching_pulls, now.watches.size), Modifier.weight(1f))
                    if (now.watches.size > 3) Word(if (all) say(R.string.thread_show_less) else many(R.plurals.thread_show_more, now.watches.size - 3), Modifier.padding(end = 12.dp), Vita.colors.muted) { all = !all }
                }
            }
            items(if (all) now.watches else now.watches.take(3), key = { "watch:${it.task.taskId}" }) { watch ->
                WatchRow(watch, repositories) { link ->
                    close()
                    navigator.open(Route.PullRequest(environmentId, link.projectId ?: shell?.projectId.orEmpty(), link.repository, link.number, link.snapshot?.title.orEmpty(), link.host, link.url))
                }
            }
        }
    }
}

@Composable
private fun Section(text: String, modifier: Modifier = Modifier) =
    Text(text, Vita.type.label, modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp).semantics { heading() }, color = Vita.colors.muted)

@Composable
private fun WorkAgentRow(host: ThreadHost, agent: WorkAgent, onOpen: (AgentPlace) -> Unit) {
    val place = agent.sentence.place
    val ask = agent.ask
    Row(
        Modifier.cardRow(52.dp).fillMaxWidth().then(if (place != null) Modifier.touchRow(label = say(R.string.thread_open_this_agents_thread)) { onOpen(place) } else Modifier)
            .heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Pulse(if (ask != null) ThreadStatus.Input else agent.sentence.pulse, size = 16.dp)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(agent.sentence.title, Vita.type.row, maxLines = 2)
            val words = if (ask != null && place != null) (if (ask.approval) say(R.string.thread_open_approval) else say(R.string.thread_open_question)) else agent.sentence.word
            Text(words, Vita.type.small, color = if (ask != null) Vita.asks else Vita.colors.muted, maxLines = 1)
        }
        Elapsed(host, agent.sentence.startedAt, agent.sentence.completedAt, agent.sentence.running)
    }
}

@Composable
private fun Command(host: ThreadHost, entry: BackgroundEntry) {
    val colors = Vita.colors
    val execution = entry.item?.takeIf { it.type == "command_execution" }
    val command = remember(entry) { commandDisplayText(entry.task.command ?: execution?.input.str().orEmpty()) }
    val label = entry.task.label
    val title = label.takeUnless { command.isNotEmpty() && (entry.task.description.isNullOrBlank() || command == it) }
    val waits = entry.task.needsUserAction
    val streams = host.connection.descriptor.collectAsStateWithLifecycle().value?.has("commandOutputStreaming") == true
    Column(Modifier.cardRow(24.dp).fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (title != null || waits) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                if (waits) Text(say(R.string.thread_waiting_on_you), Vita.type.small, color = Vita.asks)
                Text(title ?: say(R.string.thread_command), Vita.type.row, maxLines = 2)
            }
            Elapsed(host, execution?.startedAt, null, running = true)
        }
        if (command.isNotEmpty()) {
            CommandText(command, Modifier.fillMaxWidth())
            if (title == null && !waits) Elapsed(host, execution?.startedAt, null, running = true)
        }
        if (streams && execution?.status == "running") ResizableOutput(host, execution, entry.task.sourceThreadId ?: execution.threadId, Modifier.fillMaxWidth())
    }
}

/** A command as it was written, cut to four lines until it is tapped. */
@Composable
private fun CommandText(command: String, modifier: Modifier) {
    val colors = Vita.colors
    var open by rememberSaveable(command) { mutableStateOf(false) }
    var long by remember(command) { mutableStateOf(false) }
    val text = remember(command, colors) { highlight(command, commandHighlightLanguage(command), colors) }
    Column(
        modifier.animateContentSize(Springs.spatial()).background(colors.lifted, Shapes.tile)
            .then(if (long) Modifier.touchRow(label = if (open) say(R.string.thread_show_less) else say(R.string.thread_show_more_2), inset = 0.dp) { open = !open } else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        BasicText(
            text, style = Vita.type.code.copy(color = colors.ink), maxLines = if (open) Int.MAX_VALUE else 4, overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (it.hasVisualOverflow) long = true },
        )
        if (long) Text(if (open) say(R.string.thread_show_less) else say(R.string.thread_show_more_2), Vita.type.small, Modifier.padding(top = 6.dp), color = colors.muted)
    }
}

@Composable
private fun WatchRow(watch: PullWatch, showRepository: Boolean, onOpen: (PullRequestLink) -> Unit) {
    val colors = Vita.colors
    val link = watch.link ?: return Text(watch.task.label, Vita.type.row, Modifier.padding(horizontal = 24.dp, vertical = 14.dp))
    val pull = link.snapshot
    val name = "${link.repository} #${link.number}"
    val facts = remember(pull) { pull?.let(::pullFacts).orEmpty() }
    Column(
        Modifier.fillMaxWidth().touchRow(label = say(R.string.thread_open_pull_request)) { onOpen(link) }.heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp).semantics(mergeDescendants = true) {},
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically),
    ) {
        Text(pull?.title ?: name, Vita.type.row, maxLines = 2)
        BasicText(
            remember(facts, colors, showRepository) {
                buildAnnotatedString {
                    if (pull != null) append(if (showRepository) name else "#${link.number}")
                    facts.forEach { fact ->
                        append(" · ")
                        withStyle(SpanStyle(color = if (fact.bad) colors.rose else colors.muted)) { append(fact.text) }
                    }
                    pull?.additions?.takeIf { it > 0 }?.let { withStyle(SpanStyle(color = colors.mint)) { append("  +$it") } }
                    pull?.deletions?.takeIf { it > 0 }?.let { withStyle(SpanStyle(color = colors.rose)) { append("  −$it") } }
                }
            },
            style = Vita.type.small.copy(color = colors.muted), maxLines = 3,
        )
    }
}
