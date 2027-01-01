package dev.mako.vita.code.links

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.R
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.ui.BestFirst
import dev.mako.vita.code.ui.IconTile
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.ThreadTile
import dev.mako.vita.code.ui.TileThread
import dev.mako.vita.code.ui.kit.SearchField
import dev.mako.vita.code.ui.kit.ThingRow
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SearchNames
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.recentChats
import dev.mako.vita.protocol.searchThreads
import dev.mako.vita.protocol.status
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.ButtonPair
import dev.mako.vita.code.ui.Tone

/** So many chats are offered before somebody searches. */
private const val Offered = 7

private fun Set<String>?.acceptsShares() = this == null || Scope.OrchestrationOperate.wire in this

private fun ThreadShell.acceptsShares() = lineage.listed && archivedAt == null && deletedAt == null && handoff?.state != "departed"

/** Direct Share already tells us the exact destination. Recheck it without enumerating other chats. */
internal fun EnvironmentConnection.shareChat(threadId: String): HomeThread? {
    if (!mayKeep(threadId) || !scopes.value.acceptsShares()) return null
    val chat = shell.value.threads[threadId]?.takeIf { it.acceptsShares() } ?: return null
    return HomeThread(id, chat)
}

private class ShareSource(val shell: Shell, val label: String)

/** What stands for a new thread where a chat is chosen. */
private const val NewThread = "new"
private const val Separate = "separate"

/**
 * Where something shared goes: the chat that is [open], a new thread, or another chat. With [writing] a new thread is on
 * the screen already, and takes it. What is shared stays in sight, and goes nowhere before the chosen place is confirmed.
 */
@Composable
internal fun ShareSheet(share: Incoming.Share, open: Route.Thread?, writing: Boolean, onChat: (HomeThread) -> Unit, onNew: (Boolean) -> Unit) {
    val graph = LocalGraph.current
    val connections by graph.environments.connections.collectAsStateWithLifecycle()
    val computers = connections.orEmpty()
    val sources = computers.mapNotNull { computer ->
        key(computer) {
            val scopes by computer.scopes.collectAsStateWithLifecycle()
            if (!scopes.acceptsShares()) null else {
                val shell by computer.shell.collectAsStateWithLifecycle()
                val record by computer.record.collectAsStateWithLifecycle()
                computer.id to ShareSource(shell, record.label)
            }
        }
    }.toMap()
    val names = sources.mapValues { it.value.label }
    val threads = sources.mapValues { it.value.shell.threads }
    val projects = sources.mapValues { it.value.shell.projects }
    var query by rememberSaveable { mutableStateOf("") }
    var picked by rememberSaveable { mutableStateOf<String?>(null) }

    fun project(chat: HomeThread) = projects[chat.environmentId]?.get(chat.shell.projectId)
    val chats = remember(threads) {
        threads.flatMap { (computer, rows) -> rows.values.mapNotNull { if (it.acceptsShares()) HomeThread(computer, it) else null } }
    }
    val here = remember(chats, open) { chats.find { it.environmentId == open?.environmentId && it.id == open.threadId } }
    val shown = if (query.isBlank()) remember(chats, here) { recentChats(chats, Offered, here) }
    else {
        // Old results must not accept taps while the query or permissions change.
        val results = remember(chats, names, projects, query) { mutableStateOf<List<HomeThread>?>(null) }
        LaunchedEffect(results) {
            val words = query.trim()
            results.value = withContext(Dispatchers.Default) {
                searchThreads(chats, words, SearchNames({ project(it)?.title }) { names[it.environmentId] }, System.currentTimeMillis()).take(20)
            }
        }
        results.value
    }
    val list = rememberLazyListState()
    BestFirst(list, query, shown.orEmpty().map { it.key })

    fun about(chat: HomeThread, first: String? = null) =
        listOfNotNull(first, project(chat)?.takeIf { !it.isScratch }?.title, names[chat.environmentId].takeIf { computers.size > 1 }).joinToString(" · ").ifEmpty { null }

    @Composable
    fun Chat(chat: HomeThread, first: String? = null) = ThingRow(chat.shell.title, about(chat, first), Modifier.padding(horizontal = 4.dp), lead = { ChatTile(chat) }) { picked = chat.key }
    val start = stringResource(if (writing) R.string.app_share_writing else R.string.app_share_start)

    // One that takes nothing any more is not chosen either, and the question stands there again.
    val chosen = picked?.let { key -> chats.find { it.key == key } }
    val separate = stringResource(R.string.app_share_start)
    if (chosen != null || picked == NewThread || picked == Separate) return Confirm(
        share, chosen?.shell?.title ?: if (picked == Separate) separate else start, chosen?.let { about(it) }, lead = { if (chosen != null) ChatTile(chosen) else IconTile(Icons.Plus, 32.dp) }, onChange = { picked = null },
    ) {
        if (chosen == null) onNew(picked == Separate) else graph.environments.find(chosen.environmentId)?.shareChat(chosen.id)?.let(onChat)
    }

    Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp)) {
        Text(stringResource(R.string.app_share_where), Vita.type.title, Modifier.semantics { heading() }.padding(horizontal = 24.dp, vertical = 8.dp))
        SharePreview(share, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        if (chats.size > Offered || query.isNotEmpty()) SearchField(query, stringResource(R.string.app_share_find), { query = it }, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 460.dp), list) {
            if (query.isBlank()) {
                if (here != null) item("open") { Chat(here, stringResource(R.string.app_share_open)) }
                if (writing && share.files.isNotEmpty()) item(Separate) {
                    ThingRow(separate, modifier = Modifier.padding(horizontal = 4.dp), lead = { IconTile(Icons.Plus, 32.dp) }) { picked = Separate }
                }
                item("new") { ThingRow(start, modifier = Modifier.padding(horizontal = 4.dp), lead = { IconTile(Icons.Plus, 32.dp) }) { picked = NewThread } }
            }
            items(shown.orEmpty(), key = { it.key }, contentType = { "chat" }) { Chat(it) }
            if (shown?.isEmpty() == true && query.isNotBlank()) item("none") { Text(stringResource(R.string.app_find_none), Vita.type.body, Modifier.padding(horizontal = 24.dp, vertical = 20.dp), color = Vita.colors.muted) }
        }
    }
}

/** What is shared and where it goes, one above the other, before it is put there. */
@Composable
private fun Confirm(share: Incoming.Share, name: String, about: String?, lead: @Composable () -> Unit, onChange: () -> Unit, onAdd: () -> Unit) {
    // Back takes the choice back, and only then the question.
    BackHandler(onBack = onChange)
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(top = 8.dp, bottom = 20.dp)) {
        Text(stringResource(R.string.app_share_confirm), Vita.type.title, Modifier.semantics { heading() }.padding(horizontal = 24.dp, vertical = 8.dp))
        SharePreview(share, Modifier.padding(horizontal = 12.dp, vertical = 4.dp))
        ThingRow(name, about, Modifier.padding(horizontal = 4.dp), lead = lead, onClick = onChange)
        Text(stringResource(R.string.app_share_unsent), Vita.type.small, Modifier.padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 20.dp), color = Vita.colors.muted)
        ButtonPair(
            Modifier.padding(horizontal = 20.dp),
            back = { Button(stringResource(R.string.app_share_change), it, tone = Tone.Quiet, onClick = onChange) },
        ) { Button(stringResource(R.string.app_share_add), it, onClick = onAdd) }
    }
}

@Composable
internal fun ChatTile(chat: HomeThread) {
    val computer = LocalGraph.current.environments.find(chat.environmentId)
    val agent = computer?.config?.value.providers().find { it.instanceId == chat.shell.modelSelection.instanceId }?.driver
    ThreadTile(computer?.shell?.value?.projects?.get(chat.shell.projectId)?.tile(chat.environmentId), TileThread(chat.shell.status(computer?.link?.value == Link.Online, connecting = false), agent, chat.key), 32.dp)
}
