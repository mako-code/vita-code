package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.connectLinked
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.PageTrail
import dev.mako.vita.code.ui.softEnds
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.thread.moveToComputer
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ThreadHandoff
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.awaitsAdoption
import dev.mako.vita.protocol.latelySeen
import dev.mako.vita.protocol.str
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Machines this phone has already tried to connect to unasked. Once is help, twice is nagging. */
private val triedToFollow = latelySeen<String>(200)

private val dismissedMoves = latelySeen<String>(200)

/** A thread's move to another machine: waiting, under way, failed, or done and being followed. */
@Composable
internal fun MoveCard(host: ThreadHost, thread: ThreadShell) {
    val handoff = thread.handoff
    if (handoff == null) {
        if (thread.awaitsAdoption) AdoptCard(host, thread)
        return
    }
    var dismissed by remember(handoff.handoffId) { mutableStateOf(handoff.handoffId in dismissedMoves) }
    if (handoff.state == "failed" && dismissed) return
    val machine = handoff.label.ifEmpty { say(R.string.thread_another_computer) }
    val route = MoveRoute(host.machine, machine)
    val link by host.connection.link.collectAsStateWithLifecycle()
    val condition = moveCondition(handoff.state, online = link == Link.Online, may = host.may(Scope.OrchestrationOperate), running = thread.activeRunId != null)?.let { say(it, host.machine) }
    when (handoff.state) {
        "pending" -> MoveSurface(say(R.string.thread_moving_to_when_this_turn_ends, machine), say(R.string.thread_sending_a_message_keeps_it_here), route = route, condition = condition) {
            if (host.may(Scope.OrchestrationOperate)) Button(say(R.string.thread_keep_it_here), Modifier.fillMaxWidth(), Tone.Quiet) { host.act { host.cancelMove(null) } }
        }
        "departing" -> MoveSurface(say(R.string.thread_moving_to, machine), null, route = route, condition = condition) {}
        "failed" -> MoveSurface(say(R.string.thread_could_not_move_to, machine), handoff.lastError, failed = true, route = route, condition = condition) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(say(R.string.thread_dismiss), Modifier.weight(1f), Tone.Quiet) {
                    // Hidden here at once. Clearing it on the machine hides it everywhere else.
                    dismissedMoves += handoff.handoffId
                    dismissed = true
                    host.act { host.cancelMove(handoff.handoffId) }
                }
                if (host.may(Scope.OrchestrationOperate)) Button(say(R.string.thread_try_again), Modifier.weight(1f), enabled = link == Link.Online) { host.navigator.moveToComputer(host.graph, host.connection, host.threadId) }
            }
        }
        "departed" -> Departed(host, thread, handoff, machine)
    }
}

@Immutable
private data class MoveRoute(val from: String, val to: String)

/** The first thing that holds a move up, or null when nothing on this side does. Each of them names the computer the thread is on, or none. */
internal fun moveCondition(state: String, online: Boolean, may: Boolean, running: Boolean): Int? = when {
    !online -> R.string.thread_detail_move_offline
    state == "failed" && !may -> R.string.thread_detail_move_access
    state == "pending" && running -> R.string.thread_detail_move_turn
    else -> null
}

/** From where to where, in the order it is read. */
@Composable
private fun RouteLine(route: MoveRoute) {
    val words = say(R.string.thread_detail_route, route.from, route.to)
    Row(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = words }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(route.from, Vita.type.label, Modifier.weight(1f, fill = false), color = Vita.colors.muted, maxLines = 1)
        Icon(Icons.Handoff, size = 17.dp, color = Vita.colors.faint)
        Text(route.to, Vita.type.label, Modifier.weight(1f, fill = false), maxLines = 1)
    }
}

private suspend fun ThreadHost.cancelMove(handoffId: String?) = connection.call("threadHandoff.cancel", buildJsonObject {
    put("threadId", threadId)
    if (handoffId != null) put("handoffId", handoffId)
})

@OptIn(ExperimentalCoroutinesApi::class)
@Composable
private fun Departed(host: ThreadHost, thread: ThreadShell, handoff: ThreadHandoff, machine: String) {
    val there = handoff.threadId ?: return
    val environments = host.graph.environments
    val reachable by remember(handoff.environmentId) {
        environments.connections.map { all -> all?.find { it.id == handoff.environmentId } }.distinctUntilChanged().flatMapLatest { it?.link?.map { link -> link == Link.Online } ?: flowOf(false) }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(host.reaches(handoff.environmentId))
    val onTop = LocalOnTop.current
    var connecting by remember { mutableStateOf(false) }
    var gone by remember(handoff.handoffId) { mutableStateOf(false) }
    // The user switched that machine off, so its thread is not opened behind their back.
    val off = environments.find(handoff.environmentId)?.saved?.enabled == false
    LaunchedEffect(handoff.handoffId, reachable, onTop, off) {
        if (!onTop || off) return@LaunchedEffect
        if (reachable) {
            // Whoever deleted it there can still read what is left here.
            gone = environments.find(handoff.environmentId)?.lacks(there) == true
            if (!gone) host.follow(handoff.environmentId, there, thread.title)
            return@LaunchedEffect
        }
        if (!triedToFollow.add(handoff.environmentId)) return@LaunchedEffect
        connecting = true
        try {
            val known = environments.find(handoff.environmentId)
            if (known != null) known.awaitOnline(12_000) else connectLinked(environments, host.connection, handoff.environmentId, machine)
        } finally {
            connecting = false
        }
    }
    if (gone) return MoveSurface(say(R.string.thread_moved_and_deleted, machine), say(R.string.thread_this_copy_is_read_only)) {}
    MoveSurface(if (connecting) say(R.string.thread_connecting_to_2, machine) else say(R.string.thread_this_thread_continues_on, machine), say(R.string.thread_this_copy_is_read_only)) {
        Button(say(R.string.thread_open_on, machine), Modifier.fillMaxWidth()) { host.openPlace(AgentPlace(handoff.environmentId, there, machine), thread.title) }
    }
}

/** Goes on where the thread went, and takes along what was being written. */
private fun ThreadHost.follow(environmentId: String, threadId: String, title: String) {
    val from = graph.drafts.open(Drafts.thread(this.environmentId, this.threadId))
    val to = graph.drafts.open(Drafts.thread(environmentId, threadId))
    if ((from.string.isNotBlank() || from.files.isNotEmpty()) && to.string.isBlank() && to.files.isEmpty()) {
        to.giveBack(from.string, from.files, from.records, null, from.gaps)
        from.clear()
    }
    PageTrail.because("the thread moved to another computer") { navigator.back() }
    navigator.open(Route.Thread(environmentId, threadId, title))
}

@Composable
private fun AdoptCard(host: ThreadHost, thread: ThreadShell) {
    var busy by remember { mutableStateOf(false) }
    val origin = thread.linkOrigin?.get("label").str()?.ifEmpty { null } ?: say(R.string.thread_the_other_computer)
    MoveSurface(say(R.string.thread_this_thread_came_over_a_limited), say(R.string.thread_its_agent_can_change_only_what, origin, host.machine)) {
        if (host.may(Scope.OrchestrationOperate)) Button(if (busy) say(R.string.thread_making_it_normal) else say(R.string.thread_make_it_a_normal_thread), Modifier.fillMaxWidth(), enabled = !busy) {
            busy = true
            host.act(onFailure = { busy = false }) { host.connection.call("threadHandoff.adopt", buildJsonObject { put("threadId", host.threadId) }) }
        }
    }
}

@Composable
private fun MoveSurface(title: String, detail: String?, failed: Boolean = false, route: MoveRoute? = null, condition: String? = null, action: @Composable () -> Unit) {
    val scroll = rememberScrollState()
    // Leave room for the message box below, as on a request card.
    val place = Modifier.layout { measurable, constraints ->
        val limit = maxOf(constraints.maxHeight / 2, 158.dp.roundToPx()).coerceAtMost(constraints.maxHeight)
        val card = measurable.measure(constraints.copy(minHeight = 0, maxHeight = limit))
        layout(card.width, card.height) { card.placeRelative(0, 0) }
    }
    Column(
        place.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).background(Vita.colors.raised, Shapes.card).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f, fill = false).softEnds(Vita.colors.raised, scroll).verticalScroll(scroll).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, Vita.type.row, color = if (failed) Vita.colors.rose else Vita.colors.ink)
            route?.let { RouteLine(it) }
            if (!detail.isNullOrBlank()) Text(detail, Vita.type.small, color = Vita.colors.muted)
        }
        condition?.let { Text(it, Vita.type.small, Modifier.padding(horizontal = 12.dp), maxLines = 2) }
        action()
    }
}
