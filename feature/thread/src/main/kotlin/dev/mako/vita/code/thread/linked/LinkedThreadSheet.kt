package dev.mako.vita.code.thread

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.connectLinked
import dev.mako.vita.code.ui.Button
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.MarkdownBlock
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Skeleton
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.Tone
import dev.mako.vita.code.ui.WithoutRowLines
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.rememberWordsClipboard
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.rememberBubblePaint
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.FeedActivity
import dev.mako.vita.protocol.FeedStatus
import dev.mako.vita.protocol.LinkedFailure
import dev.mako.vita.protocol.LinkedPairing
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.isLinkedWorking
import dev.mako.vita.protocol.linkedFailure
import dev.mako.vita.protocol.rawDetail
import dev.mako.vita.protocol.rowLabel
import dev.mako.vita.protocol.str
import dev.mako.vita.protocol.toolCallLines
import dev.mako.vita.protocol.turnItemOutputText
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** A thread on a machine this phone is not paired with, to read along. It takes no messages from here. */
@Composable
internal fun LinkedThreadSheet(target: LinkedTarget, via: EnvironmentConnection, close: () -> Unit) {
    val colors = Vita.colors
    val current by via.chatAccess.collectAsStateWithLifecycle()
    val access = remember(target, via) { via.chatAccess.value }
    if (access == null || access !== current) {
        LaunchedEffect(Unit) { close() }
        return
    }
    val bubbles = rememberBubblePaint(LocalGraph.current.prefs)
    val reader = remember(target, via) { LinkedReader(via, target, access) }
    val view by reader.view.collectAsStateWithLifecycle()
    val ended by reader.failure.collectAsStateWithLifecycle()
    val (tries, retry) = rememberTries()
    val owner = LocalLifecycleOwner.current
    // Reading costs both machines work, so it stops while nobody looks.
    LaunchedEffect(reader, tries, owner) { owner.repeatOnLifecycle(Lifecycle.State.STARTED) { reader.follow() } }
    val label by produceState(target.label.ifEmpty { say(R.string.thread_the_linked_computer) }, via, tries) { via.linkedMachines()[target.environmentId]?.ifEmpty { null }?.let { value = it } }
    val lines by remember(reader) {
        val made = LinkedLines()
        reader.view.map { it.state }.distinctUntilChanged { a, b -> a === b }.conflate().map { state -> state?.let(made::of) }.flowOn(Dispatchers.Default)
    }.collectAsStateWithLifecycle(null)
    val error = ended ?: view.error
    val failure = remember(error, label) { error?.let { linkedFailure(it, via.saved.label, label) } }
    val working = remember(view.state) { view.state?.isLinkedWorking() == true }
    val list = rememberLazyListState()
    val more = view.state?.historyCursor != null
    val link by via.link.collectAsStateWithLifecycle()
    // A short break passes by itself and is not worth a word.
    val away by produceState(false, link == Link.Online) {
        value = false
        if (link != Link.Online) {
            delay(ShortBreakMs)
            value = true
        }
    }
    val offline: (@Composable () -> Unit)? = if (!away) null else ({ Offline(via.saved.label, if (link == Link.Off) null else via::wake) })

    // Earlier turns load a little before the reader gets there. After a failure only a tap tries again.
    LaunchedEffect(list, more, view.loading, view.historyFailed) {
        if (!more || view.loading || view.historyFailed) return@LaunchedEffect
        snapshotFlow { list.layoutInfo.let { info -> info.totalItemsCount > 0 && list.canScrollBackward && (info.visibleItemsInfo.lastOrNull()?.index ?: 0) >= info.totalItemsCount - 4 } }
            .collect { if (it) reader.loadEarlier() }
    }

    Column(Modifier.fillMaxWidth().fillMaxHeight()) {
        Column(Modifier.fillMaxWidth().roomForThread().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            WhereItIs(label)
            Text(view.state?.thread?.get("title").str()?.ifEmpty { null } ?: target.title.ifEmpty { say(R.string.thread_thread_on, label) }, Vita.type.title, Modifier.semantics { heading() }, maxLines = 2)
            Text(if (working) say(R.string.thread_working_on_read_through, label, via.saved.label) else say(R.string.thread_on_read_through, label, via.saved.label), Vita.type.small, color = colors.muted)
        }
        Box(Modifier.weight(1f)) {
            val shown = lines
            when {
                shown == null && failure != null -> Box(Modifier.verticalScroll(rememberScrollState())) { Failure(failure, stale = false, retry) }
                shown == null && offline != null -> Box(Modifier.verticalScroll(rememberScrollState())) { offline() }
                shown == null -> Waiting { LinkedSkeleton() }
                else -> CompositionLocalProvider(LocalClipboard provides rememberWordsClipboard()) { WithoutRowLines { SelectionContainer {
                    // The list stays with the line it shows first, and what comes next would lie below the edge.
                    SideEffect { if (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0 && !list.isScrollInProgress) list.requestScrollToItem(0) }
                    LazyColumn(Modifier.fillMaxWidth().fillMaxHeight(), list, PaddingValues(vertical = 12.dp), reverseLayout = true) {
                        if (failure != null) item(key = "failure") { Failure(failure, stale = true, retry) }
                        else if (offline != null) item(key = "offline") { offline() }
                        items(shown, key = { it.key }, contentType = { it.javaClass }) { line ->
                            when (line) {
                                is LinkedLine.Prompt -> Box(Modifier.fillMaxWidth().padding(start = 48.dp, end = 24.dp, top = 20.dp, bottom = 8.dp), contentAlignment = Alignment.CenterEnd) {
                                    Text(line.text, Vita.type.body, Modifier.widthIn(max = 420.dp).background(bubbles.sentBrush, BubbleShape).padding(horizontal = 16.dp, vertical = 11.dp))
                                }
                                is LinkedLine.Words -> MarkdownBlock(line.block, Modifier.fillMaxWidth().padding(horizontal = 24.dp))
                                is LinkedLine.Step -> LinkedStep(line.activity, reader)
                            }
                        }
                        if (shown.isEmpty()) item(key = "empty") { Text(say(R.string.thread_nothing_in_this_thread_yet), Vita.type.body, Modifier.padding(24.dp), color = colors.muted) }
                        if (more) item(key = "earlier") { Earlier(view.loading, view.historyFailed, reader::loadEarlier) }
                    }
                } } }
            }
        }
        Connect(target, via, label, close)
    }
}

/** So long the way to the other computer may be gone before that is said. */
private const val ShortBreakMs = 1_500L

/** Whose conversation this is, and that nothing can be sent from here. It stays above the words, however far somebody reads. */
@Composable
private fun WhereItIs(label: String) {
    val colors = Vita.colors
    FlowRow(Modifier.semantics(mergeDescendants = true) { }, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Machine, size = 17.dp, color = colors.muted)
            Text(label, Vita.type.label, color = colors.muted, maxLines = 2)
        }
        Row(Modifier.background(colors.lifted, Shapes.mark).padding(horizontal = 9.dp, vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Eye, size = 14.dp, color = colors.muted)
            Text(say(R.string.thread_detail_read_only), Vita.type.small, color = colors.muted, maxLines = 1)
        }
    }
}

/** Stands where the next words would come. [reconnect] is null where the computer was switched off by hand. */
@Composable
private fun Offline(machine: String, reconnect: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth().padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(say(R.string.thread_detail_reader_offline, machine), Vita.type.body, color = Vita.colors.muted)
        if (reconnect != null) Button(say(R.string.thread_detail_reconnect), tone = Tone.Quiet, onClick = reconnect)
    }
}

@Composable
private fun Earlier(loading: Boolean, failed: Boolean, load: () -> Unit) {
    Column(Modifier.fillMaxWidth().touchRow(!loading, onClick = load).heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 14.dp)) {
        Text(if (loading) say(R.string.thread_loading_earlier_turns) else say(R.string.thread_load_earlier), Vita.type.label, color = Vita.colors.muted)
        if (failed) Text(say(R.string.thread_could_not_load_earlier_turns_tap), Vita.type.small, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose)
    }
}

@Composable
private fun Failure(failure: LinkedFailure, stale: Boolean, retry: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite }, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(failure.title, Vita.type.row, color = Vita.colors.rose)
        val detail = listOfNotNull(failure.detail.ifEmpty { null }, say(R.string.thread_this_is_what_was_read_before).takeIf { stale }).joinToString(" ")
        if (detail.isNotEmpty()) Text(detail, Vita.type.body, color = Vita.colors.muted)
        if (failure.retryable) Button(say(R.string.thread_try_again), Modifier.padding(top = 12.dp), tone = Tone.Quiet, onClick = retry)
    }
}

@Composable
private fun LinkedSkeleton() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf(1f, 0.9f, 0.6f, 1f, 0.75f).forEach { Skeleton(Modifier.fillMaxWidth(it).height(18.dp)) }
    }
}

private sealed interface Fetch {
    data object Loading : Fetch
    class Failed(val why: String) : Fetch
    class Done(val item: TurnItem?) : Fetch
}

/** A step as one line. A tap shows what was called and what came back, which is read only then. */
@Composable
private fun LinkedStep(activity: FeedActivity, reader: LinkedReader) {
    val colors = Vita.colors
    var open by rememberSaveable(activity.id) { mutableStateOf(false) }
    val (tries, retry) = rememberTries()
    val fetches = activity.fetchesDetail
    val fetch by produceState<Fetch>(Fetch.Loading, open, activity.item.updatedAt, activity.item.status, tries) {
        if (!open || !fetches) return@produceState
        value = try {
            Fetch.Done(reader.item(activity))
        } catch (error: RpcException) {
            Fetch.Failed(error.message ?: say(R.string.thread_the_computer_did_not_say_why))
        } catch (_: IOException) {
            Fetch.Failed(say(R.string.thread_the_computer_is_not_connected))
        }
    }
    val label = remember(activity, LocalConfiguration.current.locales) { rowLabel(activity) }
    val graph = LocalGraph.current
    val failed = activity.status == FeedStatus.Failure
    Column(Modifier.fillMaxWidth().animateContentSize(Springs.spatial())) {
        Box(
            Modifier.fillMaxWidth()
                .then(if (activity.canExpand) Modifier.touchRow(label = if (open) say(R.string.thread_close) else say(R.string.thread_show_details)) { open = !open }.semantics { stateDescription = if (open) say(R.string.thread_open_state) else say(R.string.thread_closed_state) } else Modifier)
                .heightIn(min = 48.dp).padding(horizontal = 24.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) { Text(label, Vita.type.small, color = if (failed) colors.rose else colors.muted, maxLines = if (open) 6 else 1) }
        if (!open) return@Column
        val item = (fetch as? Fetch.Done)?.item ?: activity.item
        val call = remember(item) { callOf(activity, item) }
        call?.let { if (item.type == "reasoning") Prose(it, linked = true) else Printed(it) }
        val output = remember(item) { turnItemOutputText(item) }
        val now = fetch
        when {
            !fetches || now is Fetch.Done && now.item != null -> {
                val saved = item.savedOutput
                if (output != null) Printed(output) else if (item.outputExpired) Aside(say(R.string.thread_result_deleted)) else if (call == null && saved == null) Aside(say(R.string.thread_nothing_came_back))
                if (saved != null) CutOutput(saved, Modifier.padding(start = 12.dp)) { graph.copy(it) }
            }
            now is Fetch.Loading -> Waiting { Aside(say(R.string.thread_loading_the_output)) }
            now is Fetch.Failed -> Column(Modifier.padding(horizontal = 12.dp)) {
                Text(say(R.string.thread_could_not_load_the_output, now.why), Vita.type.small, Modifier.padding(horizontal = 12.dp), color = colors.rose)
                Word(say(R.string.thread_try_again), color = colors.muted, onClick = retry)
            }
            else -> Aside(say(if (item.outputExpired) R.string.thread_result_deleted else R.string.thread_the_output_is_no_longer_there))
        }
    }
}

/** What was called, as on the thread's own screen. Kinds without a call show everything they have. */
private fun callOf(activity: FeedActivity, item: TurnItem): String? {
    val call = when (item.type) {
        "command_execution" -> toolCallLines(command = item.input.str())
        "dynamic_tool" -> toolCallLines(args = item.input)
        "file_search" -> return item.pattern?.let { "pattern: $it" }
        "web_search" -> return item.patterns.takeIf { it.isNotEmpty() }?.joinToString(", ", "query: ")
        "reasoning" -> return item.text?.trim()?.ifEmpty { null }
        "file_change" -> return item.diffStr?.ifBlank { null } ?: rawDetail(activity.row, item)
        "notification" -> return null
        else -> return rawDetail(activity.row, item)
    }
    return call.command ?: call.args?.joinToString("\n") { "${it.key}: ${it.text}" } ?: call.argsText
}

private const val PrintedMax = 20_000

@Composable
private fun Printed(text: String) {
    val shown = remember(text) { if (text.length > PrintedMax) text.take(PrintedMax) + "\n…" else text }
    Box(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp).background(Vita.colors.lifted, Shapes.tile).horizontalScroll(rememberScrollState()).padding(12.dp)) {
        BasicText(shown, style = Vita.type.code.copy(color = Vita.colors.ink), softWrap = false)
    }
}

@Composable
private fun Aside(text: String) = Text(text, Vita.type.small, Modifier.padding(start = 24.dp, end = 24.dp, bottom = 12.dp), color = Vita.colors.muted)

/** A long computer name in the heading or connection error must leave room for the thread and the button. */
@Composable
private fun Modifier.roomForThread(): Modifier = layout { measurable, constraints ->
    val child = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight / 3))
    layout(child.width, child.height) { child.place(0, 0) }
}.verticalScroll(rememberScrollState())

/** Stands where the composer would. */
@Composable
private fun Connect(target: LinkedTarget, via: EnvironmentConnection, label: String, close: () -> Unit) {
    val environments = LocalGraph.current.environments
    val navigator = LocalNavigator.current
    val scope = rememberCoroutineScope()
    var connecting by remember { mutableStateOf(false) }
    var unreachable by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(top = 8.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        unreachable?.let {
            Text(
                say(R.string.thread_this_phone_cant_reach_join_a, it),
                Vita.type.small, Modifier.roomForThread().padding(horizontal = 12.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = Vita.colors.rose,
            )
        }
        Row {
            Button(if (connecting) say(R.string.thread_connecting_to, label) else say(R.string.thread_connect_to_interact), Modifier.weight(1f), enabled = !connecting) {
                connecting = true
                unreachable = null
                scope.launch {
                    val outcome = connectLinked(environments, via, target.environmentId, label)
                    connecting = false
                    when (outcome) {
                        LinkedPairing.Connected -> {
                            close()
                            navigator.open(Route.Thread(target.environmentId, target.threadId, target.title))
                        }
                        is LinkedPairing.Unreachable -> unreachable = outcome.label
                        is LinkedPairing.Manual -> {
                            close()
                            navigator.open(Route.Pair(address = outcome.host))
                        }
                    }
                }
            }
        }
    }
}
