package dev.mako.vita.code.ui.thread

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadMove
import dev.mako.vita.code.data.allow
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.BarRows
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A computer a thread could go to, as the thread's own computer sees it. */
@Immutable
data class Destination(val id: String, val label: String, val reason: String?, val asksProject: Boolean, val projects: List<Folder>) {
    val possible: Boolean get() = reason == null || asksProject
}

@Immutable
data class Folder(val id: String, val title: String, val path: String)

fun destinationsOf(answer: JsonElement): List<Destination> = answer.obj()?.get("options").arr().orEmpty().mapNotNull { it.obj() }.map { option ->
    Destination(
        option["environmentId"].str().orEmpty(), option["label"].str().orEmpty(), option["reason"].str(), option["projectSelectionRequired"].bool() == true,
        option["projectChoices"].arr().orEmpty().mapNotNull { it.obj() }.map { Folder(it["id"].str().orEmpty(), it["title"].str().orEmpty(), it["workspaceRoot"].str().orEmpty()) },
    )
}

/** The projects to choose from, and the one that is plainly the same. */
fun foldersOn(to: Destination, there: EnvironmentConnection?, source: ProjectShell?): Pair<List<Folder>, String?> {
    val own = there?.shell?.value?.projects?.values.orEmpty().filter { it.archivedAt == null && !it.isScratch }
    val key = source?.repositoryIdentity?.canonicalKey
    val same = if (key == null || to.projects.isNotEmpty()) null else own.singleOrNull { it.repositoryIdentity?.canonicalKey == key }?.id
    return (to.projects + own.map { Folder(it.id, it.title, it.workspaceRoot) }).distinctBy { it.id } to same
}

/** What a move still needs. [holds] is false for what only delays it. */
internal enum class MoveNeed(val holds: Boolean = true) { Online, Access, Message, Able, Computer, Reason, Project, Folder, Turn(holds = false) }

/** The first thing a move from here to [to] still needs, in the order the user can do something about it. Null when it can begin at once. */
internal fun moveNeed(online: Boolean, may: Boolean, waiting: Boolean, all: List<Destination>, to: Destination?, folders: Int, chosen: Boolean, running: Boolean): MoveNeed? = when {
    !online -> MoveNeed.Online
    !may -> MoveNeed.Access
    waiting -> MoveNeed.Message
    to == null -> if (all.none { it.possible }) MoveNeed.Able else MoveNeed.Computer
    !to.possible -> MoveNeed.Reason
    to.asksProject && folders == 0 -> MoveNeed.Project
    to.asksProject && !chosen -> MoveNeed.Folder
    running -> MoveNeed.Turn
    else -> null
}

/** The same in a sheet, for places without a menu around it. */
fun Navigator.moveToComputer(graph: Graph, connection: EnvironmentConnection, threadId: String) = sheet { close ->
    SheetBody(say(R.string.core_menu_computer), scrolls = true) { MoveToComputer(graph, connection, threadId, this@moveToComputer, close) { toast(say(R.string.core_move_moved, it)) } }
}

/**
 * Moves a thread to another computer: what happens to it, the computers, a project there when that is open, from
 * where to where it goes with what that still needs, and a button. Nothing moves before that is touched. A move under
 * way goes on when this is closed.
 */
@Composable
fun MoveToComputer(graph: Graph, connection: EnvironmentConnection, threadId: String, navigator: Navigator, close: () -> Unit, onMoved: (String) -> Unit) {
    val colors = Vita.colors
    val machine = connection.saved.label
    var options by remember { mutableStateOf<List<Destination>?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var picked by remember { mutableStateOf<Destination?>(null) }
    var folder by remember { mutableStateOf<String?>(null) }
    var moving by remember { mutableStateOf(false) }
    val seen = remember { booleanArrayOf(true) }
    DisposableEffect(Unit) { onDispose { seen[0] = false } }
    val waiting by remember { graph.outbox.forThread(connection.id, threadId) }.collectAsStateWithLifecycle(emptyList())
    // A message on this phone alone would be lost, since the thread refuses it once it has moved.
    val blocked = waiting.any { it.message != null }
    LaunchedEffect(Unit) {
        try {
            options = destinationsOf(connection.call("threadHandoff.options", buildJsonObject { put("threadId", threadId) }))
            // With one to go to there is nothing to choose, only to say yes to.
            picked = options?.singleOrNull { it.possible }
        } catch (_: IOException) {
            problem = say(R.string.core_move_not_connected, machine)
        } catch (error: RpcException) {
            problem = error.message
        }
    }
    fun failed(why: String) {
        if (seen[0]) problem = why else graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) { navigator.toast(why) }
    }
    fun move(to: Destination, projectId: String?) {
        if (moving) return
        moving = true
        problem = null
        graph.scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            try {
                val moved = connection.call("threadHandoff.start", buildJsonObject {
                    put("threadId", threadId)
                    put("environmentId", to.id)
                    if (projectId != null) put("projectId", projectId)
                }).obj()
                graph.adoptThere(to.id, moved?.get("threadId").str().takeIf { moved?.get("state").str() == "departed" })
                if (seen[0]) close()
                onMoved(to.label)
            } catch (_: IOException) {
                failed(say(R.string.core_move_not_connected, machine))
            } catch (error: RpcException) {
                failed(error.message ?: say(R.string.core_move_not_connected, machine))
            } finally {
                moving = false
            }
        }
    }
    @Composable fun Say(words: String, modifier: Modifier = Modifier, danger: Boolean = false) =
        Text(words, Vita.type.small, modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = if (danger) colors.rose else colors.muted)

    val all = options
    val to = picked
    val link by connection.link.collectAsStateWithLifecycle()
    val scopes by connection.scopes.collectAsStateWithLifecycle()
    val turns = remember(connection, threadId) { connection.shell.map { it.threads[threadId]?.activeRunId != null }.distinctUntilChanged() }
    val running by turns.collectAsStateWithLifecycle(connection.shell.value.threads[threadId]?.activeRunId != null)
    val source = connection.shell.value.threads[threadId]?.let { connection.shell.value.projects[it.projectId] }
    val (folders, same) = remember(to) { if (to == null || !to.asksProject) emptyList<Folder>() to null else foldersOn(to, graph.environments.find(to.id), source) }
    val chosen = folder ?: same
    val free = !blocked && !moving
    // The only computer there is stands in the summary also when it cannot take the thread, with its reason.
    val shown = to ?: all?.singleOrNull()
    // Without a list of what this phone may do, the computer itself says no.
    val may = scopes == null || scopes.allow(Scope.OrchestrationOperate)
    val need = moveNeed(link == Link.Online, may, blocked, all.orEmpty(), shown, folders.size, folders.any { it.id == chosen }, running)
    val needs = when (need) {
        MoveNeed.Online -> say(R.string.core_move_not_connected, machine)
        MoveNeed.Access -> say(R.string.core_move_no_access, machine)
        MoveNeed.Message -> say(R.string.core_move_message_waits)
        MoveNeed.Able -> say(R.string.core_move_none_ready)
        MoveNeed.Computer -> say(R.string.core_move_choose_computer)
        MoveNeed.Reason -> shown?.reason
        MoveNeed.Project -> say(R.string.core_move_no_project, shown?.label.orEmpty())
        MoveNeed.Folder -> say(R.string.core_move_choose_project, shown?.label.orEmpty())
        MoveNeed.Turn -> say(R.string.core_move_after_turn)
        null -> null
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
        Say(say(R.string.core_move_about))
        when {
            all == null -> if (problem == null) repeat(2) { Skeleton(Modifier.padding(horizontal = 20.dp, vertical = 14.dp).fillMaxWidth(0.4f + 0.2f * it).height(20.dp)) }
            all.isEmpty() -> Say(say(R.string.core_move_no_computer, machine))
            // With one there is nothing to choose, and the summary says the rest.
            all.size == 1 -> Unit
            else -> BarRows {
                Column {
                    all.forEach { option -> ThingRow(option.label, option.reason, enabled = option.possible && free, chosen = option == to) { picked = option; folder = null } }
                }
            }
        }
        if (to != null && to.asksProject && folders.isNotEmpty()) {
            Text(say(R.string.core_move_project_on, to.label), Vita.type.label, Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp).semantics { heading() }, color = colors.muted)
            BarRows { Column { folders.forEach { option -> ThingRow(option.title.ifEmpty { option.path }, option.path, enabled = free, chosen = option.id == chosen, path = true) { folder = option.id } } } }
        }
        problem?.takeIf { it != needs || all.isNullOrEmpty() }?.let { Say(it, Modifier.semantics { liveRegion = LiveRegionMode.Assertive }, danger = true) }
        if (!all.isNullOrEmpty()) {
            MoveRoute(machine, shown?.label)
            // While it moves the button says so.
            if (needs != null && !moving) Say(needs, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, danger = need == MoveNeed.Message)
        }
        val wide = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 10.dp).heightIn(min = 54.dp)
        if (to != null && to.asksProject && folders.isEmpty()) {
            if (graph.environments.find(to.id)?.link?.value == Link.Online) Button(say(R.string.core_move_add_project, to.label), wide) {
                close()
                navigator.open(Route.AddProject(to.id, source?.repositoryIdentity?.webUrl, move = ThreadMove(connection.id, threadId, connection.shell.value.threads[threadId]?.title.orEmpty())))
            }
        } else if (all?.isNotEmpty() == true) {
            Button(
                if (moving) say(R.string.core_move_moving) else if (to == null) say(R.string.core_move) else say(R.string.core_move_to, to.label), wide,
                enabled = to != null && !moving && need?.holds != true,
            ) { if (to != null) move(to, chosen.takeIf { to.asksProject }) }
        }
    }
}

/** From where to where, in the order it is read. Without [to] nobody has chosen yet. */
@Composable
private fun MoveRoute(from: String, to: String?) {
    val there = to ?: say(R.string.core_move_not_chosen)
    val words = if (to == null) "$from, $there" else say(R.string.core_move_route, from, to)
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp).clearAndSetSemantics { contentDescription = words },
        horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(from, Vita.type.label, Modifier.weight(1f, fill = false), color = Vita.colors.muted, maxLines = 1)
        Icon(Icons.Handoff, size = 17.dp, color = Vita.colors.faint)
        Text(there, Vita.type.label, Modifier.weight(1f, fill = false), color = if (to == null) Vita.colors.faint else Vita.colors.ink, maxLines = 1)
    }
}

/** The user moved it, so where this phone is known too the thread is theirs at once. */
private fun Graph.adoptThere(environmentId: String, threadId: String?) {
    val there = environments.find(environmentId) ?: return
    if (threadId == null) return
    scope.launch {
        try {
            there.call("threadHandoff.adopt", buildJsonObject { put("threadId", threadId) })
        } catch (_: IOException) {
        } catch (_: RpcException) {
            // The thread offers this itself once it is opened there.
        }
    }
}
