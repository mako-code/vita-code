package dev.mako.vita.code.thread

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.Chip
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.WORKFLOW_OTHER_KIND
import dev.mako.vita.protocol.WorkflowKind
import dev.mako.vita.protocol.WorkflowNode
import dev.mako.vita.protocol.WorkflowSnapshot
import dev.mako.vita.protocol.WorkflowTab
import dev.mako.vita.protocol.asksKind
import dev.mako.vita.protocol.groups
import dev.mako.vita.protocol.listedWorkflowRuns
import dev.mako.vita.protocol.lists
import dev.mako.vita.protocol.now
import dev.mako.vita.protocol.openingTab
import dev.mako.vita.protocol.standing
import dev.mako.vita.protocol.workflowKinds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onStart

/** The kind of question Needs you was last narrowed to. Null shows all of them. */
private val questionKind = pref("workflowQuestionKind", null as String?)

/** One machine's part of the list, worked out away from the screen. */
private class Place(
    val connection: EnvironmentConnection,
    val live: WorkflowLive?,
    val offline: Boolean,
) {
    val snapshot = live?.snapshot
    val hasRuns = snapshot?.runs?.isNotEmpty() == true
    val lists = snapshot?.groups(showSkipped = false)?.lists().orEmpty()
    val everything = snapshot?.groups()?.lists()?.get(WorkflowTab.All).orEmpty()
    val opening = if (hasRuns) snapshot?.groups()?.openingTab() else null
    val skipped = snapshot?.let { listedWorkflowRuns(it.runs, false).skipped } ?: 0
    val definitions = snapshot?.let(::definitionsOf).orEmpty()
    val settled = live?.snapshot != null || live?.error != null || offline
}

/** One workflow of a computer, and the run of it that began last. */
@Immutable
internal data class WorkflowDefinition(val name: String, val latest: WorkflowNode?)

/** Every workflow there is, the one that ran last first. Runs that were skipped did nothing, and those of a workflow that is gone have no place here. */
internal fun definitionsOf(snapshot: WorkflowSnapshot): List<WorkflowDefinition> {
    val runs = snapshot.groups(showSkipped = false).all().groupBy { it.run.workflow }
    return snapshot.workflows.distinctBy { it.name }.map { known -> WorkflowDefinition(known.name, runs[known.name]?.maxByOrNull { it.run.startedAt }) }
        .sortedWith(compareByDescending<WorkflowDefinition> { it.latest?.run?.startedAt ?: Long.MIN_VALUE }.thenBy { it.name })
}

/** So many workflows show before somebody asks for all of them. */
private const val FirstDefinitions = 4

private fun placesOf(connections: List<EnvironmentConnection>): Flow<List<Place>> =
    if (connections.isEmpty()) flowOf(emptyList()) else combine(
        connections.map { connection ->
            combine(connection.workflows().onStart<WorkflowLive?> { emit(null) }, connection.link) { live, link -> Place(connection, live, link != Link.Online && link != Link.Connecting) }
        },
    ) { it.toList() }.conflate().flowOn(Dispatchers.Default)

/** What waits on the user first, on every machine or only on [environmentId]. */
@Composable
fun WorkflowsScreen(environmentId: String?) {
    val navigator = LocalNavigator.current
    val graph = LocalGraph.current
    val all by graph.environments.connections.collectAsStateWithLifecycle()
    val connections = remember(all, environmentId) { all?.filter { it.saved.enabled && (environmentId == null || it.id == environmentId) } }
    val (tries, retry) = rememberTries()
    val places by remember(connections, tries) { placesOf(connections.orEmpty()) }.collectAsStateWithLifecycle(null)
    var picked by rememberSaveable { mutableStateOf<WorkflowTab?>(null) }
    var showSkipped by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var allDefinitions by rememberSaveable { mutableStateOf(emptyList<String>()) }
    val savedKind by graph.prefs.state(questionKind)
    val now = rememberMinute()

    val withRuns = places.orEmpty().filter { it.hasRuns }
    // Opens on the most pressing list any machine has.
    val tab = picked ?: WorkflowTab.entries.find { wanted -> withRuns.any { it.opening == wanted } } ?: WorkflowTab.All
    // The pick stays when its last question is answered: the rest must not appear in its place.
    val kind = savedKind.takeIf { tab == WorkflowTab.NeedsYou }
    val kinds = remember(places, tab, kind) {
        if (tab != WorkflowTab.NeedsYou) emptyList() else workflowKinds(withRuns.map { it.snapshot!!.workflows to it.lists[tab].orEmpty() }, kind)
    }
    val waiting = withRuns.sumOf { it.lists[WorkflowTab.NeedsYou].orEmpty().size }
    val title = when {
        withRuns.isEmpty() || waiting == 0 -> say(R.string.thread_workflows)
        else -> many(R.plurals.thread_runs_need_you, waiting)
    }

    fun files() = navigator.workflowFiles(connections.orEmpty())
    Page(title, navigator::back, actions = {
        if (!connections.isNullOrEmpty()) IconButton(Icons.Code, say(R.string.thread_workflow_files)) { files() }
    }) {
        if (connections != null && connections.isEmpty()) {
            item { Empty(say(R.string.thread_no_computer_connected), say(R.string.thread_workflow_runs_on_your_computers_show), action = say(R.string.thread_add_a_computer)) { navigator.open(Route.Pair()) } }
            return@Page
        }
        for (place in places.orEmpty()) trouble(place, named = places.orEmpty().size > 1, retry)
        fun open(place: Place, node: WorkflowNode) = navigator.open(Route.WorkflowRun(place.connection.id, node.run.runId))
        fun shown(place: Place) {
            val id = place.connection.id
            definitions(place, all = id in allDefinitions, now, open = { open(place, it) }) { allDefinitions = if (id in allDefinitions) allDefinitions - id else allDefinitions + id }
        }
        if (withRuns.isEmpty()) {
            item(key = "none") {
                if (places == null || places.orEmpty().any { !it.settled }) Waiting { ListSkeleton() }
                else if (places.orEmpty().any { it.snapshot != null }) Empty(
                    say(R.string.thread_no_runs_yet), say(R.string.thread_a_workflow_ties_agents_code_schedules),
                    action = say(R.string.thread_workflow_files),
                ) { files() }
            }
            for (place in places.orEmpty()) shown(place)
            return@Page
        }
        item(key = "tabs") {
            Segments(listOf(say(R.string.thread_needs_you), say(R.string.thread_running_2), say(R.string.thread_all)), tab.ordinal, Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp)) { index ->
                picked = WorkflowTab.entries[index]
            }
        }
        if (kinds.isNotEmpty()) item(key = "kinds") {
            Kinds(kinds, kind) { next ->
                // Held here, so that answering the last question of this kind does not move the list on.
                picked = WorkflowTab.NeedsYou
                graph.prefs[questionKind] = next
            }
        }
        if (tab == WorkflowTab.All) for (place in places.orEmpty()) shown(place)
        for (place in withRuns) runs(place, tab, kind, named = places.orEmpty().size > 1, skippedShown = place.connection.id in showSkipped, now, open = { open(place, it) }) { showSkipped = if (place.connection.id in showSkipped) showSkipped - place.connection.id else showSkipped + place.connection.id }
    }
}

private fun LazyListScope.trouble(place: Place, named: Boolean, retry: () -> Unit) {
    val label = place.connection.saved.label
    val error = place.live?.error
    if (error == null && !place.offline) return
    item(key = "trouble:${place.connection.id}") {
        val words = when {
            error != null -> if (named) "$label: $error" else error
            place.snapshot != null -> say(R.string.thread_is_offline_this_is_what_was, label)
            else -> say(R.string.thread_is_offline_2, label)
        }
        Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(words, Vita.type.small, Modifier.weight(1f), color = if (error != null) Vita.colors.rose else Vita.colors.muted)
            if (error != null) Row(Modifier.touchRow(inset = 0.dp, onClick = retry).heightIn(min = 48.dp).padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(say(R.string.thread_try_again), Vita.type.label)
            }
        }
    }
}

@Composable
private fun Kinds(kinds: List<WorkflowKind>, picked: String?, onPick: (String?) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(say(R.string.thread_all_kinds), Modifier.semantics { selected = picked == null }, selected = picked == null) { onPick(null) }
        kinds.forEach { kind ->
            val name = if (kind.kind == WORKFLOW_OTHER_KIND) say(R.string.thread_other) else kind.label.orEmpty()
            Chip("$name ${kind.count}", Modifier.semantics { selected = picked == kind.kind }, selected = picked == kind.kind) { onPick(kind.kind) }
        }
    }
}

private fun LazyListScope.runs(
    place: Place, tab: WorkflowTab, kind: String?, named: Boolean, skippedShown: Boolean, now: Long, open: (WorkflowNode) -> Unit, onSkipped: () -> Unit,
) {
    val id = place.connection.id
    val inTab = if (tab == WorkflowTab.All && skippedShown) place.everything else place.lists[tab].orEmpty()
    val listed = if (kind == null) inTab else inTab.filter { it.asksKind(place.snapshot!!.workflows, kind) }
    if (tab == WorkflowTab.All && place.definitions.isNotEmpty()) item(key = "runs:$id", contentType = "machine") {
        SectionName(if (named) "${say(R.string.thread_detail_runs)} · ${place.connection.saved.label}" else say(R.string.thread_detail_runs))
    } else if (named) item(key = "machine:$id", contentType = "machine") {
        SectionName(place.connection.saved.label)
    }
    if (listed.isEmpty()) item(key = "empty:$id", contentType = "empty") {
        val words = when {
            kind != null -> say(R.string.thread_no_question_of_this_kind_waits)
            tab == WorkflowTab.NeedsYou -> say(R.string.thread_nothing_waits_for_you)
            tab == WorkflowTab.Running -> say(R.string.thread_nothing_is_running)
            else -> say(R.string.thread_no_runs_yet_2)
        }
        Text(words, Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 16.dp), color = Vita.colors.muted)
    }
    items(listed, key = { "$id:${it.run.runId}" }, contentType = { "run" }) { node ->
        RunRow(node, place.connection, now, Modifier.animateItem(Springs.settle(), Springs.spatial(), null)) { open(node) }
    }
    if (tab == WorkflowTab.All && place.skipped > 0) item(key = "skipped:$id", contentType = "skipped") {
        Row(Modifier.fillMaxWidth().touchRow(onClick = onSkipped).heightIn(min = 48.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (skippedShown) say(R.string.thread_hide_skipped) else many(R.plurals.thread_show_skipped, place.skipped), Vita.type.label, color = Vita.colors.muted)
        }
    }
}

@Composable
private fun SectionName(words: String) =
    Text(words, Vita.type.label, Modifier.padding(start = 24.dp, end = 24.dp, top = 16.dp, bottom = 4.dp).semantics { heading() }, color = Vita.colors.muted)

/** The workflows themselves, before their runs, since a run can have nearly the same name. */
private fun LazyListScope.definitions(place: Place, all: Boolean, now: Long, open: (WorkflowNode) -> Unit, onAll: () -> Unit) {
    val id = place.connection.id
    val known = place.definitions
    if (known.isEmpty()) return
    item(key = "definitions:$id", contentType = "machine") { SectionName("${say(R.string.thread_workflows)} · ${place.connection.saved.label}") }
    items(if (all) known else known.take(FirstDefinitions), key = { "definition:$id:${it.name}" }, contentType = { "definition" }) { DefinitionRow(it, now, open) }
    if (known.size > FirstDefinitions) item(key = "definitions-all:$id", contentType = "skipped") {
        Row(Modifier.fillMaxWidth().touchRow(onClick = onAll).heightIn(min = 48.dp).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (all) say(R.string.thread_show_less) else say(R.string.thread_detail_show_all, known.size), Vita.type.label, color = Vita.colors.muted)
        }
    }
}

/** How a workflow went last, and the way to that run. The computer offers this app no call to start one, so there is no button for it. */
@Composable
private fun DefinitionRow(definition: WorkflowDefinition, now: Long, open: (WorkflowNode) -> Unit) {
    val colors = Vita.colors
    val latest = definition.latest
    val standing = remember(latest) { latest?.standing() }
    Row(
        Modifier.fillMaxWidth().then(if (latest == null) Modifier.semantics(mergeDescendants = true) { } else Modifier.touchRow(label = say(R.string.thread_open_run)) { open(latest) })
            .heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        WorkflowMark(definition.name)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(definition.name, Vita.type.row, maxLines = 2)
            if (latest == null || standing == null) Text(say(R.string.thread_detail_never_run), Vita.type.small, color = colors.muted)
            else Text("${standing.word} · ${agoWords(latest.run.startedAt, now)}", Vita.type.small, color = toneColor(standing.tone))
        }
        if (latest != null) Icon(Icons.Next, size = 18.dp, color = colors.faint)
    }
}

@Composable
private fun RunRow(node: WorkflowNode, connection: EnvironmentConnection, now: Long, modifier: Modifier, onOpen: () -> Unit) {
    val run = node.run
    val standing = remember(node) { node.standing() }
    val doing = remember(node) { node.now() }
    val colors = Vita.colors
    val type = Vita.type
    Column(
        modifier.fillMaxWidth().touchRow(label = say(R.string.thread_open_run), onClick = onOpen).semantics { contentDescription = "${run.title}, ${run.workflow}, ${standing.word}. $doing" }
            .padding(horizontal = 24.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WorkflowMark(run.workflow)
            Text(run.workflow, type.small, Modifier.weight(1f), color = colors.muted, maxLines = 1)
            Text(standing.word, type.small, color = toneColor(standing.tone), maxLines = 1)
        }
        Text(run.title, type.row, maxLines = 2)
        run.subject?.let { WorkflowAbout(it, connection) }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(doing, type.small, Modifier.weight(1f), color = colors.muted, maxLines = 2)
            Text(ago(run.updatedAt, now), type.small.copy(fontFeatureSettings = "tnum"), color = colors.muted, maxLines = 1)
        }
    }
}

@Composable
private fun ListSkeleton() {
    Column(Modifier.padding(horizontal = 24.dp), verticalArrangement = Arrangement.spacedBy(28.dp)) {
        repeat(4) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Skeleton(Modifier.width(120.dp).height(14.dp))
                Skeleton(Modifier.fillMaxWidth(0.7f).height(20.dp))
                Skeleton(Modifier.fillMaxWidth(0.5f).height(14.dp))
            }
        }
    }
}
