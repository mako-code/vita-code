package dev.mako.vita.code.ui.chats

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.HeadRoom
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHero
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ThreadTile
import dev.mako.vita.code.ui.TileThread
import dev.mako.vita.code.ui.ago
import dev.mako.vita.code.ui.kit.LargeText
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Drawn
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.LocalMenus
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.say
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita

private val TileSize = 38.dp
private val TileRoom = 56.dp

/**
 * The room over a headline, where the wave is. The wave says that agents work, and a touch on it says which: it opens
 * into all who work or wait, and each leads to its chat. It rises under the finger as soon as that comes down. While
 * nobody works or waits there is nothing to touch.
 */
@Composable
fun WaveRoom(modifier: Modifier = Modifier) {
    val chats by LocalGraph.current.liveChats.collectAsStateWithLifecycle()
    val origin = remember { Origin(28.dp, 12.dp, bare = true) }
    val room = modifier.fillMaxWidth().height(HeadRoom).menuOrigin(origin)
    if (chats.isEmpty()) return Spacer(room)
    val touch = LocalHero.current.touch
    val menus = LocalMenus.current
    val navigator = LocalNavigator.current
    val view = LocalView.current
    val title = say(R.string.core_chat_now)
    val now by rememberUpdatedState(chats)
    val bare = LocalGraph.current.tiles.look.show == TileShow.Nothing
    fun open() = menus.open(
        Menu(MenuHead(title, silent = true), groups = listOf(now.map { chat ->
            Act(chat.title, value = chat.since?.let { ago(it) }, drawn = Drawn(if (bare) 0.dp else TileRoom) { ChatRow(chat, bare) }) { navigator.open(chat.route) }
        })),
        origin,
    )
    DisposableEffect(touch) { onDispose { touch.held = false } }
    Spacer(
        room.pointerInput(touch) {
            detectTapGestures(
                onPress = {
                    touch.at = touch.share(touch.listLeft + it.x)
                    touch.calls = now.any(LiveChat::needsYou)
                    touch.held = true
                    try { tryAwaitRelease() } finally { touch.held = false }
                },
                onTap = { Haptics.press(view); open() },
            )
        }.semantics { contentDescription = title; role = Role.Button; onClick { open(); true } },
    )
}

/** An agent as Home has it: its tile, its name, what it asks or does, and since when. */
@Composable
private fun ChatRow(chat: LiveChat, bare: Boolean, location: String? = null) {
    val large = LocalDensity.current.fontScale >= LargeText
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (!bare) Box(Modifier.width(TileRoom).padding(start = 2.dp)) { ThreadTile(chat.project, remember(chat.status, chat.agent, chat.key) { TileThread(chat.status, chat.agent, chat.key) }, TileSize) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(chat.title, Vita.type.row, maxLines = if (large || location != null) 2 else 1)
            Text(location ?: chatWords(chat), Vita.type.small, color = if (chat.needsYou) Vita.asks else Vita.colors.muted, maxLines = if (large) 2 else 1)
        }
        chat.since?.let { Text(ago(it), Vita.type.value, Modifier.align(Alignment.Top).padding(start = 12.dp, top = 2.dp), color = Vita.colors.muted, maxLines = 1) }
    }
}

/** A pinned chat which needs approval belongs in the first group, never in two groups. */
internal fun switchGroups(chats: List<LiveChat>, current: String): List<Pair<Int, List<LiveChat>>> {
    val others = chats.filterNot { it.key == current }
    return listOf(
        R.string.core_thread_run_needs_you to others.filter { it.needsYou },
        R.string.core_chat_working to others.filter { it.live && !it.needsYou },
        R.string.core_menu_pinned to others.filterNot { it.live },
    ).filter { it.second.isNotEmpty() }
}

/** The header opens this directly. In narrow windows the same rows live in thread details. */
fun switchMenu(chats: List<LiveChat>, current: String, bare: Boolean, go: (Route.Thread) -> Unit): Menu {
    val headings = mutableMapOf<Entry, Int>()
    val groups = switchGroups(chats, current).map { (title, items) ->
        val rows = items.map { chat ->
            val where = listOfNotNull(chat.project?.title, chat.machine.takeIf { it.isNotBlank() }).joinToString(" · ")
            val detail = chat.asks?.let { say(it) + " · " + chat.machine } ?: where
            Act(chat.title, value = detail, drawn = Drawn(if (bare) 0.dp else TileRoom) {
                ChatRow(chat, bare, detail)
            }) { go(chat.route) }
        }
        headings[rows.first()] = title
        rows
    }
    return Menu(MenuHead(say(R.string.core_switch_chat)), groups = groups, headings = headings)
}
