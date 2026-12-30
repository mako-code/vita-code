package dev.mako.vita.code.thread

import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.foundation.text.contextmenu.modifier.appendTextContextMenuComponents
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.text.selection.rememberSelectionState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.composer.NowLine
import dev.mako.vita.code.data.HistoryLoad
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.ListCards
import dev.mako.vita.code.ui.MdMark
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.cardGround
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.dock.LocalLift
import dev.mako.vita.code.ui.dock.followsWords
import dev.mako.vita.code.ui.edgeFade
import dev.mako.vita.code.ui.kit.floating
import dev.mako.vita.code.ui.motion.Solid
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.motion.arriving
import dev.mako.vita.code.ui.motion.rememberArrival
import dev.mako.vita.code.ui.motion.rememberStill
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.rememberListCards
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.LiveActivityRowId
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/** How many pages load in a row before the reader has to ask. */
private const val PagesInARow = 4

/** A change in the number of rows can bring another page within reach, even while stationary. */
private data class HistoryWindow(val nearTop: Boolean, val gap: String?, val moving: Boolean, val rows: Int)

/** The conversation itself. What can't be drawn is left out and named. Its last [under] lie below the dock and fade out there. */
@Composable
internal fun FeedList(host: ThreadHost, model: FeedModel, links: ThreadLinks, state: State<FeedView>, scroll: FeedScroll, find: FindState, lit: String?, modifier: Modifier = Modifier, under: Dp = 0.dp) {
    val guard = remember(host) { FeedGuard.of(host.environmentId, host.threadId) }
    Rescue(guard)
    if (guard.stopped) Empty(say(R.string.thread_feed_broken), say(R.string.thread_feed_broken_detail), action = say(R.string.thread_try_again)) { guard.tryAgain() }
    else GuardedList(host, model, links, state, scroll, find, lit, guard, modifier, under)
}

/** How strongly saved lines show while newer ones are on their way. A quick sync never dims them. */
@Composable
private fun rememberDimmed(host: ThreadHost, loaded: Boolean): Animatable<Float, AnimationVector1D> {
    val phase by host.session.phase.collectAsStateWithLifecycle()
    val link by host.connection.link.collectAsStateWithLifecycle()
    val syncing = loaded && phase == ThreadPhase.Saved && link == Link.Online
    val shown = remember { Animatable(1f) }
    LaunchedEffect(syncing) {
        if (syncing) delay(900)
        shown.animateTo(if (syncing) 0.76f else 1f, Springs.settle())
    }
    return shown
}

@Composable
private fun GuardedList(host: ThreadHost, model: FeedModel, links: ThreadLinks, state: State<FeedView>, scroll: FeedScroll, find: FindState, lit: String?, guard: FeedGuard, modifier: Modifier, under: Dp) {
    val view = state.value
    val scope = rememberCoroutineScope()
    val list = scroll.list
    val arrival = rememberArrival(scroll)
    val dimmed = rememberDimmed(host, view.loaded)
    val dims by remember(dimmed) { derivedStateOf { dimmed.value < 1f } }
    val colors = Vita.colors
    val focus = LocalFocusManager.current
    val opened by model.opened.collectAsStateWithLifecycle()
    val history by host.session.history.collectAsStateWithLifecycle()
    // Read here, so that opening a section of an answer takes its lines in and out of the list.
    val said = if (view.hasFolds) remember(view.lines) { derivedStateOf { view.listed() } }.value else view.lines
    // What runs on after the turn has no step of its own, so it gets the line that is the way to it.
    val behind by remember(host) { derivedStateOf { host.doing?.takeIf { it.kind == NowLine.Kind.Working && it.since == null }?.text } }
    // The conversation can have one of its own already: as a turn begins, what runs behind is told to be over only a picture later.
    val lines = remember(said, behind) { behind?.takeIf { view.indexOf(LiveActivityRowId) == null }?.let { said + Line.Entry(LiveActivityRowId, FeedEntry.Thinking(LiveActivityRowId, 0, null, it), rail = StepRail(going = Going.Now)) } ?: said }
    // Appending a temporary activity row never moves an existing message.
    val places = remember(said) {
        if (said === view.lines) null else HashMap<String, Int>(said.size * 2).apply {
            said.forEachIndexed { index, line -> put(line.key, index) }
        }
    }
    val indexOf = { key: String ->
        when {
            key == LiveActivityRowId && lines.size > said.size -> said.size
            places != null -> places[key]
            else -> view.indexOf(key)
        }
    }
    // Read here, so that the page hears of a message that opens or closes. No line comes or goes with that.
    val open = opened
    KeepPlace(scroll, lines.size, { key ->
        when (val line = indexOf(key)?.let { lines.getOrNull(it) }) {
            is Line.Turn -> line.open
            is Line.Sent -> isOpen(line, open)
            else -> null
        }
    }, { key -> indexOf(key)?.let { (lines.getOrNull(it) as? Line.Sent)?.joinsNext } == true }, indexOf)
    val activity = LocalActivity.current
    DisposableEffect(guard, scroll, activity) {
        val here = scroll::place
        guard.place = here
        onDispose {
            if (guard.place === here) {
                if (activity?.isChangingConfigurations == true) guard.leaves(here())
                guard.place = null
            }
        }
    }

    // Older rows load before the reader reaches them.
    LaunchedEffect(scroll) {
        var row = 0
        snapshotFlow {
            val info = list.layoutInfo
            val near = info.visibleItemsInfo.firstOrNull()?.index ?: Int.MAX_VALUE
            val first = near < 14
            val gap = info.visibleItemsInfo.firstOrNull { it.key.toString().startsWith("gap:") }?.key?.toString()
            HistoryWindow(first && !scroll.following, gap, list.isScrollInProgress, info.totalItemsCount)
        }.collect { (top, gap, moving) ->
            val load = host.session.history.value
            // Pages of folded turns are only a few rows. Whoever goes on upwards need not ask for each.
            if (moving) row = 0
            if (load.loading || load.error != null) return@collect
            if (gap != null) host.session.loadGap(host.scope, gap.removePrefix("gap:"))
            else if (top && host.states.value.historyCursor != null && row < PagesInARow) {
                row++
                host.session.loadEarlier(host.scope).join()
            } else if (!top) row = 0
        }
    }

    val selection = rememberSelectionState()
    LaunchedEffect(selection) { snapshotFlow { selection.selectedTexts.isNotEmpty() }.filter { it }.collect { scroll.letGo() } }

    val arriving = AnswerTouch(host.graph.prefs, view.reply,
        view.loaded && view.live && !view.late && !scroll.offersEnd)

    val away = animateFloatAsState(if (scroll.offersEnd) 1f else 0f, Springs.settle(), label = "dusk")
    var opening by remember { mutableStateOf(0) }
    val moving = opening > 0
    LaunchedEffect(opening) {
        if (opening > 0) {
            drawn(MovesMs)
            opening = 0
        }
    }
    val folds by model.folds.collectAsStateWithLifecycle()
    var folding by remember { mutableStateOf(false) }
    val before = remember { intArrayOf(folds) }
    LaunchedEffect(folds) {
        if (folds != before[0]) {
            before[0] = folds
            // However long a picture takes: rows that come to know that they can move in the same picture in which lines come or go
            // set out from the edge of the screen. So what was told last is drawn first, then they know it, and then the turn folds.
            repeat(2) { withFrameNanos { } }
            folding = !scroll.led || scroll.following
            if (folding) repeat(2) { withFrameNanos { } }
        }
        model.ready.value = folds
        if (folding) {
            drawn(MovesMs)
            folding = false
        }
    }
    // One instance for all rows, or every row would be drawn again with each new word.
    val change = remember(scroll) {
        { act: () -> Unit ->
            // The touched row stays where it is, so the end is let go of.
            scroll.letGo()
            opening++
            // The rows have to be known as movable for one picture, or they come in from the edge of the screen instead of making room.
            scope.launch {
                repeat(2) { withFrameNanos { } }
                act()
            }
            Unit
        }
    }

    val known = remember { KnownRows() }
    // A history page can arrive while a turn is folding. Its rows change list indices,
    // but stay under the reader's finger. Only animate the original page.
    val oldest = view.turns.firstOrNull()?.id
    val foldStart = remember(folding, folds) { oldest }
    val animateRows = moving || (folding && oldest == foldStart)
    val loose = animateRows && known.mayMove(lines)
    SideEffect { known.composed(lines, animateRows, loose) }

    // Folded turns that follow each other lie in one card, whose edges go with its rows.
    val rows = remember(lines) { lines.filter { it is Line.Turn && !it.open } }
    val widest = with(LocalDensity.current) { Widest.toPx() }
    // The layout is another one with every picture that scrolls, and only its width counts here.
    val narrow by remember(list, widest) { derivedStateOf { list.layoutInfo.viewportSize.width <= widest } }
    val cards = rememberListCards(remember(rows) { rows.map { it.key } }, remember(rows) { rows.map { (it as Line.Turn).place } }, TurnRound, animated = loose && narrow)
    val turns = remember(scroll, model) { TurnActs(host, model, scroll, change) }

    val dock = LocalDockHeight.current
    val lift = LocalLift.current
    val lifting = lift.flying
    val sent = lifting?.let { key -> lines.indexOfLast { it is Line.Sent && it.message.id == key }.takeIf { it >= 0 } }
    // A provisional bubble can leave the feed for the queue. When it returns it starts a
    // new turn, and must not resume halfway through the old send animation over the reply.
    if (lifting != null && sent != null) DisposableEffect(lift, lifting) {
        onDispose { lift.finish(lifting) }
    }

    // A message that was just sent is whole in every picture, and nothing crosses it: it does not fade in, and the line that says who works, which
    // can stand above it first, is below it at once. Rows set out in the very picture in which the lines change, so it has to be known in that one,
    // and only until it is drawn.
    val newest = remember(lines) { Newest.of(lines) }
    var stood by remember { mutableStateOf(newest) }
    val passes = newest.passes(stood)
    LaunchedEffect(newest.key, newest.below) {
        if (passes) repeat(2) { withFrameNanos { } }
        stood = newest
    }

    val shown = remember { arrayOf(lines) }
    val firstLine = with(LocalDensity.current) { (AnswerTop.toPx() + Vita.type.body.lineHeight.toPx()).toInt() }
    val ends = remember(lines, folding && loose) {
        if (folding && loose) Snapshot.withoutReadObservation { Ends.of(shown[0], lines, list.layoutInfo, firstLine) } else null
    }
    SideEffect { shown[0] = lines }
    val still = rememberStill()

    if (!still && ends != null && ends.replies.isNotEmpty()) {
        LaunchedEffect(ends) { ends.remaining.animateTo(0f, Springs.settle()) }
    }
    val lastWords = rememberLastWords(scroll, lines.lastOrNull()?.key)

    Box(modifier.fillMaxSize()) {
        MenuWithOwnFirst(OwnEntries) {
            SelectionContainer(
                selection,
                Modifier.appendTextContextMenuComponents {
                    item(QuoteKey, say(R.string.thread_quote_action)) {
                        val words = selection.selectedTexts.joinToString("\n") { it.text }
                        close()
                        selection.clear()
                        host.quote(model, words)
                    }
                    item(ReadKey, say(R.string.thread_read_from_here)) {
                        val words = selection.selectedTexts.firstOrNull()?.text.orEmpty()
                        close()
                        selection.clear()
                        host.readFrom(model, view, words)
                    }
                },
            ) {
                LazyColumn(
                    Modifier.fillMaxSize().edgeFade(colors.ground, 14.dp) { if (list.canScrollBackward) 1f else 0f }.dusk(colors.ground, under) { away.value }
                        .then(if (rows.isEmpty()) Modifier else Modifier.cardGround(cards))
                        .reflows(scroll)
                        .guardedBy(guard) { scroll.onHeight(it, dock.correction); known.measured() }
                        .arriving(arrival)
                        .nestedScroll(scroll.input)
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                                if (waitForUpOrCancellation(PointerEventPass.Final) != null) focus.clearFocus()
                            }
                        },
                    state = list,
                    contentPadding = PaddingValues(top = 6.dp, bottom = under + FeedEnd),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    itemsIndexed(lines, key = { _, line -> line.key }, contentType = { _, line -> kindOf(line) }) { index, line ->
                        val found = find.marks[line.key].orEmpty()
                        val moves = loose && !still
                        // The list has to know a row that stands all the same, or it would come in from the edge once it may move.
                        val stands = moves && passes && (index >= newest.at || line.key == LiveActivityRowId)
                        // A fading step can peek out below the final reply and look like part of it.
                        // Remove collapsed steps immediately. The summary and reply still move together.
                        val goes: FiniteAnimationSpec<Float>? = if (folding && !moving) null else Springs.settle()
                        val reply = ends?.replyFor(line, index)
                        val motion = when {
                            !moves -> Modifier
                            stands -> Modifier.animateItem(null, null, snap())
                            reply != null -> Modifier.animateItem(null, null, goes).offset {
                                val distance = reply.distance(list)
                                IntOffset(0, if (distance == 0) 0 else (distance * ends.remaining.value).toInt())
                            }
                            ends?.standsAtOnce(line.key, index) == true -> Modifier.animateItem(null, null, goes)
                            else -> Modifier.animateItem(if (ends?.isNew(line.key) == true) tween(160, delayMillis = ArrivesMs) else Springs.settle(), Springs.settle(), goes)
                        }
                        // What makes room lies over what comes and goes, like a page that is pushed down or up, so words never lie on words.
                        val ground = if (moves) Modifier.background(colors.ground) else Modifier
                        val own = line is Line.Guest || line is Line.Sent && line.pending != null
                        // The ground too comes only when the message has left its place, or it would lie on the message.
                        val place = motion.then(if (sent != null && index > sent) Modifier.followsWords(lift) else Modifier).then(ground)
                            .then(if (dims && !own) Modifier.graphicsLayer { alpha = dimmed.value } else Modifier).nestedScroll(scroll.within).widthIn(max = Widest)
                        Guarded(guard, line, place) {
                            CompositionLocalProvider(LocalLastWords provides lastWords.takeIf { index == lines.lastIndex }) {
                                val tinted = lit != null && lit == keyOwner(line)
                                // What goes on in a row can be drawn under the window only while the row is plain and stands.
                                Solid({ !tinted && !folding && !moving && dimmed.value == 1f }) {
                                    val block = line as? Line.Block
                                    val edges = if (block == null) AnswerEdges.Single else lines.answerEdges(index, block)
                                    val reveal = !folding && block != null && block.messageId == arriving
                                    LineRow(host, model, links, line, edges, reveal, history, isOpen(line, opened), found, tinted, Modifier.fillMaxWidth(), cards, turns, change)
                                }
                            }
                        }
                    }
                    room(scroll)
                }
            }
        }
        JumpToEnd(scroll.offersEnd, lift.flying != null, view.arrived, under) { host.requestMap?.forget(); scroll.toEnd() }
    }
}

/**
 * Whether the rows may move. The list takes a row whose number changes in the picture in which it learns that it can move for one that was out of
 * sight, and lets it come in from the edge of the screen, however long it has stood there. So rows begin to move only with the lines that are
 * there already, and lines that change before the list has measured such rows are at their places at once.
 */
private class KnownRows {
    private var lines: List<Line> = emptyList()
    private var told = false
    private var known = false
    private var again by mutableIntStateOf(0)

    fun mayMove(now: List<Line>): Boolean {
        if (known || now === lines || now.size == lines.size && now.indices.all { now[it].key == lines[it].key }) return true
        // Asked once more when these are the lines that are there.
        again
        return false
    }

    fun composed(now: List<Line>, wanted: Boolean, may: Boolean) {
        lines = now
        told = may
        if (!may) known = false
        if (wanted && !may) again++
    }

    fun measured() { known = told }
}

/** The last message that was sent: where it is, and whether the line that says who works is [below] it. Null when nobody works. */
private class Newest(val key: String?, val at: Int, val below: Boolean?) {
    fun passes(before: Newest) = key != before.key || below != null && before.below != null && below != before.below

    companion object {
        fun of(lines: List<Line>): Newest {
            val at = lines.indexOfLast { it is Line.Sent }
            val works = lines.indexOfLast { it.key == LiveActivityRowId }
            return Newest(lines.getOrNull(at)?.key, if (at < 0) Int.MAX_VALUE else at, if (works < 0) null else works > at)
        }
    }
}

/**
 * What a turn that ends does to the rows in the picture in which its steps go. Those in sight that stay go to their new places. What was out of
 * sight stands at its own at once, and so does the row that comes in place of the steps, which covers them while they fade: otherwise the last
 * answer would come across an empty page, and words would lie on words. An answer that arrives together with the end is no different, for it is
 * what one reads. What is new below it comes when that is at its place.
 */
private class Ends(
    private val before: Set<String>, private val seen: Set<String>, private val last: Int,
    val replies: Map<String, ReplyMove>, private val lines: List<Line>,
) {
    val remaining by lazy(LazyThreadSafetyMode.NONE) { Animatable(1f, visibilityThreshold = 0.0005f) }

    // The list measures one paragraph at a time. If the last one was hidden behind the composer,
    // a separate placement animation would let it overtake the paragraphs already on screen.
    class ReplyMove(private val key: String, private val top: Int) {
        private var initial: Int? = null

        // Measure the change once. Subsequent scrolling still moves the whole answer.
        fun distance(list: LazyListState): Int = initial ?: run {
            val row = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
            (if (row == null) 0 else top - row.offset).also { initial = it }
        }
    }

    fun replyFor(line: Line, index: Int): ReplyMove? = when (line) {
        // Keep the new summary directly above a readable reply as the tool steps disappear.
        is Line.Entry -> if (line.entry is FeedEntry.Fold && isNew(line.key)) {
            (lines.getOrNull(index + 1) as? Line.Block)?.let { replies[it.messageId] }
        } else null
        is Line.Block -> replies[line.messageId]
        is Line.Pictures -> replies[line.messageId]
        is Line.Template -> replies[line.messageId]
        is Line.ReplyFooter -> replies[line.messageId]
        else -> null
    }

    fun isNew(key: String) = key !in before
    fun standsAtOnce(key: String, index: Int) = if (isNew(key)) index <= last else key !in seen

    companion object {
        /** Null when nothing goes that was in sight. */
        fun of(before: List<Line>, now: List<Line>, info: LazyListLayoutInfo, /** So far down in a row its first line ends. */ firstLine: Int): Ends? {
            val keys = now.mapTo(HashSet()) { it.key }
            val rows = info.visibleItemsInfo.filter { it.index < info.totalItemsCount - 1 }
            if (rows.all { it.key in keys }) return null
            val known = before.mapTo(HashSet()) { it.key }
            // Of one that has only just come in at the lower edge nothing can be read yet.
            val edge = info.viewportEndOffset - info.afterContentPadding
            val visible = rows.filter {
                it.offset + minOf(it.size, firstLine) <= edge
            }.associate { it.key.toString() to it.offset }
            val replies = mutableMapOf<String, ReplyMove>()
            for (line in now) {
                if (line !is Line.Block) continue
                val anchor = visible[line.key] ?: continue
                replies.getOrPut(line.messageId) { ReplyMove(line.key, anchor) }
            }
            val last = now.indexOfLast { it.key in known || it is Line.Block || it is Line.Pictures || it is Line.Template }
            return Ends(known, visible.keys, last, replies, now)
        }
    }
}

/** Longer lines are hard to read. */
private val Widest = 760.dp

/** So long rows may take to make room for others. */
private const val MovesMs = 900L

/** After so long a row that makes room, or goes up, is at its place. */
private const val ArrivesMs = 280

/** Waits by the clock that rows move by, so that a phone that is behind with drawing never cuts their way short. */
private suspend fun drawn(ms: Long) {
    val end = withFrameNanos { it } + ms * 1_000_000
    while (withFrameNanos { it } < end) Unit
}

private val QuoteKey = Any()
private val ReadKey = Any()
private val OwnEntries = listOf(QuoteKey, ReadKey)

private fun kindOf(line: Line): Any = when (line) {
    is Line.Block -> line.block.javaClass
    is Line.Entry -> line.entry.javaClass
    else -> line.javaClass
}

private fun isOpen(line: Line, opened: Opened): Boolean = when (line) {
    is Line.Step -> line.activity.id in opened.steps
    is Line.Sent, is Line.Turn -> line.key in opened.steps
    is Line.Entry -> (line.entry as? FeedEntry.Group)?.first?.id in opened.steps
    else -> false
}

/** The message or entry a line belongs to, for lighting it up after a jump. */
internal fun keyOwner(line: Line): String = when (line) {
    is Line.Block -> line.messageId
    is Line.Pictures -> line.messageId
    is Line.Template -> line.messageId
    is Line.Sent -> line.message.id
    is Line.Step -> line.activity.item.id
    is Line.Entry -> (line.entry as? FeedEntry.Group)?.first?.item?.id ?: line.key
    else -> line.key
}

@Composable
private fun LazyItemScope.LineRow(
    host: ThreadHost, model: FeedModel, links: ThreadLinks, line: Line, edges: AnswerEdges, reveal: Boolean, history: HistoryLoad, open: Boolean, found: List<MdMark>, lit: Boolean, place: Modifier, cards: ListCards, turns: TurnActs,
    change: (() -> Unit) -> Unit,
) {
    // Steps keep a little distance to the words before them.
    val begins = when (line) {
        is Line.Step -> !line.rail.above
        is Line.Entry -> line.onRail && !line.rail.above
        is Line.Woken -> !line.rail.above
        is Line.Inspections -> !line.rail.above
        else -> false
    }
    val modifier = (if (lit) place.background(Vita.colors.iris.copy(alpha = 0.1f)) else place).then(if (begins) Modifier.padding(top = 9.dp) else Modifier)
    when (line) {
        is Line.Block -> BlockRow(host, links, line, found, modifier, edges, reveal) { change { model.toggleAnswer(line.messageId) } }
        is Line.Pictures -> PicturesRow(host, line, modifier)
        is Line.Files -> SentMedia(host, line.attachments, null, modifier.padding(horizontal = 24.dp, vertical = 6.dp))
        is Line.ReplyFooter -> DisableSelection {
            if (line.results == null || line.runId == null) ActionsRow(host, model, line, turns, modifier)
            else Column(modifier) {
                ResultRow(host, line.runId, line.results)
                ActionsRow(host, model, line, turns, Modifier)
            }
        }
        is Line.Template -> DisableSelection { TemplateRow(host, line.template, modifier) }
        is Line.Handover -> {
            val config by host.connection.config.collectAsStateWithLifecycle()
            Aside(say(R.string.thread_next_message_to, handoffTarget(config, line.change)), modifier)
        }
        is Line.Merged -> Aside(say(R.string.thread_merge_waits), modifier)
        is Line.PlanActions -> DisableSelection { PlanActionsRow(host, model, line, modifier) }
        is Line.Steps -> DisableSelection { PlanRow(host, line.plan, line.live, modifier) }
        // Holding a message opens its menu, which copies it.
        is Line.Sent -> DisableSelection { SentRow(host, line, open, found, { turns.toggle(line, open) }, turns, modifier) }
        is Line.Room -> Spacer(modifier.height(CardGap))
        is Line.Turn -> DisableSelection { TurnRow(host, line, open, cards, turns, modifier) }
        is Line.Step -> if (line.activity.item.type == "subagent") DisableSelection { AgentRow(host, line.activity.item, line.rail, modifier) }
        else StepRow(host, line.activity, line.rail, open, modifier, { change { model.toggleStep(line.activity) } }, line.peeks)
        is Line.Earlier -> EarlierRow(line.seam == null, history.loading, history.error, modifier) {
            if (line.seam == null) host.session.loadEarlier(host.scope) else host.session.loadGap(host.scope, line.seam)
        }
        is Line.Waiting -> WaitingRow(line.failed, modifier) { host.scope.launch { host.session.loadWork(line.anchorId) } }
        is Line.Again -> DisableSelection { AgainRow(host, { model.view.value }, line, modifier) }
        is Line.Setup -> WorktreeSetup(host, modifier.padding(horizontal = 12.dp))
        is Line.Guest -> GuestMessage(host, line.message, modifier.padding(horizontal = 12.dp))
        is Line.Inspections -> DisableSelection { InspectionsRow(line, modifier) { change { model.toggleInspections(line) } } }
        is Line.Woken -> DisableSelection { WokenRow(line, modifier) { change { model.toggleLine(line.key) } } }
        is Line.Entry -> EntryRow(host, model, line, open, modifier, change)
    }
}

@Composable
private fun EntryRow(host: ThreadHost, model: FeedModel, line: Line.Entry, open: Boolean, modifier: Modifier, change: (() -> Unit) -> Unit) {
    when (val entry = line.entry) {
        is FeedEntry.Fold -> DisableSelection {
            FoldRow(entry, line.tally, line.cause, line.recap, modifier, onAgents = { host.openAgents() }) {
                change {
                    model.toggleRun(entry.runId, line.tally?.failure)
                    if (!entry.expanded) entry.deferred.forEach { anchor -> host.scope.launch { host.session.loadWork(anchor) } }
                }
            }
        }
        is FeedEntry.Toggle -> DisableSelection { ToggleRow(entry, line.rail, modifier) { change { model.openGroup(entry.groupId, !entry.expanded) } } }
        is FeedEntry.Thinking -> DisableSelection { ThinkingRow(entry, line.rail, modifier) }
        is FeedEntry.Html -> HtmlRender(host, entry.render, modifier.padding(horizontal = 12.dp, vertical = 8.dp), entry.createdAt)
        is FeedEntry.App -> McpApp(host, entry.row.item, entry.row.sourceThreadId, entry.app, modifier.padding(horizontal = 24.dp, vertical = 8.dp))
        is FeedEntry.Images -> ViewedImages(host, entry.images, modifier.railBeside(line.rail).padding(start = StepStart, end = 24.dp, top = 2.dp, bottom = 10.dp))
        is FeedEntry.Widget -> TimedAside(say(R.string.thread_the_agent_made_a_home_screen), entry.createdAt, modifier)
        is FeedEntry.Group -> {
            val toggle = entry.agentToggle
            if (toggle != null) {
                DisableSelection {
                    Box(modifier.fillMaxWidth().railBeside(line.rail).padding(start = StepStart - 8.dp), contentAlignment = Alignment.CenterStart) {
                        Word(if (toggle.expanded) say(R.string.thread_show_fewer_agents) else many(R.plurals.thread_more_agents, toggle.count), color = Vita.colors.muted) { change { model.openGroup(toggle.groupId, !toggle.expanded) } }
                    }
                }
            } else {
                SoloRow(host, entry, line.reason, line.rail, open, modifier, line.rail.going == Going.Now) { change { model.toggleStep(entry.first) } }
            }
        }
        is FeedEntry.Message, is FeedEntry.Sent, is FeedEntry.Turn -> Unit
    }
}

/** Lets the text go dark before the dock. Away from the end it begins above the button that leads back there, so that no words lie under it. */
private fun Modifier.dusk(ground: Color, under: Dp, away: () -> Float) = drawWithCache {
    val distance = away()
    val below = under.toPx()
    val reach = lerp(26.dp.toPx(), 66.dp.toPx(), distance)
    val top = size.height - below - reach
    val clear = ground.copy(alpha = 0f)
    val shade = Brush.verticalGradient(0f to clear, reach * 0.55f / (reach + below) to ground.copy(alpha = lerp(0.3f, 0.72f, distance)), reach / (reach + below) to ground.copy(alpha = lerp(0.6f, 0.94f, distance)), 1f to ground, startY = top, endY = size.height)
    onDrawWithContent {
        drawContent()
        drawRect(shade, Offset(0f, top), Size(size.width, size.height - top))
    }
}

/** The way back to the end, at the side, where the text has already faded. It says how many messages came meanwhile. */
@Composable
private fun BoxScope.JumpToEnd(shown: Boolean, /** A message comes up where the button is, so it does not fade over it. */ yields: Boolean, arrived: List<String>, under: Dp, onClick: () -> Unit) {
    // The last one there was when the reader left the end. Older ones that load later stand before it.
    var before by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(shown) { if (shown) before = arrived.lastOrNull() }
    AnimatedVisibility(
        shown, Modifier.align(Alignment.BottomEnd).padding(end = 17.dp, bottom = under + 7.dp),
        enter = fadeIn(Springs.settle()) + scaleIn(Springs.spatial(), 0.8f), exit = if (yields) ExitTransition.None else fadeOut(Springs.quick()) + scaleOut(targetScale = 0.9f),
    ) {
        val colors = Vita.colors
        val fresh = arrivedSince(arrived, before)
        val spoken = if (fresh > 0) many(R.plurals.thread_jump_to_new, fresh) else say(R.string.thread_jump_to_latest)
        Box(Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp).semantics { contentDescription = spoken }.press(onClick = onClick), contentAlignment = Alignment.Center) {
            Row(
                Modifier.padding(3.dp).floating(CircleShape).heightIn(min = 42.dp).widthIn(min = 42.dp).padding(horizontal = if (fresh > 0) 13.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
            ) {
                if (fresh > 0) Text("$fresh", Vita.type.label.copy(fontFeatureSettings = "tnum"), color = colors.iris, maxLines = 1)
                Icon(DownArrow, size = 20.dp)
            }
        }
    }
}

/** How many of [arrived] came after [last]. None when that one is gone, since then nothing is known. */
internal fun arrivedSince(arrived: List<String>, last: String?): Int = arrived.lastIndexOf(last).let { if (it < 0) 0 else arrived.lastIndex - it }

private const val DownArrow = Icons.Down
