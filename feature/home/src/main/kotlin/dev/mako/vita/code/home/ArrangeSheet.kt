package dev.mako.vita.code.home

import androidx.annotation.StringRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.Squircle
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.WithoutRowLines
import dev.mako.vita.code.ui.cardRow
import dev.mako.vita.code.ui.kit.Figures
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.HomePart
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.Move
import dev.mako.vita.protocol.SettledFirstCount
import dev.mako.vita.protocol.ThreadSection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface Piece {
    val key: String
    val part: HomePart

    data class Head(override val part: HomePart, val count: Int, val open: Boolean) : Piece {
        override val key get() = "head:$part"
    }

    data class Card(val thread: HomeThread, override val part: HomePart) : Piece {
        override val key get() = thread.key
    }
}

private val HomePart.opens: Boolean get() = this == HomePart.Snoozed || this == HomePart.Settled

/** A part without a thread shows only where one can be put there. [belongs] is where a pinned one would go. */
private fun pieces(parts: Map<HomePart, List<HomeThread>>, open: Set<HomePart>, limit: Int, settled: Int, belongs: (HomeThread) -> HomePart): List<Piece> {
    fun threads(part: HomePart) = parts[part].orEmpty()
    return HomePart.entries.flatMap { part ->
        val threads = threads(part)
        val shows = threads.isNotEmpty() || when (part) {
            HomePart.Pinned, HomePart.Settled -> true
            HomePart.Recent -> open.isNotEmpty() || threads(HomePart.Pinned).any { threads(belongs(it)).isEmpty() }
            else -> false
        }
        if (!shows) return@flatMap emptyList()
        val shown = !part.opens || part in open
        listOf(Piece.Head(part, if (part == HomePart.Settled) maxOf(settled, threads.size) else threads.size, shown)) +
            if (shown) threads.take(if (part == HomePart.Settled) limit else Int.MAX_VALUE).map { Piece.Card(it, part) } else emptyList()
    }
}

/** How far a card reaches beyond its words. It only shows while the card is in the hand. */
private val Beyond = 8.dp

/** Where a card may go. [own] is the part its thread belongs to by what it does, and [arranges] whether threads keep a place in the part they stand in. */
private class Reach(val from: HomePart, val own: HomePart, val arranges: Boolean) {
    /**
     * Where in [rest] the card goes that is held over [place] there, or null when it stays. It came from [start]. Held
     * over a part that is not for it, it goes to the nearest end of the one that is.
     */
    fun place(rest: List<Piece>, place: Int, start: Int): Int? {
        val part = rest.getOrNull(place - 1)?.part ?: return null
        if (part == from) return if (arranges) place else start
        if (part == HomePart.Pinned || part == HomePart.Settled) return place
        val home = if (from.byItself) from else if (rest.any { it is Piece.Head && it.part == own }) own else HomePart.Recent
        if (part == home) return place
        val first = rest.indexOfFirst { it.part == home }
        return if (first < 0) null else if (part < home) first + 1 else rest.indexOfLast { it.part == home } + 1
    }
}

/** The order while a card is in the air: a copy of the list that follows the finger. */
@Stable
private class DragState(val list: LazyListState) {
    var key by mutableStateOf<String?>(null)
    var reach by mutableStateOf(Reach(HomePart.Recent, HomePart.Recent, arranges = true))
    var start = 0
    var draft by mutableStateOf<List<Piece>?>(null)

    /** Where the middle of the card is held, in list coordinates. */
    var at by mutableFloatStateOf(0f)

    /** How strongly the held card pulls the list up or down: nothing in the middle, more towards an edge. */
    fun pull(): Float {
        val height = list.layoutInfo.viewportEndOffset.toFloat()
        val zone = height * 0.14f
        return (if (at < zone) (at - zone) / zone else if (at > height - zone) (at - height + zone) / zone else 0f).coerceIn(-1.4f, 1.4f)
    }

    /** The list itself, to know where a card stands while it is being placed. */
    var place: LayoutCoordinates? = null

    /** How far the finger holds the card from its place at the moment. */
    private var away = 0f

    /** Reads the card's place in the pass that sets it. The list's own account is a frame old, and the card would jump at each swap. */
    fun awayFrom(card: LayoutCoordinates?, height: Int): Float {
        val within = place?.takeIf { it.isAttached }
        if (card != null && within != null) away = at - within.localPositionOf(card, Offset.Zero).y - height / 2f
        return away
    }

    private var landing by mutableStateOf<Pair<String, Animatable<Float, AnimationVector1D>>?>(null)

    /** How far a card that was let go still is from its place. */
    fun left(key: String): Float = landing?.takeIf { it.first == key }?.second?.value ?: 0f

    /** Lets go of the card, which then glides from the finger into its place. */
    fun letGo(scope: CoroutineScope) {
        val held = key ?: return
        val way = Animatable(away)
        landing = held to way
        key = null
        scope.launch {
            way.animateTo(0f, Springs.spatial())
            if (landing?.second === way) landing = null
        }
    }

    /** Moves the card over what now lies under it. Returns whether it changed places. */
    fun settle(): Boolean {
        val held = key ?: return false
        val now = draft ?: return false
        val index = now.indexOfFirst { it.key == held }
        val under = list.layoutInfo.visibleItemsInfo.find { it.key != held && at >= it.offset && at < it.offset + it.size } ?: return false
        val target = now.indexOfFirst { it.key == under.key }
        if (target < 0 || index < 0) return false
        val card = now[index] as? Piece.Card ?: return false
        val rest = now.toMutableList().apply { removeAt(index) }
        val place = reach.place(rest, target.coerceIn(1, rest.size), start) ?: return false
        val part = (rest.getOrNull(place - 1) ?: return false).part
        if (place == index && part == card.part) return false
        rest.add(place, Piece.Card(card.thread, part))
        // The list keeps its first row in place, which would drag it along with the card.
        if (list.firstVisibleItemIndex == index || list.firstVisibleItemIndex == place) list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
        draft = rest
        return true
    }
}

/** What letting go of the card does. */
@StringRes
private fun Reach.verb(to: HomePart): Int? = when {
    from == to -> if (arranges) R.string.home_move else null
    to == HomePart.Settled -> R.string.home_settle
    to == HomePart.Pinned -> R.string.home_pin
    to == HomePart.Snoozed || from.byItself -> null
    from == HomePart.Pinned -> R.string.home_unpin
    from == HomePart.Settled -> R.string.home_reopen
    else -> R.string.home_wake
}

/** Every thread on one tall sheet, to put in order by hand. */
internal fun Navigator.arrange(actions: HomeActions) = sheet { Arrange(actions) }

/** What a place in the list is worth: until the thread works again, for good, or nothing where projects order the threads. */
internal enum class Arranged { UntilWork, ForGood, ByProject }

@Composable
internal fun Arrange(actions: HomeActions) {
    val prefs = LocalGraph.current.prefs
    val state by actions.store.state.collectAsStateWithLifecycle()
    val newest by prefs.state(DevicePrefs.workingSection)
    val folders by prefs.state(DevicePrefs.groupByProject)
    // Agents that begin and end would move the rows, and take away the card in the hand. Only the user moves something here.
    val placement by actions.store.placements.collectAsStateWithLifecycle(actions.store.snapshot)
    val parts = remember(state.turn, state.loaded, state.machines, placement) {
        val places = actions.store.atWork().withIndex().associate { (place, key) -> key to place }
        actions.store.snapshot.parts.mapValues { (part, threads) -> if (part == HomePart.Now) threads.sortedBy { places[it.key] ?: Int.MAX_VALUE } else threads }
    }
    ArrangeList(actions, state, parts, if (folders) Arranged.ByProject else if (newest) Arranged.UntilWork else Arranged.ForGood)
}

@Composable
internal fun ArrangeList(actions: HomeActions, state: HomeState, parts: Map<HomePart, List<HomeThread>>, arranged: Arranged) {
    val store = actions.store
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(emptySet<HomePart>()) }
    DisposableEffect(store, HomePart.Settled in open) {
        store.arranging.value = HomePart.Settled in open
        onDispose { store.arranging.value = false }
    }
    var limit by remember { mutableStateOf(SettledFirstCount) }
    var saving by remember { mutableStateOf(false) }
    // Most of the settled ones are still with their computers.
    val known = state.items.firstNotNullOfOrNull { item -> (item as? HomeItem.Shelf)?.takeIf { it.section == ThreadSection.Settled }?.count } ?: 0
    val settled = remember(open, limit, parts, known) { pieces(parts, open, limit, known, actions::belongs) }
    val list = rememberLazyListState()
    val drag = remember(list) { DragState(list) }
    // Someone else changed the order meanwhile, so the card has no place to come from anymore.
    val signature = remember(settled) { settled.map { it.key to ((it as? Piece.Card)?.thread?.shell?.let { row -> row.pinOrderKey to row.activeOrderKey }) } }
    LaunchedEffect(signature) {
        drag.letGo(scope)
        drag.draft = null
    }
    val speed = with(LocalDensity.current) { 360.dp.toPx() }
    LaunchedEffect(drag.key, speed) {
        if (drag.key == null) return@LaunchedEffect
        // Frames are asked for only while the card is at an edge and there is more to see beyond it.
        snapshotFlow { drag.pull().let { it < 0f && list.canScrollBackward || it > 0f && list.canScrollForward } }.collectLatest { pulls ->
            if (!pulls) return@collectLatest
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val seconds = ((now - last) / 1e9f).coerceAtMost(0.032f)
                last = now
                if (list.scrollBy(drag.pull() * speed * seconds) != 0f && drag.settle()) Haptics.tick(view)
            }
        }
    }

    fun reach(piece: Piece.Card) = Reach(piece.part, actions.belongs(piece.thread), arranges = arranged != Arranged.ByProject || piece.part == HomePart.Pinned || piece.part == HomePart.Now)

    fun drop(key: String, to: HomePart, move: Move?) {
        saving = true
        // The sheet can be closed before the computer has answered. What was dropped goes its way all the same.
        scope.launch { withContext(NonCancellable) {
            val problem = actions.drop(key, to, move)
            saving = false
            drag.draft = null
            if (problem != null) actions.problem(sayCount(R.plurals.home_could_move, 1), problem) else if (scope.isActive) Haptics.commit(view)
        } }
    }

    fun release(cancelled: Boolean) {
        val key = drag.key ?: return
        val draft = drag.draft.orEmpty()
        drag.letGo(scope)
        val index = draft.indexOfFirst { it.key == key }
        val to = draft.getOrNull(index)?.part
        if (cancelled || to == null || draft.map { it.key } == settled.map { it.key } || drag.reach.verb(to) == null) {
            drag.draft = null
            return
        }
        if (to == HomePart.Now && drag.reach.from == HomePart.Now) {
            Haptics.commit(view)
            return store.putAtWork(draft.filter { it is Piece.Card && it.part == HomePart.Now }.map { it.key })
        }
        val before = draft.getOrNull(index - 1) as? Piece.Card
        val after = draft.getOrNull(index + 1) as? Piece.Card
        val move = when {
            to == HomePart.Settled || to == HomePart.Now || to.byItself && arranged == Arranged.ByProject -> null
            before != null -> Move.Beside(before.key, after = true)
            after != null -> Move.Beside(after.key, after = false)
            else -> Move.Beside(null, after = false)
        }
        drop(key, to, move)
    }

    SheetBody(stringResource(R.string.home_arrange)) {
        // Leave at least half the sheet below the title for dragging threads.
        Column(Modifier.layout { measurable, constraints ->
            val instructions = measurable.measure(constraints.copy(maxHeight = constraints.maxHeight / 2))
            layout(instructions.width, instructions.height) { instructions.place(0, 0) }
        }.verticalScroll(rememberScrollState())) {
            Text(
                stringResource(
                    when (arranged) {
                        Arranged.UntilWork -> R.string.home_arrange_time
                        Arranged.ForGood -> R.string.home_arrange_own
                        Arranged.ByProject -> R.string.home_arrange_projects
                    },
                ),
                Vita.type.small, Modifier.padding(start = 4.dp, bottom = 8.dp), color = Vita.colors.muted,
            )
            if (state.sections.closed.isNotEmpty() || state.items.any { it.expanded == false }) {
                Text(stringResource(R.string.home_arrange_includes), Vita.type.small, Modifier.padding(start = 4.dp, bottom = 8.dp), color = Vita.colors.muted)
            }
        }
        LazyColumn(Modifier.fillMaxWidth().fillMaxHeight().onPlaced { drag.place = it }, state = list) {
            val shown = drag.draft ?: settled
            itemsIndexed(shown, key = { _, piece -> piece.key }, contentType = { _, piece -> piece::class }) { _, piece ->
                when (piece) {
                    is Piece.Head -> SectionHead(piece, Modifier.animateItem(placementSpec = Springs.spatial())) {
                        open = if (piece.part in open) open - piece.part else open + piece.part
                    }
                    is Piece.Card -> {
                        val held = drag.key == piece.key
                        val lift by animateFloatAsState(if (held) 1f else 0f, Springs.bouncy(), label = "lift")
                        val steps = remember(parts, piece) { actions.steps(piece.key, piece.part) }
                        val machine = actions.machine(piece.thread.environmentId)
                        val able = !saving && machine?.online == true && machine.mayOperate
                        CardRow(
                            piece, label = if (held) drag.reach.verb(piece.part)?.let { stringResource(it) } else null, able = able,
                            // Out of the list's care a card would count as new when let go, and fly in from the edge.
                            modifier = Modifier.animateItem(placementSpec = if (held) null else Springs.spatial()).zIndex(if (held) 1f else 0f).layout { measurable, constraints ->
                                val beyond = Beyond.roundToPx()
                                val card = measurable.measure(constraints.offset(horizontal = 2 * beyond))
                                layout(card.width - 2 * beyond, card.height) {
                                    val way = if (held) drag.awayFrom(coordinates, card.height) else drag.left(piece.key)
                                    card.placeWithLayer(-beyond, 0) { translationY = way }
                                }
                            }.graphicsLayer {
                                scaleX = 1f + 0.025f * lift
                                scaleY = scaleX
                                shadowElevation = 12.dp.toPx() * lift
                                shape = Squircle(18.dp)
                            }.background(lerp(Vita.colors.raised, Vita.colors.accent, lift.coerceIn(0f, 1f)), Squircle(18.dp)),
                            ink = { lerp(it, Vita.colors.onAccent, lift.coerceIn(0f, 1f)) },
                            onStart = {
                                val item = list.layoutInfo.visibleItemsInfo.find { it.key == piece.key }
                                if (item != null) {
                                    Haptics.lift(view)
                                    drag.reach = reach(piece)
                                    drag.start = settled.indexOf(piece)
                                    drag.draft = settled
                                    drag.at = item.offset + item.size / 2f
                                    drag.key = piece.key
                                }
                            },
                            onMove = { delta ->
                                drag.at += delta
                                if (drag.settle()) Haptics.tick(view)
                            },
                            onEnd = { release(it) },
                            spoken = buildList {
                                if (Move.Up in steps) add(say(R.string.home_move_up) to { actions.move(piece.key, piece.part, Move.Up) })
                                if (Move.Down in steps) add(say(R.string.home_move_down) to { actions.move(piece.key, piece.part, Move.Down) })
                                val reach = reach(piece)
                                for (to in setOf(HomePart.Pinned, reach.own, HomePart.Settled)) {
                                    if (to != piece.part) reach.verb(to)?.let { add(say(it) to { drop(piece.key, to, null) }) }
                                }
                            },
                        )
                    }
                }
            }
            val more = maxOf(known, parts[HomePart.Settled]?.size ?: 0) > limit
            if (HomePart.Settled in open && more) item(key = "more") {
                MoreLine(stringResource(R.string.home_show_more_plain)) {
                    limit += dev.mako.vita.protocol.SettledPageCount
                    store.settledLimit.value = maxOf(store.settledLimit.value, limit)
                }
            }
        }
    }
}

private val HomePart.words: Int get() = when (this) {
    HomePart.Now -> R.string.home_board_working
    HomePart.Finished -> R.string.home_board_finished
    else -> section.words
}

@Composable
private fun SectionHead(head: Piece.Head, modifier: Modifier, onToggle: () -> Unit) = WithoutRowLines {
    val opens = head.part.opens
    Row(
        modifier.fillMaxWidth().then(if (opens) Modifier.touchRow(label = openLabel(head.open), inset = 0.dp, onClick = onToggle) else Modifier).heightIn(min = 48.dp).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(head.part.words), Vita.type.label, color = Vita.colors.muted)
        Box(Modifier.padding(start = 8.dp).weight(1f)) { Figures(sayNumber(head.count), Vita.type.label.copy(fontFeatureSettings = "tnum"), color = Vita.colors.faint, align = Alignment.Start) }
        if (opens) Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = if (head.open) 0f else -90f }, 16.dp, Vita.colors.faint)
    }
}

@Composable
private fun CardRow(
    card: Piece.Card, label: String?, able: Boolean, modifier: Modifier, /** White under the finger, so its words turn dark with it. */ ink: @Composable (Color) -> Color, onStart: () -> Unit, onMove: (Float) -> Unit, onEnd: (cancelled: Boolean) -> Unit, spoken: List<Pair<String, () -> Unit>>,
) {
    val start by rememberUpdatedState(onStart)
    val move by rememberUpdatedState(onMove)
    val end by rememberUpdatedState(onEnd)
    val title = card.thread.shell.title
    val handle = stringResource(R.string.home_move_thread, title)
    Row(modifier.cardRow(4.dp + Beyond).fillMaxWidth().heightIn(min = 52.dp).padding(start = 4.dp + Beyond, end = Beyond), verticalAlignment = Alignment.CenterVertically) {
        Text(title, Vita.type.row, Modifier.weight(1f).padding(vertical = 8.dp), color = ink(if (!card.part.opens) Vita.colors.ink else Vita.colors.muted), maxLines = 1)
        if (label != null) Text(label, Vita.type.label, Modifier.padding(horizontal = 8.dp), color = ink(Vita.colors.muted))
        Box(
            Modifier.size(48.dp)
                .clearAndSetSemantics {
                    contentDescription = handle
                    if (!able) disabled()
                    customActions = if (able) spoken.map { (name, run) -> CustomAccessibilityAction(name) { run(); true } } else emptyList()
                }
                .then(
                    if (!able) Modifier else Modifier.pointerInput(card.key) {
                        detectDragGestures(onDragStart = { start() }, onDragEnd = { end(false) }, onDragCancel = { end(true) }) { change, amount ->
                            change.consume()
                            move(amount.y)
                        }
                    },
                ),
            contentAlignment = Alignment.Center,
        ) { Icon(HomeIcons.Handle, size = 20.dp, color = ink(if (able) Vita.colors.muted else Vita.colors.line)) }
    }
}
