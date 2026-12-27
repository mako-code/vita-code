package dev.mako.vita.code.ui.dock

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.core.R
import dev.mako.vita.code.ui.kit.CardEdge
import dev.mako.vita.code.ui.kit.Follow
import dev.mako.vita.code.ui.kit.LocalCardEdge
import dev.mako.vita.code.ui.kit.frames
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.motion.LocalTouched
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

/**
 * A card that stands on the bar and has grown out of the thing that was touched, in the bar or on the page. The bar
 * stays visible below it and can be used. It may have a second level, which comes in from the side. The bar carries
 * one card at a time: opening another changes it into that one, in its place.
 */
@Stable
class OverCard {
    var shown by mutableStateOf(false)
        private set

    /** Something of it can still be seen. */
    var there by mutableStateOf(false)
        internal set

    /** The level in front, 0 or 1. */
    var level by mutableIntStateOf(0)
        private set

    /** The level it was opened at. Back closes it there. */
    private var first by mutableIntStateOf(0)
    internal val deep: Boolean get() = level > first

    private var from: () -> Rect? = { null }
    private var seen: Rect? = null

    internal var depth = Animatable(0f)

    /** The height of each level, which follows on a spring when something in it grows. */
    internal val tall = arrayOf(Follow(), Follow())

    /** Something on it moves on a spring of its own just now, and its edge goes with that at once. */
    var leads = false

    /** Grows out of [from], which is asked again when it closes, and is given in the coordinates of the window. */
    fun open(level: Int = 0, from: () -> Rect?) {
        this.from = from
        seen = null
        if (!there) {
            depth = Animatable(level.toFloat())
            tall.forEach { it.jump(0f) }
        }
        this.level = level
        first = level
        shown = true
        there = true
    }

    fun open(from: Origin?) = open { from?.inWindow() }

    fun deeper() { level = 1 }

    fun back() {
        level = 0
        first = 0
    }

    fun close() { shown = false }

    /** Where it comes from. What is gone meanwhile is remembered where it was seen last. */
    internal fun origin(): Rect? = from()?.takeIf { it.width > 0f && it.height > 0f }?.also { seen = it } ?: seen

    internal fun high(): Float {
        val at = depth.value
        val one = tall[0].at
        val two = tall[1].at
        return if (two == 0f || at == 0f) one else if (one == 0f || at == 1f) two else lerp(one, two, at)
    }
}

/** What a card shows, as its page last said it. */
@Stable
internal class Told(val card: OverCard) {
    var title by mutableStateOf("")
    var enough by mutableStateOf(0.dp)
    var first by mutableStateOf<@Composable () -> Unit>({})
    var second by mutableStateOf<(@Composable () -> Unit)?>(null)

    /** All that was provided where the card was said, for what is on it. */
    var locals by mutableStateOf<CompositionLocalContext?>(null)
}

/** The one surface over a bar, whichever card it shows. */
@Stable
internal class Stand {
    val cards = mutableStateListOf<Told>()
    var grown = Animatable(0f)
        private set

    /** The card it shows, and the one it showed before until that is gone. */
    var front by mutableStateOf<Told?>(null)
        private set
    var last by mutableStateOf<Told?>(null)
        private set
    val swap = Animatable(1f)
    private var before = 0f

    /** What there is above the bar at this moment, and where the surface begins in the window. */
    var room = 0f
    var place = Offset.Zero

    /** Its lower edge in the window. */
    var foot by mutableFloatStateOf(0f)

    /** What one dp is and whether people read from the left, as it was last laid out. */
    var dp = 1f
    var ltr = true

    /** Holds the bars on it away from its edge while it grows. */
    val edge: CardEdge = CardEdge { size.let { size -> box(size).let { it.translate(-along(it, size)) } } }

    /** What it measures once it is open. */
    var size = Size.Zero

    /** The surface at this moment, in the coordinates of the card once it is open and has this [size]. */
    fun box(size: Size): Rect {
        val t = grown.value
        val from = from(size)
        return Rect(lerp(from.left, 0f, t), lerp(from.top, size.height - high(), t), lerp(from.right, size.width, t), lerp(from.bottom, size.height, t))
    }

    private fun from(size: Size): Rect = front?.card?.origin()?.translate(-place) ?: Rect(Offset(size.width * 0.3f, size.height), Size(size.width * 0.3f, 38 * dp))

    /**
     * How far what is on it has gone along with [box]. Lines begin at the edge they are read from in every picture. Out
     * of the bar they are uncovered from below, and out of the page their head comes along with the upper edge.
     */
    fun along(box: Rect, size: Size): Offset = Offset(
        if (ltr) box.left.coerceAtLeast(0f) else (box.right - size.width).coerceAtMost(0f),
        if (from(size).bottom <= size.height + DockGap.value * dp) box.top - (size.height - high()) else 0f,
    )

    /** Its height above its lower edge once it is fully open. */
    fun high(): Float {
        val now = front?.card?.high() ?: return 0f
        return (if (swap.value >= 1f && last == null) now else lerp(before, now, swap.value)).coerceAtMost(room)
    }

    /** The old content is gone before the new one comes. */
    fun seen(told: Told): Float = if (told === front) (if (last == null && swap.value >= 1f) 1f else ease((swap.value - Goes) / (1f - Goes))) else 1f - ease(swap.value / Goes)

    suspend fun show(next: Told) {
        val now = front
        if (now == null || grown.value < 0.02f) {
            now?.leave()
            last?.takeIf { it !== next }?.leave()
            last = null
            front = next
            swap.snapTo(1f)
        } else {
            before = high()
            last?.takeIf { it !== next }?.leave()
            last = now
            front = next
            now.card.close()
            swap.snapTo(0f)
        }
    }

    suspend fun rest() = coroutineScope {
        launch { grown.animateTo(1f, Springs.spatial()) }
        swap.animateTo(1f, Springs.spatial())
        last?.leave()
        last = null
    }

    suspend fun sink() {
        grown.animateTo(0f, Springs.spatial())
        clear()
    }

    /** Nothing of it is seen any more. */
    fun clear() {
        front?.leave()
        last?.leave()
        front = null
        last = null
        grown = Animatable(0f)
    }

    fun forget(told: Told) {
        cards -= told
        if (last === told) last = null
        if (front === told) clear()
    }

    private fun Told.leave() { if (!card.shown) card.there = false }

    private fun ease(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }

    private companion object { const val Goes = 0.4f }
}

/** A keyboard leaves at least so much, however small the window is. */
private val Least = 120.dp

/**
 * Shows the levels of [card] over the page and on the bar, wherever that goes. It takes no room where it is called.
 * A keyboard that was open steps aside for it if less than [enough] is left, and comes back afterwards. Whoever
 * begins to write below it needs the room, so then it closes instead.
 */
@Composable
fun OverCardHost(card: OverCard, title: String, enough: Dp = 0.dp, second: (@Composable () -> Unit)? = null, first: @Composable () -> Unit) {
    if (!card.there) return
    val slot = LocalDockHeight.current as? DockSlot
    val stand = slot?.stand ?: remember { Stand() }
    val told = remember(card) { Told(card) }
    told.locals = currentCompositionLocalContext
    told.title = title
    told.enough = enough
    told.first = first
    told.second = second
    DisposableEffect(stand, told) {
        stand.cards += told
        onDispose { stand.forget(told) }
    }
    if (slot == null) Raised(stand)
}

@Composable
internal fun Raised(stand: Stand, overBar: Boolean = false) {
    val colors = Vita.colors
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val away = stringResource(R.string.core_close)
    val front = stand.front
    val next = stand.cards.lastOrNull { it.card.shown && it !== front }
    val shown = next != null || front?.card?.shown == true
    LaunchedEffect(stand, front, next, shown) { if (next != null) stand.show(next) else if (shown) stand.rest() else if (front != null) stand.sink() }
    DisposableEffect(stand) { onDispose { if (stand.front?.card?.shown != true) stand.clear() } }
    PredictiveBackHandler(shown) { events ->
        val card = stand.front?.card
        val deep = card?.deep == true
        try {
            events.collect { if (deep) card.depth.snapTo(1f - it.progress * 0.3f) else stand.grown.snapTo(1f - it.progress * 0.2f) }
            if (deep) card.back() else card?.close()
        } catch (_: CancellationException) {
            scope.launch { if (deep) card.depth.animateTo(1f, Springs.spatial()) else stand.grown.animateTo(1f, Springs.spatial()) }
        }
    }

    val keyboard = LocalSoftwareKeyboardController.current
    val ime = WindowInsets.ime
    var tight by remember { mutableStateOf(false) }
    var writes by remember { mutableStateOf(false) }
    // Asked once. Watched here, everything would be composed anew with every step of the keyboard.
    val before = remember(shown) { shown && Snapshot.withoutReadObservation { ime.getBottom(density) > 0 } }
    val aside = remember { booleanArrayOf(false) }
    val wrote = remember { booleanArrayOf(false) }
    LaunchedEffect(shown, tight, writes) {
        // The field on it is gone, and nobody went on to one below it.
        val done = wrote[0] && !writes && !view.hasFocus()
        wrote[0] = writes
        if (!shown) {
            if (aside[0]) keyboard?.show()
            aside[0] = false
        } else if (tight && !writes && ime.getBottom(density) > 0) {
            if (done) keyboard?.hide()
            else if (before && !aside[0]) {
                aside[0] = true
                keyboard?.hide()
            } else {
                aside[0] = false
                stand.front?.card?.close()
            }
        }
    }

    val statusBar = WindowInsets.statusBars
    // Asked while measuring, so that a phone that is turned has the page dimmed from edge to edge.
    val window = LocalWindowInfo.current
    val outline = remember { Path() }
    val title = front?.title.orEmpty()
    Layout(
        content = {
            Box(
                Modifier.drawBehind {
                    val seen = stand.grown.value.coerceIn(0f, 1f)
                    // Nothing of the page looks out between the card and the bar once it stands there.
                    val round = 28.dp.toPx()
                    drawRect(colors.ground, Offset(0f, stand.foot - round), Size(size.width, round + DockGap.toPx()), alpha = ((seen - 0.9f) * 10f).coerceIn(0f, 1f))
                    drawRect(colors.shade, alpha = 0.46f * seen)
                }
                    .then(if (shown) Modifier.pointerInput(stand) { detectTapGestures(onPress = { stand.front?.card?.close() }) } else Modifier)
                    .clearAndSetSemantics { contentDescription = away; onClick { stand.front?.card?.close(); true } },
            )
            Box(
                Modifier.onFocusChanged { writes = it.hasFocus }.semantics { paneTitle = title }.drawWithContent {
                    val t = stand.grown.value
                    val box = stand.box(size)
                    val along = stand.along(box, size)
                    outline.rewind()
                    outline.addRoundRect(RoundRect(box, CornerRadius(minOf(lerp(19.dp.toPx(), 28.dp.toPx(), t), box.height / 2))))
                    drawPath(outline, colors.sheet, alpha = (t * 4f).coerceIn(0f, 1f))
                    clipPath(outline) { translate(along.x, along.y) { this@drawWithContent.drawContent() } }
                    drawPath(outline, colors.ink, alpha = 0.07f * t.coerceIn(0f, 1f), style = Stroke(1.dp.toPx()))
                }.pointerInput(Unit) { detectTapGestures { } },
            ) {
                Layout(
                    content = { listOfNotNull(stand.last, front).distinct().forEach { told -> key(told) { Levels(stand, told) } } },
                    modifier = Modifier.onPlaced { stand.edge.ground = it }.graphicsLayer { alpha = ((stand.grown.value - 0.3f) / 0.6f).coerceIn(0f, 1f) },
                ) { parts, constraints ->
                    val each = parts.map { it.measure(constraints.copy(minHeight = 0)) }
                    val height = each.maxOfOrNull { it.height } ?: 0
                    layout(constraints.maxWidth, height) { each.forEach { it.place(0, height - it.height) } }
                }
            }
        },
    ) { parts, limits ->
        // Over a bar it has the width of the page that bar belongs to, which may stand beside others in the window.
        val screen = window.containerSize.takeIf { it.width > 0 && it.height > 0 } ?: IntSize(view.width, view.height)
        val wide = if (overBar && limits.hasBoundedWidth) limits.maxWidth else screen.width
        val scrim = parts[0].measure(Constraints.fixed(screen.width, screen.height))
        val gap = DockGap.roundToPx()
        val width = minOf(wide - DockSide.roundToPx() * 2, Widest.roundToPx()).coerceAtLeast(0)
        layout(0, 0) {
            val here = coordinates?.positionInRoot() ?: Offset.Zero
            val x = here.x.toInt()
            val y = here.y.toInt()
            scrim.place(-x, -y)
            // The room above depends on where the bar is now, which is only known while placing.
            val room = (y - gap * 2 - statusBar.getTop(this@Layout)).coerceAtLeast(Least.roundToPx())
            tight = front != null && room < front.enough.roundToPx()
            stand.room = room.toFloat()
            val card = parts[1].measure(Constraints(minWidth = width, maxWidth = width, maxHeight = room))
            val left = if (overBar) x - width / 2 else (wide - width) / 2
            val top = y - gap - card.height
            stand.place = Offset(left.toFloat(), top.toFloat())
            stand.foot = (y - gap).toFloat()
            stand.size = Size(card.width.toFloat(), card.height.toFloat())
            stand.dp = 1.dp.toPx()
            stand.ltr = layoutDirection == LayoutDirection.Ltr
            card.place(left - x, top - y)
        }
    }
}

/** Both levels of a card beside each other. What is on them is laid out once, and then only moves. */
@Composable
private fun Levels(stand: Stand, told: Told) {
    val card = told.card
    val measured = remember { arrayOf(mutableIntStateOf(0), mutableIntStateOf(0)) }
    for (index in 0..1) LaunchedEffect(card, index) {
        snapshotFlow { measured[index].intValue }.filter { it > 0 }.collectLatest { height -> frames { card.tall[index].step(height.toFloat(), 26f, it, 0.3f) } }
    }
    LaunchedEffect(card, card.level) { card.depth.animateTo(card.level.toFloat(), Springs.spatial()) }
    // Not there before somebody wants to see it.
    val beside by remember(card) { derivedStateOf { card.level == 1 || card.depth.value > 0.001f } }
    @Composable
    fun Level(index: Int, content: @Composable () -> Unit) = Box(if (card.level == index && card.shown && stand.front === told) Modifier else Modifier.clearAndSetSemantics { }) {
        told.locals?.let { CompositionLocalProvider(it) { CompositionLocalProvider(LocalTouched provides null, LocalCardEdge provides stand.edge, content = content) } }
    }
    Layout(
        content = {
            Level(0, told.first)
            told.second?.takeIf { beside }?.let { Level(1, it) }
        },
        modifier = Modifier.graphicsLayer { alpha = stand.seen(told) },
    ) { parts, constraints ->
        val levels = parts.map { it.measure(constraints.copy(minHeight = 0)) }
        levels.forEachIndexed { index, level ->
            measured[index].intValue = level.height
            if (card.tall[index].at == 0f || card.leads) card.tall[index].jump(level.height.toFloat())
        }
        if (levels.size == 1) card.tall[1].jump(0f)
        val height = levels.maxOf { it.height }
        val aside = if (layoutDirection == LayoutDirection.Ltr) constraints.maxWidth else -constraints.maxWidth
        layout(constraints.maxWidth, height) {
            // Its lower part stays where the finger is, and the upper edge goes.
            levels[0].placeWithLayer(0, height - levels[0].height) {
                translationX = -card.depth.value * aside
                alpha = if (card.depth.value >= 1f) 0f else 1f
            }
            // Its head goes with the upper edge.
            levels.getOrNull(1)?.placeWithLayer(0, 0) {
                translationX = (1f - card.depth.value) * aside
                translationY = (height - card.tall[1].at.coerceAtMost(constraints.maxHeight.toFloat())).roundToInt().toFloat()
                alpha = if (card.depth.value <= 0f) 0f else 1f
            }
        }
    }
}
