package dev.mako.vita.code.thread

import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadCache
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.data.ThreadSession
import dev.mako.vita.code.data.canReadChats
import dev.mako.vita.code.data.providers
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.MarkdownBlock
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.MarkdownStream
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ToolCallVisibility
import dev.mako.vita.protocol.formatModelSlugName
import dev.mako.vita.protocol.readDirectives
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun ThreadHost.compareAct(chat: ThreadShell): Act? {
    if (!connection.scopes.value.canReadChats()) return null
    val choices = connection.shell.value.forksOf(chat)
    if (choices.isEmpty()) return null
    return Act(say(R.string.thread_compare_answers), icon = Icons.Compare) { compareForks(choices) }
}

internal fun ThreadHost.compareForks(choices: List<Fork>) {
    navigator.sheet { close ->
        var selected by remember(choices) { mutableStateOf(choices.singleOrNull()) }
        val fork = selected
        if (fork == null) SheetBody(say(R.string.thread_choose_fork)) {
            if (connection.scopes.collectAsStateWithLifecycle().value.canReadChats()) Branches(this@compareForks, choices, close) { selected = it }
            else Text(say(R.string.thread_thread_not_found), Vita.type.body)
        } else SheetBody(say(R.string.thread_compare_answers)) {
            if (connection.scopes.collectAsStateWithLifecycle().value.canReadChats()) CompareFork(this@compareForks, fork, close)
            else Text(say(R.string.thread_thread_not_found), Vita.type.body)
        }
    }
}

/** The name of a model as its provider calls it. */
internal fun EnvironmentConnection.modelName(model: ModelSelection): String =
    config.value.providers().find { it.instanceId == model.instanceId }?.models?.find { it.slug == model.model }?.let { it.shortName ?: it.name } ?: formatModelSlugName(model.model)

/** The question that branches answered, and the branches that did. Those without a common question that is known stand by themselves. */
internal fun <T> bySharedRequest(branches: List<T>, asked: (T) -> String?): List<Pair<String?, List<T>>> = branches.groupBy(asked).toList()

/** What this phone knows of the other side as the sheet opens. A chat that is not open is read from its saved copy, and nothing is asked for. */
@Composable
private fun rememberAnswers(host: ThreadHost, choices: List<Fork>): Map<Fork, Alternatives> = produceState(emptyMap<Fork, Alternatives>(), host, choices) {
    val here = host.states.value
    // Open chats are only known on the main thread.
    val open = choices.associateWith { fork -> OpenChat.of(ThreadKey(host.environmentId, fork.other(host.threadId)))?.session?.takeIf { it.connection === host.connection }?.state?.value }
    value = withContext(Dispatchers.Default) {
        val found = LinkedHashMap<Fork, Alternatives>()
        for (fork in choices) {
            val there = open[fork] ?: ThreadCache.of(host.graph.context).load(host.environmentId, fork.other(host.threadId)) ?: continue
            val own = fork.parent == host.threadId
            alternatives(fork, if (own) here else there, if (own) there else here, ToolCallVisibility.hideAll).firstOrNull()?.let { found[fork] = it }
        }
        found
    }
}.value

/** The branches to choose from, below the request they share. Comparing one and going there are two buttons. */
@Composable
private fun Branches(host: ThreadHost, choices: List<Fork>, close: () -> Unit, onCompare: (Fork) -> Unit) {
    val shell by host.connection.shell.collectAsStateWithLifecycle()
    val answers = rememberAnswers(host, choices)
    val groups = remember(choices, answers) { bySharedRequest(choices) { fork -> answers[fork]?.takeIf { it.shared }?.original?.let { it.turn.asked ?: it.question } } }
    LazyColumn(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((asked, branches) in groups) {
            if (asked != null) item(contentType = "request") { SharedRequest(asked) }
            items(branches, key = { "${it.parent}>${it.child}" }, contentType = { "branch" }) { fork ->
                val id = fork.other(host.threadId)
                val chat = shell.threads[id]
                val answer = answers[fork]?.let { if (fork.child == id) it.fork else it.original }
                val label = say(if (fork.child == id) R.string.thread_fork_chat else R.string.thread_original_chat)
                Column(Modifier.fillMaxWidth().background(Vita.colors.lifted, Shapes.tile).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(chat?.title?.ifBlank { null } ?: label, Vita.type.row, maxLines = 2)
                    Text(branchFacts(host, label, answer, chat), Vita.type.small, color = Vita.colors.muted, maxLines = 2)
                    answer?.turn?.said?.let { said -> Text(said.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty(), Vita.type.small, maxLines = 1) }
                    FlowRow(Modifier.offset(x = (-12).dp)) {
                        Word(say(R.string.thread_compare_answers), color = Vita.colors.teal) { onCompare(fork) }
                        Word(say(R.string.thread_detail_open_chat), color = Vita.colors.muted) { close(); host.openBranch(id, chat) }
                    }
                }
            }
        }
    }
}

/** Which side it is, the model that answered, and when. */
private fun branchFacts(host: ThreadHost, label: String, answer: BranchAnswer?, chat: ThreadShell?): String = listOfNotNull(
    label, (answer?.model ?: chat?.modelSelection)?.let(host.connection::modelName), (answer?.turn?.endedAt ?: chat?.latestRunCompletedAt)?.let(::shortTimeLabel),
).joinToString(" · ")

private fun ThreadHost.openBranch(id: String, chat: ThreadShell?) = navigator.open(Route.Thread(environmentId, id, chat?.title.orEmpty()))

@Composable
private fun SharedRequest(words: String, label: String = say(R.string.thread_shared_request)) {
    Column(Modifier.fillMaxWidth().background(Vita.colors.lifted, Shapes.tile).padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, Vita.type.small, color = Vita.colors.teal, maxLines = 2)
        Text(words, Vita.type.body, maxLines = 3)
    }
}

/** Subscribe only to the chosen conversation, while the sheet is visible. No visit or read receipt. */
@Composable
private fun CompareFork(host: ThreadHost, fork: Fork, close: () -> Unit) {
    val peer = remember(fork) { ThreadKey(host.environmentId, fork.other(host.threadId)) }
    val connection = host.connection
    val open = remember(connection, peer) { OpenChat.of(peer)?.session?.takeIf { it.connection === connection } }
    val session = remember(connection, peer) { open ?: ThreadSession(connection, peer.threadId, ThreadCache.of(host.graph.context)) }
    if (open == null) LaunchedEffect(session) { session.run() }
    val phase by session.phase.collectAsStateWithLifecycle()
    val error by session.error.collectAsStateWithLifecycle()
    val link by connection.link.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val here by host.states.collectAsStateWithLifecycle()
    val there by session.state.collectAsStateWithLifecycle()
    val online = link == Link.Online
    val colors = Vita.colors
    when {
        phase == ThreadPhase.Missing -> Text(say(R.string.thread_thread_not_found), Vita.type.body)
        phase == ThreadPhase.Opening && error == null && online -> Text(say(R.string.thread_loading), Vita.type.body)
        else -> {
            val original = if (host.threadId == fork.parent) here else there
            val child = if (host.threadId == fork.child) here else there
            val visibility = host.requestMap?.model?.view?.collectAsStateWithLifecycle()?.value?.visibility ?: ToolCallVisibility.hideAll
            val pairs by produceState<List<Alternatives>?>(null, original, child, visibility) {
                value = withContext(Dispatchers.Default) { alternatives(fork, original, child, visibility) }
            }
            if (error != null || !online || phase == ThreadPhase.Saved) {
                val status = when {
                    !online -> say(R.string.thread_is_offline, host.machine)
                    error != null -> say(R.string.thread_the_connection_was_lost)
                    else -> say(R.string.thread_syncing_messages)
                }
                if (!online || error != null) {
                    Text(status + " · " + say(R.string.thread_try_again), Vita.type.label, Modifier.fillMaxWidth().press {
                        session.retry()
                    }.padding(vertical = 12.dp), color = colors.muted)
                } else Text(status, Vita.type.small, Modifier.padding(bottom = 10.dp), color = colors.muted)
            }
            val list = pairs
            if (here.historyCursor != null || there.historyCursor != null) {
                val history by session.history.collectAsStateWithLifecycle()
                val mine by host.session.history.collectAsStateWithLifecycle()
                val loading = history.loading || mine.loading
                Text(say(if (loading) R.string.thread_loading_earlier_turns else R.string.thread_load_earlier), Vita.type.label,
                    Modifier.fillMaxWidth().press(enabled = !loading) {
                        if (here.historyCursor != null) host.session.loadEarlier(scope)
                        if (there.historyCursor != null) session.loadEarlier(scope)
                    }.padding(vertical = 12.dp), color = colors.teal)
            }
            when {
                list == null -> Text(say(R.string.thread_loading), Vita.type.body)
                list.isEmpty() -> Text(say(R.string.thread_no_match), Vita.type.body)
                else -> Answers(host, list, close)
            }
        }
    }
}

@Composable
private fun Answers(host: ThreadHost, pairs: List<Alternatives>, close: () -> Unit) {
    var selected by remember { mutableStateOf(pairs.first().id) }
    val index = pairs.indexOfFirst { it.id == selected }.coerceAtLeast(0)
    val pair = pairs[index]
    val colors = Vita.colors
    key(pair.id) {
        var side by remember { mutableIntStateOf(if (pair.fork.chat == host.threadId) 1 else 0) }
        val blocks by produceState<List<List<MdBlock>>?>(null, pair.original.turn.reply, pair.fork.turn.reply) {
            value = withContext(Dispatchers.Default) {
                listOf(pair.original, pair.fork).map { answer ->
                    val markdown = readDirectives(answer.turn.reply.orEmpty()).text
                    MarkdownStream(MdOptions(document = "${answer.chat}/${answer.turn.id}")).update(markdown, true)
                }
            }
        }
        if (pairs.size > 1) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(say(R.string.thread_previous), Vita.type.label, Modifier.press(enabled = index < pairs.lastIndex) {
                selected = pairs[index + 1].id
            }.padding(vertical = 12.dp), color = if (index < pairs.lastIndex) colors.ink else colors.faint)
            Text("${pairs.size - index} / ${pairs.size}", Vita.type.small, color = colors.muted)
            Text(say(R.string.thread_next), Vita.type.label, Modifier.press(enabled = index > 0) {
                selected = pairs[index - 1].id
            }.padding(vertical = 12.dp), color = if (index > 0) colors.ink else colors.faint)
        }
        // The question they have in common stands once above both, and not again on each side.
        if (pair.shared) Box(Modifier.padding(bottom = 10.dp)) { SharedRequest(pair.original.turn.asked ?: pair.original.question) }
        // Outgoing and incoming columns cannot share one layout state during the fade.
        val lists = listOf(rememberLazyListState(), rememberLazyListState())
        Segments(listOf(say(R.string.thread_original_chat), say(R.string.thread_fork_chat)), side, Modifier.fillMaxWidth()) { next ->
            if (next != side) {
                lists[next].requestScrollToItem(lists[side].firstVisibleItemIndex, lists[side].firstVisibleItemScrollOffset)
                side = next
            }
        }
        Crossfade(side, Modifier.animateContentSize(Springs.settle()), animationSpec = Springs.quick(), label = "Answer branch") { page ->
            Answer(host, pair, page, lists[page], blocks?.get(page), close)
        }
    }
}

@Composable
private fun Answer(host: ThreadHost, pair: Alternatives, side: Int, list: LazyListState, blocks: List<MdBlock>?, close: () -> Unit) {
    val answer = pair.side(side)
    val other = pair.side(1 - side)
    val colors = Vita.colors
    val shell by host.connection.shell.collectAsStateWithLifecycle()
    val chat = shell.threads[answer.chat]
    val title = listOfNotNull(chat?.let { shell.projects[it.projectId]?.title }, chat?.branch).joinToString(" · ").ifEmpty { chat?.title.orEmpty() }
    val sharedFiles = remember(other.files) { other.files.mapTo(hashSetOf()) { it.path } }
    val result = answer.result
    val facts = listOfNotNull((answer.model ?: chat?.modelSelection)?.let(host.connection::modelName), shortTimeLabel(answer.turn.endedAt), title.takeIf { it.isNotBlank() }).joinToString(" · ")
    LazyColumn(Modifier.fillMaxWidth().padding(top = 12.dp), state = list, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(facts, Vita.type.small, Modifier.weight(1f).padding(vertical = 6.dp), color = colors.muted, maxLines = 3)
                if (answer.chat != host.threadId) Word(say(R.string.thread_detail_open_chat), color = colors.teal) { close(); host.openBranch(answer.chat, chat) }
            }
        }
        if (!pair.shared) item { SharedRequest(answer.turn.asked ?: answer.question, say(if (side == 0) R.string.thread_original_chat else R.string.thread_fork_chat)) }
        if (blocks == null) item { Text(say(R.string.thread_loading), Vita.type.body) }
        else items(blocks) { block -> MarkdownBlock(block) }
        if (result != null && result.commands.isNotEmpty()) item {
            val failed = result.failures > 0
            val tint = if (failed) colors.rose else colors.teal
            val label = when {
                failed -> many(R.plurals.thread_failed_commands, result.failures)
                result.recovered -> say(R.string.thread_checks_retry)
                else -> say(R.string.thread_checks_passed)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(if (failed) Icons.Warning else Icons.Check, size = 17.dp, color = tint)
                Text(label, Vita.type.label, color = tint)
            }
        }
        items(answer.files) { file ->
            val unique = other.complete && file.path !in sharedFiles
            Row(Modifier.fillMaxWidth().background(colors.lifted, Shapes.tile).touchRow {
                close()
                host.navigator.open(Route.Review(host.environmentId, answer.chat, file.path, answer.turn.id))
            }.heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Code, size = 17.dp, color = colors.muted)
                Column(Modifier.weight(1f)) {
                    Text(file.path, Vita.type.label, maxLines = 3)
                    if (unique) Text(say(R.string.thread_only_here), Vita.type.small, color = colors.teal)
                }
                Text("+${file.additions}", Vita.type.small, color = colors.teal)
                Text("−${file.deletions}", Vita.type.small, color = colors.rose)
            }
        }
    }
}
