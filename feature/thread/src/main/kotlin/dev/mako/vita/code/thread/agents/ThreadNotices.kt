package dev.mako.vita.code.thread

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.composer.RequestCard
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.OnScreenKey
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.ScreenKey
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.Pulse
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.ChildAsk
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SideChat
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.childAsksTitle
import dev.mako.vita.protocol.isProviderSubagent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.put

/** One quiet sentence with at most one thing to do about it. */
@Composable
internal fun NoticeLine(text: String, action: String? = null, color: Color = Vita.colors.muted, enabled: Boolean = true, onAction: () -> Unit = {}) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalAlignment = Alignment.CenterVertically) {
        Text(text, Vita.type.small, Modifier.weight(1f).padding(vertical = 8.dp), color = color, maxLines = 3)
        if (action != null) Word(action, enabled = enabled, onClick = onAction)
    }
}

/** What has to be answered or held in the hand, inside the dock and over its field. Usually nothing. */
@Composable
fun ThreadNotices(host: ThreadHost, modifier: Modifier = Modifier) {
    val shell by host.parts.shell.collectAsStateWithLifecycle()
    val asks by host.parts.asks.collectAsStateWithLifecycle()
    val agents by host.parts.agents.collectAsStateWithLifecycle()
    val thread = shell
    OnScreenKey(ScreenKey.Agents, enabled = LocalOnTop.current && agents?.tree?.lines?.isNotEmpty() == true) { host.openAgents() }
    Column(modifier.fillMaxWidth().animateContentSize(Springs.spatial(), Alignment.BottomStart)) {
        if (thread != null) MoveCard(host, thread)
        // The copy left behind takes no part in the work any more.
        if (thread?.handoff?.state == "departing" || thread?.handoff?.state == "departed") return@Column
        if (asks.isNotEmpty()) ChildAsks(host, asks, quiet = thread?.pendingRuntimeRequest != null)
        GuestBar(host)
    }
}

/** An approval of a child is answered right here. Anything else leads to the child, where the question has its context. */
@Composable
private fun ChildAsks(host: ThreadHost, asks: List<ChildAsk>, quiet: Boolean) {
    // Two cards that both want an answer would hide which one belongs to this thread.
    val first = asks.firstOrNull { it.approval }.takeIf { !quiet }
    val connection = first?.let { host.graph.environments.find(it.environmentId) }
    val item = if (first == null || connection == null || first.thread.isProviderSubagent) null else key(first.key) { rememberApproval(connection, first.thread.id) }
    if (first == null || connection == null || item == null) {
        val next = asks.first()
        return NoticeLine(childAsksTitle(asks), say(R.string.thread_open), Vita.asks) { host.navigator.open(Route.Thread(next.environmentId, next.thread.id, next.thread.title)) }
    }
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(say(R.string.thread_approval_from, first.thread.title), Vita.type.label, Modifier.weight(1f), maxLines = 2)
        Word(if (asks.size > 1) say(R.string.thread_open_1_of, asks.size) else say(R.string.thread_open), color = Vita.colors.muted) { host.navigator.open(Route.Thread(first.environmentId, first.thread.id, first.thread.title)) }
    }
    RequestCard(item, connection.saved.label) { decision ->
        connection.dispatch("runtime-request.respond") {
            put("threadId", first.thread.id)
            put("requestId", item.requestId)
            put("decision", decision)
        }
    }
}

internal fun pendingApproval(state: ThreadState): TurnItem? {
    val open = state.requests.filter { it.status == "pending" && it.kind != "user_input" && it.kind != "auth_refresh" && it.kind != "dynamic_tool_call" }
    return open.firstNotNullOfOrNull { request ->
        state.items.lastOrNull { it.requestId == request.id && it.type == "approval_request" } ?: state.rows.lastOrNull { it.item.requestId == request.id && it.item.type == "approval_request" }?.item
    }
}

/** Follows a child's conversation for as long as it asks, since the thread list only knows that it does. */
@Composable
private fun rememberApproval(connection: EnvironmentConnection, threadId: String): TurnItem? {
    val item by remember(connection, threadId) { connection.thread(threadId).map(::pendingApproval).distinctUntilChanged().flowOn(Dispatchers.Default) }.collectAsStateWithLifecycle(null)
    return item
}

internal fun ThreadHost.openChat(chat: SideChat) = navigator.open(Route.Thread(environmentId, chat.id, chat.title))

internal fun ThreadHost.openSideChats() = navigator.sheet { close ->
    val chats by parts.chats.collectAsStateWithLifecycle()
    val mayDelete = may(Scope.OrchestrationOperate)
    val menus = LocalMenus.current
    fun hold(chat: SideChat, from: Origin?) = menus.open(
        Menu(MenuHead(chat.title), groups = listOf(listOf(Ask(say(R.string.thread_delete_side_chat), say(dev.mako.vita.code.core.R.string.core_menu_delete_ask), say(dev.mako.vita.code.core.R.string.core_menu_delete), icon = Icons.Trash) {
            act { connection.dispatch("thread.delete") { put("threadId", chat.id) } }
        }))), from,
    )
    Panel(say(R.string.thread_side_chats_2), if (mayDelete && chats.isNotEmpty()) say(R.string.thread_hold_one_to_delete_it) else null) {
        if (chats.isEmpty()) return@Panel Note(say(R.string.thread_no_side_chats_one_you_start))
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 8.dp)) {
            items(chats, key = { it.id }) { chat ->
                val origin = rememberOrigin(22.dp, 12.dp)
                Row(
                    Modifier.fillMaxWidth().menuOrigin(origin).touchRow(label = say(R.string.thread_open_side_chat), onLongPress = if (mayDelete) ({ hold(chat, origin) }) else null) {
                        close()
                        openChat(chat)
                    }.heightIn(min = 56.dp).padding(horizontal = 24.dp, vertical = 8.dp).semantics(mergeDescendants = true) {
                        if (mayDelete) customActions = listOf(CustomAccessibilityAction(say(R.string.thread_delete_side_chat)) { hold(chat, origin); true })
                    },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(chat.title, Vita.type.row, Modifier.weight(1f), maxLines = 2)
                    if (chat.need != null) {
                        Text(chat.need.orEmpty().replaceFirstChar { it.uppercase() }, Vita.type.small, color = Vita.asks, maxLines = 1)
                        Pulse(ThreadStatus.Input, size = 14.dp)
                    }
                }
            }
        }
    }
}
