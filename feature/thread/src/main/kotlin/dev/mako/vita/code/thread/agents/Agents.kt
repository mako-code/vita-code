package dev.mako.vita.code.thread

import androidx.compose.runtime.DisposableEffect
import dev.mako.vita.code.ui.dock.OverCardHost
import dev.mako.vita.code.ui.menu.Origin
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import dev.mako.vita.code.ui.cardRow
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.ui.kit.SearchField
import dev.mako.vita.code.ui.kit.Segments
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.BasicText
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.ui.Chip
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Ticking
import dev.mako.vita.code.ui.motion.Pulse
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.AgentStop
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.WorkflowPhase
import dev.mako.vita.protocol.formatDuration
import dev.mako.vita.protocol.nextWorkflowPhase

/** Raises the list of every agent that works, or worked, for this thread. */
fun ThreadHost.openAgents() = showAgents(null)

internal fun ThreadHost.showAgents(start: AgentFilter?) {
    val origin = agentsFrom
    if (origin == null) {
        navigator.sheet { close -> Agents(this, Modifier, start, onLeave = close) }
    } else if (agentsCard.shown) agentsCard.close() else {
        agentsStart = start
        agentsCard.open(origin)
    }
}

@Composable
internal fun AgentsCard(host: ThreadHost, origin: Origin) {
    DisposableEffect(host, origin) {
        host.agentsFrom = origin
        onDispose {
            host.agentsFrom = null
            host.agentsCard.close()
        }
    }
    OverCardHost(host.agentsCard, say(R.string.thread_agents_2), enough = 280.dp) {
        Agents(host, Modifier.heightIn(max = 440.dp), host.agentsStart, host.agentsCard::close)
    }
}

/** The same list for a pane beside the conversation. */
@Composable
fun AgentsPane(host: ThreadHost, modifier: Modifier = Modifier) = Agents(host, modifier.fillMaxSize()) {}

/** Opens an agent's conversation: here, on its own machine, or read over that machine's link. */
internal fun ThreadHost.openPlace(place: AgentPlace, title: String) {
    if (place.machine == null) navigator.open(Route.Thread(place.environmentId, place.threadId, title))
    else openLinkedThread(graph, navigator, LinkedTarget(environmentId, place.environmentId, place.threadId, place.machine, title))
}

@Composable
private fun Agents(host: ThreadHost, modifier: Modifier, start: AgentFilter? = null, onLeave: () -> Unit) {
    val list by host.parts.list.collectAsStateWithLifecycle()
    val asks by host.parts.asks.collectAsStateWithLifecycle()
    val link by host.connection.link.collectAsStateWithLifecycle()
    val asking = remember(asks, LocalConfiguration.current.locales) { asks.associate { it.key to if (it.approval) say(R.string.thread_needs_your_approval) else say(R.string.thread_has_a_question_for_you) } }
    val picked = remember { mutableStateMapOf<String, String>() }
    val scopes by host.connection.scopes.collectAsStateWithLifecycle()
    val mayStop = link == Link.Online && scopes.allow(Scope.OrchestrationOperate)
    val board = remember(list, asking) { list?.let { agentBoard(it.cards, asking.keys) } }
    val saved by host.graph.prefs.state(DevicePrefs.agentFilter)
    var initial by remember(host, start) { mutableStateOf(start) }
    val filter = initial ?: AgentFilter.entries.firstOrNull { it.name == saved } ?: AgentFilter.All
    var query by remember(host) { mutableStateOf("") }
    val closed = remember(host) { mutableStateMapOf<String, Boolean>() }
    val sections = remember(board, filter, query, asking) { board?.visible(filter, query, asking.keys).orEmpty() }
    val rows = rememberLazyListState()
    LaunchedEffect(query, filter) { rows.requestScrollToItem(0) }
    // A list keeps the row at its top in place, wherever that row goes. At the very top it is the top that stays.
    SideEffect { if (rows.firstVisibleItemIndex == 0 && rows.firstVisibleItemScrollOffset == 0) rows.requestScrollToItem(0) }
    fun open(card: AgentCard) {
        val place = card.place ?: return
        onLeave()
        host.openPlace(place, card.title)
    }
    val note = board?.takeIf { it.total > 0 }?.let { counts ->
        val ended = counts.ended
        if (ended == counts.total && ended == counts.done) many(R.plurals.thread_agents_finished, ended)
        else "${say(R.string.thread_agents_active)} ${counts.total - ended} · ${say(R.string.thread_agents_history)} $ended"
    }
    Panel(say(R.string.thread_agents_2), note, modifier) {
        val shown = list
        when {
            shown == null || (!shown.loaded && shown.cards.isEmpty()) ->
                if (link == Link.Online) LoadingRows() else Note(say(R.string.thread_isnt_connected_its_agents_show_here, host.machine))
            shown.cards.isEmpty() -> Note(say(R.string.thread_no_agents_yet_work_this_thread))
            else -> LazyColumn(Modifier.weight(1f, fill = false), rows, contentPadding = PaddingValues(bottom = 8.dp)) {
                item("filters", "filters") {
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Segments(listOf(say(R.string.thread_agents_active), say(R.string.thread_agents_history), say(R.string.thread_all)), filter.ordinal) {
                            initial = null
                            host.graph.prefs[DevicePrefs.agentFilter] = AgentFilter.entries[it].name
                        }
                        if (query.isNotEmpty() || sections.isNotEmpty() && (shown.people.size > 4 || filter == AgentFilter.History)) {
                            SearchField(query, say(R.string.thread_agents_search), { query = it }, Modifier.fillMaxWidth())
                        }
                    }
                }
                if (sections.isEmpty()) item("none") {
                    Note(say(when {
                        query.isNotBlank() -> R.string.thread_no_results
                        filter == AgentFilter.History -> R.string.thread_no_agent_history
                        filter == AgentFilter.Active -> R.string.thread_nothing_is_running
                        else -> R.string.thread_no_agents_yet
                    }))
                }
                sections.forEachIndexed { at, section ->
                    item("section/${section.part}", "section") {
                        SectionHead(section, mayStop, Modifier.animateItem(fadeInSpec = Springs.settle(), placementSpec = Springs.spatial(), fadeOutSpec = null).padding(top = if (at == 0) 0.dp else 16.dp))
                    }
                    val parents = section.parentKeys
                    section.folded(closed.keys).forEach { card ->
                        if (card.phases == null) agent(host, card, asking, mayStop, { open(it) }) else workflow(host, card, card.phases, picked, asking, mayStop, { open(it) })
                        if (card.key in parents) item("family/${card.key}", "family") {
                            val folded = card.key in closed
                            Word(say(if (folded) R.string.thread_subagents else R.string.thread_show_fewer_agents), Modifier.padding(start = 44.dp)) {
                                if (folded) closed.remove(card.key) else closed[card.key] = true
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHead(section: BoardSection, mayRemove: Boolean, modifier: Modifier) {
    val colors = Vita.colors
    val name = when (section.part) {
        BoardPart.Asks -> say(R.string.thread_needs_you)
        BoardPart.Running -> say(R.string.thread_running_2)
        BoardPart.Waiting -> say(R.string.thread_waiting)
        BoardPart.Ended -> say(R.string.thread_ended)
    }
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { heading() }, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
            Text(name, Vita.type.label, Modifier.weight(1f), color = if (section.part == BoardPart.Asks) Vita.asks else colors.muted)
            Text("${section.count}", Vita.type.small.copy(fontFeatureSettings = "tnum"), color = colors.faint)
        }
        if (mayRemove && section.part == BoardPart.Ended && section.cards.any { it.removal != null }) Text(say(R.string.thread_hold_one_to_delete_it), Vita.type.small, color = colors.faint)
    }
}

private fun LazyListScope.agent(host: ThreadHost, card: AgentCard, asking: Map<String, String>, mayStop: Boolean, onOpen: (AgentCard) -> Unit) = item(card.key, "agent") {
    AgentCardRow(host, card, asking[card.place?.key], mayStop, Modifier.animateItem(fadeInSpec = Springs.settle(), placementSpec = Springs.spatial(), fadeOutSpec = null), onOpen)
}

private fun LazyListScope.workflow(
    host: ThreadHost, card: AgentCard, phases: List<PhaseCard>, picked: MutableMap<String, String>, asking: Map<String, String>, mayStop: Boolean, onOpen: (AgentCard) -> Unit,
) {
    val open = phases.find { it.key == picked[card.key] }
    // Closed, the workflow speaks for whoever in it asks, and a touch leads there.
    val asker = if (open != null) null else phases.firstNotNullOfOrNull { phase -> phase.members.firstNotNullOfOrNull { asking[it.place?.key] }?.let { phase.key to it } }
    fun pick(tapped: String?) {
        val next = nextWorkflowPhase(phases.map { it.phase }, open?.key, tapped)
        if (next == null) picked.remove(card.key) else picked[card.key] = next
    }
    item(card.key, "workflow") {
        Column(Modifier.animateItem(fadeInSpec = Springs.settle(), placementSpec = Springs.spatial(), fadeOutSpec = null)) {
            AgentCardRow(host, card, asker?.second, mayStop, Modifier.semantics { if (open != null) stateDescription = say(R.string.thread_open_state) }, onOpen = if (phases.isEmpty()) null else ({ pick(asker?.first) }))
            if (phases.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 52.dp, end = 24.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                phases.forEach { phase ->
                    Chip(
                        listOfNotNull(phase.title, phase.count).joinToString(" "),
                        Modifier.semantics { contentDescription = listOfNotNull(say(R.string.thread_phase, phase.title), toneWord(phase.tone), phase.count?.let { say(R.string.thread_completed, it) }).joinToString(", ") },
                        selected = phase === open,
                        icon = when (phase.tone) {
                            WorkflowPhase.Tone.Completed -> Icons.Check
                            WorkflowPhase.Tone.Failed -> Icons.Close
                            else -> null
                        },
                    ) { pick(phase.key) }
                }
            }
        }
    }
    if (open == null) return
    if (open.members.isEmpty()) item("${card.key}/${open.key}/empty", "note") {
        Text(say(R.string.thread_no_agents_yet), Vita.type.small, Modifier.padding(start = 52.dp, top = 8.dp, bottom = 12.dp), color = Vita.colors.muted)
    }
    open.members.forEach { agent(host, it, asking, mayStop, onOpen) }
}

@Composable
private fun AgentCardRow(host: ThreadHost, card: AgentCard, ask: String?, mayStop: Boolean, modifier: Modifier, onOpen: ((AgentCard) -> Unit)?) {
    val colors = Vita.colors
    var expanded by remember(card.key) { mutableStateOf(false) }
    val result = card.result?.takeIf { !card.running && !card.parked && it.isNotBlank() }
    val opens = onOpen != null && (card.place != null || card.phases != null)
    val hold = card.removal?.takeIf { opens && mayStop && ask == null }?.let { target ->
        { host.askToRemove(target, card.title) }
    }
    // With large words or little room the time and Stop stand below, so that the name keeps its width.
    val large = LocalDensity.current.fontScale > 1.3f
    val tight = large || LocalConfiguration.current.screenWidthDp < 340
    val start = 24.dp + (if (tight) 10.dp else 20.dp) * card.depth.coerceAtMost(4)
    val stop = card.stop?.takeIf { mayStop }
    val failed = card.status == ThreadStatus.Failed
    val steps = ask == null && card.status == ThreadStatus.Working
    Row(
        modifier.cardRow(start + 28.dp).fillMaxWidth()
            .then(if (opens) Modifier.touchRow(
                label = if (card.phases != null) say(R.string.thread_show_its_phases) else say(R.string.thread_open_this_agents_thread),
                onLongPress = hold,
            ) { onOpen(card) } else Modifier)
            .semantics(mergeDescendants = true) {
                val description = if (expanded && result != null) card.copy(detail = result).spoken else card.spoken
                contentDescription = listOfNotNull(description, ask).joinToString(", ")
                if (hold != null) customActions = listOf(CustomAccessibilityAction(say(R.string.thread_child_delete)) { hold(); true })
            }
            .heightIn(min = 56.dp).padding(start = start, end = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val line = with(LocalDensity.current) { Vita.type.row.lineHeight.toDp() }
        val marker = Modifier.padding(top = 9.dp + ((line - 16.dp) / 2).coerceAtLeast(0.dp))
        when {
            ask != null -> Pulse(ThreadStatus.Input, marker, size = 16.dp)
            card.parked -> Icon(Icons.Pause, marker, size = 16.dp, color = colors.amber)
            else -> Pulse(card.status, marker, size = 16.dp)
        }
        Column(Modifier.weight(1f).padding(top = 9.dp, bottom = if (tight && stop != null) 0.dp else 9.dp)) {
            Text(agentHeading(card.title), Vita.type.row, Modifier.clearAndSetSemantics { }, maxLines = 2)
            // Put Stop ahead of wrapping progress and provider details on a short screen.
            if (tight && stop != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Elapsed(host, card.startedAt, card.completedAt, card.running) }
                StopWord(host, stop, card.title)
            }
            Column(Modifier.clearAndSetSemantics { }, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val word = card.lead(ask)
                val tint = when {
                    ask != null -> Vita.asks
                    failed -> colors.rose
                    card.parked -> colors.amber
                    card.running -> colors.iris
                    else -> colors.muted
                }
                // What it does changes all the time. The room for it does not, so nothing below it moves.
                val room = if (steps) (if (large) 2 else 1) else if (failed) 3 else 2
                BasicText(
                    remember(word, card.detail, tint, expanded, result) {
                        buildAnnotatedString {
                            if (word != null) withStyle(SpanStyle(color = tint)) { append(word) }
                            val content = if (expanded && result != null) result else card.detail
                            if (word != null && content != null) append(" · ")
                            if (content != null) append(content)
                        }
                    },
                    style = Vita.type.small.copy(color = if (failed && ask == null) colors.rose else colors.muted),
                    minLines = if (steps) room else 1, maxLines = if (expanded) Int.MAX_VALUE else room, overflow = TextOverflow.Ellipsis,
                )
                val facts = card.about(word)
                if (facts.isNotEmpty()) Text(facts, Vita.type.small, color = colors.faint, maxLines = 2)
            }
            if (expanded) card.brief?.let { brief ->
                Text(say(R.string.thread_agent_brief), Vita.type.label, Modifier.padding(top = 8.dp))
                Text(brief, Vita.type.small, color = colors.muted)
            }
            if (result != null || card.brief != null) {
                Word(say(if (expanded) R.string.thread_hide_details else R.string.thread_show_details)) { expanded = !expanded }
            }
            if (tight && stop == null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Elapsed(host, card.startedAt, card.completedAt, card.running, Modifier.padding(top = 2.dp))
            }
        }
        if (!tight) {
            Elapsed(host, card.startedAt, card.completedAt, card.running, Modifier.padding(top = 11.dp, end = if (stop != null) 0.dp else 12.dp).widthIn(min = 48.dp))
            if (stop != null) StopWord(host, stop, card.title)
        }
    }
}

/** The word its second line begins with. What a working agent does says already that it works. */
private fun AgentCard.lead(ask: String?): String? = ask ?: word.takeUnless { status == ThreadStatus.Working && detail != null }

/** Its facts, and the machine it is on where [lead] left that out. */
private fun AgentCard.about(lead: String?): String = listOfNotNull(place?.machine?.takeIf { lead != word || status == ThreadStatus.Working }, facts.ifEmpty { null }).joinToString(" · ")

@Composable
private fun StopWord(host: ThreadHost, stop: AgentStop, title: String) =
    Word(say(R.string.thread_stop), Modifier.semantics { contentDescription = say(R.string.thread_stop_2, title) }, Vita.colors.muted) { host.askToStop(stop, title) }

/** How long something has been going, or how long it took. */
@Composable
internal fun Elapsed(host: ThreadHost, startedAt: Long?, completedAt: Long?, running: Boolean, modifier: Modifier = Modifier) {
    if (startedAt == null) return
    val took = completedAt?.minus(startedAt) ?: 0
    if (!running && took <= 0) return
    Row(modifier, Arrangement.End, Alignment.CenterVertically) {
        if (running) Ticking(startedAt, Vita.colors.faint, host.connection::serverNow) else Text(formatDuration(maxOf(took, 1_000)), Vita.type.small.copy(fontFeatureSettings = "tnum"), color = Vita.colors.faint, maxLines = 1)
    }
}

private fun toneWord(tone: WorkflowPhase.Tone): String = when (tone) {
    WorkflowPhase.Tone.Queued -> say(R.string.thread_queued)
    WorkflowPhase.Tone.Working -> say(R.string.thread_working)
    WorkflowPhase.Tone.Failed -> say(R.string.thread_failed)
    WorkflowPhase.Tone.Completed -> say(R.string.thread_completed_2)
    WorkflowPhase.Tone.Stopped -> say(R.string.thread_stopped)
}
