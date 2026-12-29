package dev.mako.vita.code.composer

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.animate
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.strand.LiveKind
import dev.mako.vita.code.ui.strand.LiveSign
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal class RequestDock(val chat: WaitingChat, val message: @Composable (visible: Boolean) -> Unit)
internal val LocalRequestDock = staticCompositionLocalOf<RequestDock?> { null }

/** A fling or a keyboard shortcut can skip whole screens. Only overlapping views count. */
internal class ReadThrough {
    var expanded by mutableStateOf(false)
        private set
    var whole by mutableStateOf(false)
        private set
    private var height = 0
    private var width = 0
    private val seen = ArrayList<IntRange>()

    fun expand() {
        reset()
        expanded = true
    }

    private fun reset() {
        whole = false
        seen.clear()
    }

    fun saw(wide: Int, high: Int, top: Int, bottom: Int) {
        if (high <= 0 || bottom <= top) return
        if (height != high || width != wide) {
            reset()
            height = high
            width = wide
        }
        if (whole) return
        var start = top
        var end = bottom
        var i = 0
        while (i < seen.size) {
            val part = seen[i]
            if (part.first <= start && part.last >= end) return
            if (part.last < start || part.first > end) { i++; continue }
            start = minOf(start, part.first)
            end = maxOf(end, part.last)
            seen.removeAt(i)
        }
        seen += start..end
        whole = start <= 0 && end >= height
    }
}

internal fun Modifier.readThrough(read: ReadThrough?) = if (read == null) this else onGloballyPositioned {
    val visible = it.boundsInWindow()
    val y = it.positionInWindow().y
    val from = (visible.top - y).roundToInt()
    val to = (visible.bottom - y).roundToInt()
    // Adjacent screens have to overlap past the soft edge.
    val inset = (visible.height / 12).roundToInt()
    read.saw(it.size.width, it.size.height, if (from <= 0) 0 else from + inset, if (to >= it.size.height) it.size.height else to - inset)
}

/** Zero is open. The header, the clipping edge and both contents follow this one position. */
private class Fold(private val scope: CoroutineScope, val chat: WaitingChat, val clear: () -> Unit) : NestedScrollConnection {
    var away by mutableFloatStateOf(if (chat.folded) 1f else 0f)
    var travel = 1f
    var speed = 1f
    private var spring: Job? = null
    var pulling by mutableStateOf(false)
        private set
    var aim = chat.folded

    fun pull(by: Float) {
        spring?.cancel()
        away = (away + by / travel).coerceIn(0f, 1f)
    }

    fun release(velocity: Float) {
        val close = if (abs(velocity) > speed) velocity > 0 else away > 0.5f
        go(close, velocity)
    }

    fun go(close: Boolean, velocity: Float = 0f) {
        pulling = false
        spring?.cancel()
        if (chat.folded != close) clear()
        aim = close
        chat.folded = close
        spring = scope.launch {
            animate(away, if (close) 1f else 0f, velocity / travel, Springs.spatial()) { at, _ -> away = at.coerceIn(0f, 1f) }
        }
    }

    // Reading back through choices wins until the top. After that the same finger owns the fold in both directions.
    override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
        if (!pulling || source != NestedScrollSource.UserInput) return Offset.Zero
        pull(available.y)
        return Offset(0f, available.y)
    }

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
        if (source != NestedScrollSource.UserInput || available.y <= 0f) return Offset.Zero
        pulling = true
        pull(available.y)
        return Offset(0f, available.y)
    }

    override suspend fun onPreFling(available: Velocity): Velocity {
        if (!pulling) return Velocity.Zero
        release(available.y)
        return available
    }
}

/** One reading area and one fixed row of controls. Away from the chat the surrounding page does the scrolling. */
@Composable
internal fun RequestPanel(
    title: String,
    topic: String,
    page: String = "",
    read: ReadThrough? = null,
    /** A form needs space for the label and the whole input, even when the keyboard is up. */
    form: Boolean = false,
    back: (@Composable () -> Unit)? = null,
    /** Where the buttons stand one below the other and not all of them fit, the last one is in sight and not the first. It is the one that declines. */
    lastFirst: Boolean = false,
    body: @Composable ColumnScope.() -> Unit,
    actions: @Composable () -> Unit,
) {
    val dock = LocalRequestDock.current
    if (dock == null) return RequestSurface {
        Column(Modifier.readThrough(read), verticalArrangement = Arrangement.spacedBy(12.dp), content = body)
        actions()
    }
    val chat = dock.chat
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val fold = remember(chat) { Fold(scope, chat) { focus.clearFocus(); keyboard?.hide() } }
    val drag = rememberDraggableState { fold.pull(it) }
    val folded = chat.folded
    // A return from another page may uncover this very composition.
    LaunchedEffect(folded) { if (folded != fold.aim) fold.go(folded) }
    val colors = Vita.colors
    val state = stringResource(if (folded) R.string.composer_folded else R.string.composer_unfolded)
    val below = WindowInsets.navigationBars.union(WindowInsets.ime)
    val top = WindowInsets.statusBars
    val window = LocalWindowInfo.current
    val bar = LocalDockHeight.current
    val scale = LocalDensity.current
    val compact = Density(scale.density, minOf(scale.fontScale, 1.4f))
    Layout(
        modifier = Modifier.fillMaxWidth().clipToBounds().onPreviewKeyEvent {
            if (it.key != Key.Escape || it.type != KeyEventType.KeyDown || folded) false
            else { fold.go(true); true }
        },
        content = {
            // As on the capsule, leave room for the name and chevron even at twice the reading size.
            CompositionLocalProvider(LocalDensity provides compact) {
                Row(
                    Modifier.fillMaxWidth().draggable(drag, Orientation.Vertical, onDragStopped = { fold.release(it) }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.weight(1f).semantics {
                            heading()
                            liveRegion = LiveRegionMode.Polite
                            stateDescription = state
                            if (folded) expand { fold.go(false); true } else collapse { fold.go(true); true }
                        }.press { fold.go(!chat.folded) }.heightIn(min = 48.dp).padding(horizontal = DockText),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp),
                    ) {
                        LiveSign(LiveKind.Waits)
                        Text(title, Vita.type.label, color = Vita.asks, maxLines = 1)
                        Text(topic, Vita.type.label, Modifier.weight(1f), color = colors.muted, maxLines = 1)
                        Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = 180f * fold.away }, 18.dp, colors.muted)
                    }
                    if (!folded) back?.invoke()
                }
            }
            val open = Modifier.inactive(folded).graphicsLayer { alpha = (1f - fold.away * 2.5f).coerceIn(0f, 1f) }
            Box(open) {
                AnimatedContent(
                    page,
                    transitionSpec = { HandedOver.come.togetherWith(HandedOver.leave).using(SizeTransform { _, _ -> Springs.spatial() }) },
                    label = "question",
                ) { current ->
                    val scroll = remember(chat, current) { chat.pages.getOrPut(current) { ScrollState(0) } }
                    val previous = remember(current) { body }
                    // Gradients belong over reading material. Keep fields and their controls at full contrast.
                    val edges = if (form) Modifier.formScroll(scroll, colors.muted) else Modifier.softEdges(scroll, colors.sheet)
                    Box(Modifier.fillMaxWidth().then(edges).nestedScroll(fold).verticalScroll(scroll)) {
                        Column(
                            Modifier.fillMaxWidth().readThrough(read.takeIf { current == page }),
                            verticalArrangement = Arrangement.spacedBy(8.dp), content = if (current == page) body else previous,
                        )
                    }
                }
            }
            Box(open.verticalScroll(rememberScrollState(if (lastFirst) Int.MAX_VALUE else 0))) { actions() }
            Box(Modifier.inactive(!folded).graphicsLayer { alpha = (fold.away * 2f - 1f).coerceIn(0f, 1f) }) {
                val placed by remember(fold) { derivedStateOf { fold.away >= 0.5f } }
                dock.message(folded && placed)
            }
        },
    ) { parts, constraints ->
        val loose = constraints.copy(minHeight = 0)
        val head = parts[0].measure(loose)
        // The dock is measured against the keyboard's destination. Follow its actual edge during the journey.
        val room = window.containerSize.height - below.getBottom(this) - top.getTop(this) - 72.dp.roundToPx()
        // A landscape phone has room beside the question. Keep this arrangement while the keyboard moves.
        val across = constraints.maxWidth >= 520.dp.roundToPx() && window.containerSize.height <= 540.dp.roundToPx()
        // Keep the usual half-screen ceiling for reading. Let a form keep up to two labelled
        // fields, the delivery note and the buttons together as the keyboard moves into place.
        val budget = if (form) maxOf(room / 2, minOf(room, 368.dp.roundToPx())) else room / 2
        val limit = maxOf(budget - bar.returnHeight, (if (across) 108.dp else 158.dp).roundToPx()).coerceAtMost(constraints.maxHeight)
        val gap = 8.dp.roundToPx()
        val width = (constraints.maxWidth - 2 * gap).coerceAtLeast(0)
        val inside = (limit - head.height - gap).coerceAtLeast(0)
        val actionWidth = if (across) (width * .43f).roundToInt() else width
        // Stacked buttons can take the entire half-screen allowance. Keep at least one row to read.
        val available = (constraints.maxHeight - head.height - gap).coerceAtLeast(0)
        val reserve = if (across) 0 else minOf(48.dp.roundToPx() + gap, available / 2)
        val actions = parts[2].measure(Constraints.fixedWidth(actionWidth).copy(maxHeight = available - reserve))
        val readingWidth = if (across) width - actionWidth - gap else width
        val readingHeight = if (across) inside else {
            // Reserve enough for the actions even in a short split window.
            val remaining = (available - actions.height).coerceAtLeast(0)
            (maxOf(inside - actions.height, reserve).coerceAtMost(remaining) - gap).coerceAtLeast(0)
        }
        val reader = parts[1].measure(Constraints.fixedWidth(readingWidth).copy(maxHeight = readingHeight))
        val cardHeight = gap + if (across) maxOf(reader.height, actions.height) else reader.height + gap + actions.height
        val message = parts[3].measure(loose.copy(maxHeight = (constraints.maxHeight - head.height).coerceAtLeast(0)))
        fold.travel = maxOf(72.dp.toPx(), (cardHeight - message.height).toFloat())
        fold.speed = 550.dp.toPx()
        val at = fold.away
        val height = head.height + lerp(cardHeight, message.height, at)
        layout(constraints.maxWidth, height) {
            head.place(0, 0)
            // The scroll owner needs the up event even after its words have faded away.
            if (at < 0.5f || fold.pulling) reader.placeRelative(gap, head.height)
            if (at < 0.5f) {
                actions.placeRelative(gap + width - actionWidth, head.height + cardHeight - gap - actions.height)
            } else message.place(0, height - message.height)
        }
    }
}

private fun Modifier.inactive(away: Boolean) = if (away) clearAndSetSemantics {}.focusProperties { canFocus = false } else this

/** At most two thirds of what the keyboard and the bars leave, so that the message box below stays in sight too. */
@Composable
internal fun Modifier.leavesRoom(): Modifier {
    val below = WindowInsets.navigationBars.union(WindowInsets.ime)
    val top = WindowInsets.statusBars
    val window = LocalWindowInfo.current
    return layout { measurable, constraints ->
        val room = window.containerSize.height - below.getBottom(this) - top.getTop(this) - 72.dp.roundToPx()
        val limit = maxOf(room * 2 / 3, 158.dp.roundToPx()).coerceAtMost(constraints.maxHeight)
        val placed = measurable.measure(constraints.copy(minHeight = 0, maxHeight = limit))
        layout(placed.width, placed.height) { placed.placeRelative(0, 0) }
    }
}

/** A small thumb in the trailing margin shows that more fields or the delivery note are below. */
private fun Modifier.formScroll(scroll: ScrollState, color: Color) = drawWithCache {
    val ink = color.copy(alpha = 0.6f)
    val weight = 2.dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Ltr) size.width - weight else weight
    val track = (size.height - 2 * weight).coerceAtLeast(0f)
    onDrawWithContent {
        drawContent()
        val end = scroll.maxValue
        if (end in 1 until Int.MAX_VALUE && track > 0) {
            val thumb = (track * size.height / (size.height + end)).coerceIn(minOf(16.dp.toPx(), track), track)
            val top = weight + (track - thumb) * scroll.value / end
            drawLine(ink, Offset(x, top), Offset(x, top + thumb), weight, StrokeCap.Round)
        }
    }
}

internal fun Modifier.softEdges(scroll: ScrollState, ground: Color) = drawWithCache {
    val edge = minOf(size.height / 3, 32.dp.toPx()).coerceAtLeast(1f)
    val clear = ground.copy(alpha = 0f)
    val top = Brush.verticalGradient(listOf(ground, clear), 0f, edge)
    val bottom = Brush.verticalGradient(listOf(clear, ground), size.height - edge, size.height)
    onDrawWithContent {
        drawContent()
        if (scroll.canScrollBackward) drawRect(top)
        if (scroll.canScrollForward) drawRect(bottom)
    }
}
