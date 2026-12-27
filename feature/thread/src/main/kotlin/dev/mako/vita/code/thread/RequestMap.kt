package dev.mako.vita.code.thread

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.TextBox
import dev.mako.vita.code.ui.kit.floating
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.FeedTurn
import dev.mako.vita.protocol.readDirectives
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlinx.coroutines.withContext

internal fun requestAt(indices: IntArray, line: Int): Int {
    val hit = indices.binarySearch(line)
    return if (hit >= 0) hit else (-hit - 2).coerceAtLeast(0)
}

private fun FeedView.request(at: Int) = lines[requests[at]]
private fun Line.requestTitle(): String = asked() ?: say(R.string.thread_files)

/** From so many requests on somebody would rather type than scan. */
private const val WorthAFilter = 8

private fun wordsOf(query: String) = query.split(' ', '\n', '\t').filter { it.isNotEmpty() }

/** All of what was asked, and not only as much as a title shows. */
private fun Line.request(): String = when (this) {
    is Line.Sent -> words.joinToString("\n") { it.plainText }
    is Line.Turn -> turn.prompt?.text.orEmpty()
    else -> ""
}

/** The places in [FeedView.requests] whose request or finished answer has every word of [query]. They keep their order, and with it their numbers. */
internal fun FeedView.requestsMatching(query: String): List<Int> {
    val words = wordsOf(query)
    if (words.isEmpty()) return requests.indices.toList()
    return requests.indices.filter { at ->
        val line = request(at)
        val asked = line.request()
        val reply = turnOf(line)?.takeIf { it.over }?.reply.orEmpty()
        words.all { asked.contains(it, ignoreCase = true) || reply.contains(it, ignoreCase = true) }
    }
}

/** The line of an answer that has a word somebody looks for, else its first one. */
internal fun replyLine(reply: String, query: String): String? {
    fun clean(line: String) = line.trim().trimStart('#', ' ', '*')
    val words = wordsOf(query)
    val hit = if (words.isEmpty()) null else reply.lineSequence().firstOrNull { line -> words.any { line.contains(it, ignoreCase = true) } }
    val from = hit ?: reply.take(512)
    return readDirectives(from, finished = hit != null || reply.length <= 512).text.lineSequence().map(::clean).firstOrNull { it.isNotBlank() }
}

/** What matched in one [view]. Rows are only looked up in the view they were found in. */
private class Matches(val view: FeedView, val query: String, val at: List<Int>)

/** What was on screen before a jump, with what else tells where it was, for when its line is gone. */
private class Before(val spot: Spot, val owner: String?, val turn: String?)

/** A message that is still on the computer after so long says that it is on its way. */
private const val SlowMs = 600L

@Stable
internal class RequestMap(val host: ThreadHost, val model: FeedModel, val scroll: FeedScroll) {
    private var moving: Job? = null
    private var previous by mutableStateOf<List<Before>?>(null)

    /** The line of the last jump, until the reader scrolls. Near either end of the chat it can't come to its usual place. */
    private var target by mutableStateOf<String?>(null)
    val canReturn get() = previous != null
    val available get() = model.view.value.requests.size > 1 || host.states.value.historyCursor != null

    fun open() = host.navigator.sheet { close -> Requests(this, close) }

    /** Which of the requests in [view] is being read. */
    fun current(view: FeedView): Int {
        target?.let(view::indexOf)?.let { return requestAt(view.requests, it) }
        if (scroll.following) return view.requests.lastIndex.coerceAtLeast(0)
        return requestAt(view.requests, scroll.readingAt(view::indexOf) ?: 0)
    }

    fun visit(line: Line) = jump {
        // The row of the oldest turn can stand for a message that is still on the computer.
        val turn = (line as? Line.Turn)?.turn
        turn?.prompt?.let { reach(it.id, turn.id) } ?: line.key
    }

    fun visitBookmark(id: String, loaded: Boolean) = jump { if (loaded) model.opens(id) else reach(id) }

    /** The line of a message, which is loaded where this phone does not have it. */
    private suspend fun reach(id: String, run: String? = null): String? {
        if (host.states.value.rows.any { it.sourceItemId == id || it.item.id == id || it.item.messageId == id }) return model.opens(id)
        return if (reachable) model.reveal(id, run) else null
    }

    private val reachable get() = host.connection.link.value.let { it == Link.Online || it == Link.Connecting }

    /** Nothing changes for the reader until the line is there. Whoever scrolls meanwhile stays where they are. */
    private fun jump(destination: suspend () -> String?) {
        stop()
        moving = host.scope.launch {
            val all = coroutineContext.job
            val hand = launch {
                snapshotFlow { scroll.led }.dropWhile { it }.first { it }
                target = null
                all.cancel()
            }
            val slow = launch {
                delay(SlowMs)
                if (host.session.history.value.loading) host.navigator.toast(say(R.string.thread_loading_earlier_turns))
            }
            val to = destination()
            slow.cancel()
            val view = model.view.value
            if (to != null && view.indexOf(to) != null) {
                if (previous == null) previous = scroll.spots().map { spot ->
                    val line = view.indexOf(spot.line)?.let(view.lines::get)
                    Before(spot, line?.let(::keyOwner), line?.let(view::turnOf)?.id)
                }
                target = to
                scroll.show(to)
            } else {
                hand.cancel()
                host.navigator.toast(if (!reachable) say(R.string.thread_isnt_connected, host.machine) else host.session.history.value.error ?: say(R.string.thread_that_message_isnt_in_this_thread))
            }
        }
    }

    fun restore() {
        stop()
        val saved = previous ?: return
        previous = null
        val view = model.view.value
        saved.firstOrNull { view.indexOf(it.spot.line) != null }?.let { return scroll.back(it.spot) }
        // Its turn can have folded meanwhile, and its work can be one row now.
        val line = saved.firstNotNullOfOrNull { before -> view.lines.firstOrNull { keyOwner(it) == before.owner } }
            ?: saved.firstNotNullOfOrNull { before -> view.lines.firstOrNull { before.turn != null && view.turnOf(it)?.runs?.contains(before.turn) == true } }
        if (line == null) scroll.toEnd() else scroll.back(line.key, saved.first().spot.at.coerceAtLeast(0))
    }

    /** Ends a jump that is still on its way. */
    fun stop() {
        moving?.cancel()
        target = null
    }

    /** The reader has gone on, so there is nothing to go back to. */
    fun forget() {
        stop()
        previous = null
    }

    /** The reader came to the end by themselves. A jump from there can still be on its way. */
    fun arrived() { previous = null }
}

@Composable
private fun Requests(map: RequestMap, close: () -> Unit) {
    val live = map.model.view.collectAsStateWithLifecycle().value
    var query by rememberSaveable { mutableStateOf("") }
    val found by produceState(Matches(live, "", live.requests.indices.toList()), live, query) {
        value = withContext(Dispatchers.Default) { Matches(live, query, live.requestsMatching(query)) }
    }
    val view = found.view
    val history by map.host.session.history.collectAsStateWithLifecycle()
    val colors = Vita.colors
    val at by remember(map, view) { derivedStateOf { map.current(view) } }
    val list = rememberLazyListState((at - 2).coerceAtLeast(0))
    val unloaded = live.lines.firstOrNull() is Line.Earlier
    LaunchedEffect(found.query) { if (found.query.isNotEmpty()) list.requestScrollToItem(0) }
    SheetBody(say(R.string.thread_requests_map)) {
        if (query.isNotEmpty() || live.requests.size >= WorthAFilter) TextBox(
            query, { query = it }, say(R.string.thread_detail_filter), Modifier.padding(bottom = 10.dp),
            keyboard = KeyboardOptions(imeAction = ImeAction.Search), leading = Icons.Search,
        )
        if (unloaded) Text(say(R.string.thread_detail_older_unloaded), Vita.type.small, Modifier.padding(start = 12.dp, end = 12.dp, bottom = 6.dp), color = colors.muted)
        LazyColumn(Modifier.fillMaxWidth(), state = list) {
            if (unloaded) item("earlier") {
                Text(say(when {
                    history.loading -> R.string.thread_loading_earlier_turns
                    history.error != null -> R.string.thread_could_not_load_earlier_turns_tap
                    else -> R.string.thread_load_earlier
                }), Vita.type.label, Modifier.fillMaxWidth().press(enabled = !history.loading) {
                    map.host.session.loadEarlier(map.host.scope)
                }.padding(14.dp), color = colors.muted)
            }
            if (found.at.isEmpty() && found.query.isNotBlank()) item("none") {
                Text(say(R.string.thread_detail_no_match), Vita.type.body, Modifier.padding(horizontal = 12.dp, vertical = 16.dp).semantics { liveRegion = LiveRegionMode.Polite }, color = colors.muted)
            }
            items(found.at, key = { view.request(it).key }) { index ->
                val row = view.request(index)
                val turn = view.turnOf(row)
                val here = at == index
                Row(
                    Modifier.fillMaxWidth().background(if (here) colors.lifted else colors.sheet, Shapes.tile)
                        .semantics { selected = here }.touchRow { close(); map.visit(row) }
                        .heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text((index + 1).toString(), Vita.type.small, color = if (here) colors.teal else colors.faint)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text(row.requestTitle(), Vita.type.body, maxLines = 3)
                        val reply = turn?.reply?.takeIf { turn.over }
                        val preview = remember(reply, found.query) { reply?.let { replyLine(it, found.query) } }
                        if (preview != null) Text(preview, Vita.type.small, color = colors.muted,
                            maxLines = 1)
                    }
                    when {
                        turn == null || !turn.over -> Icon(Icons.Clock, size = 17.dp, color = colors.muted)
                        turn.outcome == FeedTurn.Outcome.Failed -> Icon(Icons.Warning, size = 17.dp, color = colors.rose)
                        turn.outcome == FeedTurn.Outcome.Stopped -> Icon(Icons.Stop, size = 17.dp, color = colors.muted)
                        else -> Icon(Icons.Check, size = 17.dp, color = colors.teal)
                    }
                }
            }
        }
    }
}

/** Below the handle's way lies the button that leads to the end. */
private val HandleEnd = 68.dp
private const val HandleShare = 0.9f

/** The handle, and at least so much way for it as is worth having. */
private val HandleRoom = 128.dp

/** Only the handle takes a drag. A moving finger previews positions against a frozen list,
 * then makes one scroll on release. No history or media is fetched while scrubbing. */
@Composable
internal fun BoxScope.RequestHandle(map: RequestMap, under: Dp) {
    val list = map.scroll.list
    val view by map.model.view.collectAsStateWithLifecycle()
    var shown by remember { mutableStateOf(false) }
    var frozen by remember { mutableStateOf<FeedView?>(null) }
    var preview by remember { mutableIntStateOf(0) }
    val screen = LocalView.current
    LaunchedEffect(list) {
        snapshotFlow { list.isScrollInProgress }.collectLatest { moving ->
            if (!moving) delay(1_600)
            shown = moving
        }
    }
    val density = LocalDensity.current
    // On a track much shorter than this a finger could not tell one request from the next. The menu still leads to them.
    val roomy by remember(list, density, under) {
        derivedStateOf { with(density) { (list.layoutInfo.viewportSize.height - (under + HandleEnd).toPx()) * HandleShare >= HandleRoom.toPx() } }
    }
    val enabled = roomy && shown && map.scroll.offersEnd && view.requests.size > 2
    AnimatedVisibility(
        enabled || frozen != null, Modifier.align(Alignment.CenterEnd).padding(bottom = under + HandleEnd),
        enter = fadeIn(Springs.settle()) + scaleIn(Springs.settle(), 0.9f),
        exit = fadeOut(Springs.quick()) + scaleOut(Springs.quick(), 0.94f),
    ) {
        val colors = Vita.colors
        val current by remember(map) { derivedStateOf { map.current(view) } }
        var tall by remember { mutableIntStateOf(0) }
        val snapshot = frozen
        val points = snapshot ?: view
        val index = if (snapshot == null) current else preview
        val fraction = index.toFloat() / (points.requests.size - 1).coerceAtLeast(1)
        Box(Modifier.fillMaxHeight(HandleShare).onSizeChanged { tall = it.height }, contentAlignment = Alignment.TopEnd) {
            val label = say(R.string.thread_requests_map)
            Box(
                Modifier.offset { IntOffset(0, ((tall - 56.dp.roundToPx()).coerceAtLeast(0) * fraction).roundToInt()) }
                    .width(48.dp).height(56.dp).semantics { contentDescription = label }
                    .pointerInput(map, tall) {
                        var start = 0f
                        var distance = 0f
                        val span = (tall - 56.dp.toPx()).coerceAtLeast(1f)
                        try {
                            detectVerticalDragGestures(
                                onDragStart = {
                                    val now = map.model.view.value
                                    if (now.requests.size > 1) {
                                        frozen = now
                                        preview = map.current(now)
                                        start = preview.toFloat() / now.requests.lastIndex
                                        distance = 0f
                                    }
                                },
                                onDragEnd = { frozen?.let { map.visit(it.request(preview)) }; frozen = null },
                                onDragCancel = { frozen = null },
                            ) { change, dy ->
                                change.consume()
                                val held = frozen ?: return@detectVerticalDragGestures
                                distance += dy
                                val next = ((start + distance / span).coerceIn(0f, 1f) * held.requests.lastIndex).roundToInt()
                                if (next != preview) { preview = next; Haptics.mark(screen, false) }
                            }
                        } finally { frozen = null }
                    }.press { map.open() },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Box(Modifier.padding(end = 4.dp).width(14.dp).height(48.dp).floating(CircleShape).drawBehind {
                    val length = 8.dp.toPx()
                    drawLine(if (snapshot != null) colors.teal else colors.muted, center - Offset(0f, length), center + Offset(0f, length), 2.dp.toPx(), StrokeCap.Round)
                })
            }
            // What is left of the card beside its number and its edges. In large text three lines can be more than the track is high.
            val lines = with(density) { ((tall - 28.dp.toPx() - Vita.type.small.lineHeight.toPx()) / Vita.type.label.lineHeight.toPx()).toInt().coerceIn(1, 3) }
            if (snapshot != null) Column(
                Modifier.align(BiasAlignment(1f, 2f * fraction - 1f)).padding(start = 32.dp, end = 44.dp).widthIn(max = 304.dp).floating(Shapes.tile).padding(14.dp),
            ) {
                Text("${preview + 1} / ${snapshot.requests.size}", Vita.type.small, color = colors.teal)
                Text(snapshot.request(preview).requestTitle(), Vita.type.label, maxLines = lines)
            }
        }
    }
}
