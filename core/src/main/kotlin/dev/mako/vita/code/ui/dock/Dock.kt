package dev.mako.vita.code.ui.dock

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalContext
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.currentCompositionLocalContext
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateMeasurement
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import dev.mako.vita.code.ui.motion.Passage
import dev.mako.vita.code.ui.Tab
import dev.mako.vita.code.ui.menu.Origin
import kotlin.math.roundToInt

/** What the one bar at the lower edge holds while a page is in front. */
sealed interface DockForm {
    /**
     * The place of the app one is in, as a capsule that grows into all of them, and the plus that opens the bar
     * into a new thread. [now] is read where it is shown. [onTrouble] is for what is wrong now, and [onOpen] tells that all of it can be seen.
     * It belongs to a [DockHost], which gives it the room to grow.
     */
    @Stable
    class Places(val places: List<Tab>, val current: Int, val now: () -> PlacesNow, val onNew: () -> Unit, val onTrouble: () -> Unit = {}, val onOpen: () -> Unit = {}, /** The way the pages take from one place to the next. The name goes along with it. */ val passage: Passage? = null, val onSelect: (Int) -> Unit) : DockForm {
        internal fun number(index: Int): Int = places[index].number ?: index
    }

    /** The message box, or whatever else the page writes into the bar itself. */
    @Stable
    class Write(val content: @Composable () -> Unit) : DockForm

    /** What can be done with the thing on the page: something to say, a second action and the main one. */
    @Stable
    class Actions(val field: DockAct?, val second: DockAct?, val main: DockAct?) : DockForm

    data object Hidden : DockForm
}

/** What is at a place at this moment, in a word or two. */
@Immutable
data class PlaceNow(val words: String, val tone: NowTone = NowTone.Plain)

enum class NowTone { Plain, Waits, Wrong }

/** Something is wrong that can be looked into. A [fresh] one nobody has seen yet, so the capsule shows a point for it. */
@Immutable
data class Trouble(val words: String, val fresh: Boolean)

/** What is at each of the places, null where that is not known. [waits] says what waits for the user in another place than the one in front. */
@Immutable
data class PlacesNow(val places: List<PlaceNow?> = emptyList(), val waits: String? = null, val trouble: Trouble? = null)

/** Something the bar offers. One with choices gives a [menu], which gets the button to grow out of, and [run] is not called then. */
@Stable
class DockAct(val name: String, val enabled: Boolean = true, val menu: ((Origin) -> Unit)? = null, val run: () -> Unit = {})

/** How much of the lower edge the bar takes from a page once it has come to rest, with the keyboard below it. Read it in layout only. */
interface DockHeight {
    /** Part of this height already used by the way back to other chats, read during measurement. */
    val returnHeight: Int get() = 0

    /** Pixels still to add to [px] as the bar opens. Unknown until its first measurement. */
    val correction: Int? get() = 0

    fun px(density: Density): Int
}

private object NoDock : DockHeight {
    override fun px(density: Density) = 0
}

/** The bar's height for the page this is read in. It does not change while the bar goes from one page's form to the next. */
val LocalDockHeight = staticCompositionLocalOf<DockHeight> { NoDock }

/** Between the bar and what lies below and beside it. */
internal val DockGap = 8.dp
internal val DockSide = 12.dp
internal val DockCorner = 30.dp

/** The bar and a card on it are never wider. */
internal val Widest = 720.dp

/** The bar's own outline, for light that travels along it. */
val DockOutline: Shape = RoundedCornerShape(DockCorner)

/** Something said about the bar, with all that was provided where it was said. */
@Stable
internal class DockSay {
    var form by mutableStateOf<DockForm?>(null)
    var locals by mutableStateOf<CompositionLocalContext?>(null)
}

/** What one page has put into the bar, and how far that has come. Every page of a stage has one. */
@Stable
class DockSlot internal constructor(internal val floats: Boolean = false, guess: Int = 0, internal val cover: () -> Float = { 1f }) : DockHeight {
    /** What the page itself puts into the bar, and what stands there as long as it has nothing. */
    internal val own = DockSay()
    internal val resting = DockSay()

    /** The page is built and has nothing for the bar. It only counts while nothing is said, so it can't outlive the page and silence the next one. */
    internal var silent by mutableStateOf(false)

    internal var returns by mutableStateOf(false)
    private val justReturns = DockForm.Write { }

    /** Null until the page is built far enough to say. The bar then stays as the page beneath has it. */
    internal val form: DockForm? get() {
        val form = own.form ?: resting.form ?: if (silent) DockForm.Hidden else null
        return if (returns && form == DockForm.Hidden) justReturns else form
    }

    /** They stay after the last word, for as long as the bar is on its way out. */
    internal val locals: CompositionLocalContext? get() = if (own.form != null) own.locals else resting.locals ?: own.locals

    /** The card over the page that stands on the bar's upper edge. */
    internal val stand = Stand()

    /** The light on the edge of what it holds. */
    internal val rim = Rim()

    /** What stands on that edge itself, and what the page leaves free there. */
    internal var edgeOf: OnEdge? by mutableStateOf(null)
    internal val free = Beside(this)

    /** The height of what it holds. Before that is known, the height such a page had the last time. */
    private var bodyHeight by mutableIntStateOf(guess)
    override var returnHeight by mutableIntStateOf(0)
        internal set
    internal val height get() = bodyHeight + returnHeight
    internal val guessed = guess > 0
    internal var measured by mutableStateOf(false)
        private set
    internal val measuredBody: Int get() = if (measured) bodyHeight else 0

    /** The content is there and can be seen. */
    internal val ready = Animatable(0f)

    /**
     * 1 once the page is there and what it puts into the bar is not. What the bar held before belongs to a page that is gone
     * by then, so it goes, too, and does not wait for what comes.
     */
    internal val late = Animatable(0f)

    /** 0 while the page wants no bar. */
    internal val there = Animatable(1f)

    /** The initial estimate, only when the first body needs a correction. */
    private var correctionFrom by mutableIntStateOf(0)
    internal val correctsHeight: Boolean get() = correctionFrom != 0
    internal val right = Animatable(0f)

    internal var edge: WindowInsets? by mutableStateOf(null)
    private val readers = ArrayList<RoomNode>()

    /** Its main button, and the bar's shape, which knows whether the bar draws that itself at the moment. */
    internal var knob: Knob? by mutableStateOf(null)
    internal var shape: DockShape? = null

    internal val hidden: Boolean get() = form == DockForm.Hidden

    /** How much this page's form counts against the one beneath. */
    internal fun share(): Float = cover() * if (guessed) 1f else ready.value

    /** Set while it holds the places. */
    internal var capsule: Capsule? by mutableStateOf(null)

    /** Hears how the page under all others is read, for the capsule. */
    internal val reader = object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
            capsule?.read(consumed.y, available.y)
            return Offset.Zero
        }
    }

    // The composer can resize again while the page and the bar are catching up.
    // Follow its latest measurement. The return row already animates its own height.
    private fun correctedHeight(): Float {
        val from = correctionFrom
        val body = bodyHeight
        val shown = if (from == 0 || from == body) body.toFloat()
            else lerp(from.toFloat(), body.toFloat(), right.value.coerceIn(0f, 1f))
        return shown + returnHeight
    }

    internal fun tall(): Float = capsule?.let { it.tall() + returnHeight } ?: correctedHeight()

    /** As [tall], without what has grown out of it for a moment. */
    internal fun low(): Float = capsule?.let { it.low() + returnHeight } ?: tall()

    internal fun wide(full: Float): Float {
        val places = capsule ?: return full
        val width = places.wide().coerceAtMost(full)
        return width + (full - width) * (returnHeight / places.foot.coerceAtLeast(1f)).coerceIn(0f, 1f)
    }

    internal fun measured(now: Int) {
        // Gently reports zero while building a form, even with a return row beside it.
        if (now < 0 || now == 0 && form !== justReturns) return
        if (now == 0) correctionFrom = 0
        else if (!measured && guessed && now != bodyHeight) {
            // At zero coverage the previous bar is still on screen. Grow straight to the
            // measured height instead of resizing the whole conversation on every frame.
            if (Snapshot.withoutReadObservation { cover() } > 0f) correctionFrom = bodyHeight
        }
        measured = true
        if (now == bodyHeight) return
        bodyHeight = now
        // In the same pass. The state alone would tell them a frame later.
        for (index in readers.indices) readers[index].invalidateMeasurement()
    }

    override val correction: Int?
        get() = when {
            hidden -> 0
            guessed && !measured -> null
            else -> height - correctedHeight().roundToInt()
        }

    override fun px(density: Density): Int = with(density) {
        val below = edge?.getBottom(this) ?: 0
        if (hidden || height == 0) below else correctedHeight().roundToInt() + DockGap.roundToPx() + below
    }

    /** How much of the lower edge it takes while no keyboard is open. */
    internal fun resting(density: Density): Int = with(density) { if (hidden || height == 0) 0 else height + DockGap.roundToPx() }

    internal fun read(node: RoomNode) { readers += node }
    internal fun forget(node: RoomNode) { readers -= node }
}

/**
 * Says what the bar holds while this page is in front. What a [DockForm.Write] draws is composed in the
 * bar, with everything the page provides around this call. Without a bar around the page it stands here.
 */
@Composable
fun PageDock(form: DockForm) {
    val slot = LocalDockHeight.current as? DockSlot ?: return DockAlone(form)
    Says(slot, slot.own, form)
}

/** What the bar holds on a page that has nothing to put there itself, or only at times. */
@Composable
fun RestingDock(form: DockForm) {
    val slot = LocalDockHeight.current as? DockSlot ?: return
    Says(slot, slot.resting, form)
}

@Composable
private fun Says(slot: DockSlot, place: DockSay, form: DockForm) {
    val locals = currentCompositionLocalContext
    SideEffect {
        place.locals = locals
        place.form = form
    }
    DisposableEffect(slot, place) { onDispose { place.form = null; slot.silent = true } }
}

/** The same for a form that is always the message box. Only [content] is composed again when it changes. */
@Composable
fun PageDock(content: @Composable () -> Unit) {
    val now by rememberUpdatedState(content)
    PageDock(remember { DockForm.Write { now() } })
}

/** Room as tall as the bar is on this page. It is measured in the same pass as the bar. */
@Composable
fun DockRoom(modifier: Modifier = Modifier) {
    val slot = LocalDockHeight.current as? DockSlot ?: return
    Box(modifier.fillMaxWidth().then(RoomElement(slot)))
}

private class RoomElement(private val slot: DockSlot) : ModifierNodeElement<RoomNode>() {
    override fun create() = RoomNode(slot)
    override fun update(node: RoomNode) = node.follow(slot)
    override fun equals(other: Any?) = other is RoomElement && other.slot === slot
    override fun hashCode() = slot.hashCode()
}

internal class RoomNode(private var slot: DockSlot) : Modifier.Node(), LayoutModifierNode {
    override fun onAttach() = slot.read(this)
    override fun onDetach() = slot.forget(this)

    fun follow(next: DockSlot) {
        slot.forget(this)
        slot = next
        slot.read(this)
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val tall = slot.px(this).coerceIn(constraints.minHeight, constraints.maxHeight)
        val inside = measurable.measure(Constraints.fixed(constraints.maxWidth, tall))
        return layout(inside.width, tall) { inside.place(0, 0) }
    }
}

/** Padding that keeps the end of a list above the bar. A list asks for it while it measures, so nothing is composed when it changes. */
@Composable
fun dockPadding(extra: Dp = 28.dp): PaddingValues {
    val room = LocalDockHeight.current
    val density = androidx.compose.ui.platform.LocalDensity.current
    return remember(room, density, extra) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateTopPadding() = 0.dp
            override fun calculateBottomPadding() = with(density) { room.px(this).toDp() } + extra
        }
    }
}

/** The same for a page that may have no bar at all. Then the end of the list stays above the edge of the window. */
@Composable
fun pagePadding(top: Dp = 0.dp, extra: Dp = 24.dp): PaddingValues {
    val slot = LocalDockHeight.current as? DockSlot
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edge = WindowInsets.navigationBars
    return remember(slot, density, edge, top, extra) {
        object : PaddingValues {
            override fun calculateLeftPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateRightPadding(layoutDirection: LayoutDirection) = 0.dp
            override fun calculateTopPadding() = top
            override fun calculateBottomPadding() = with(density) { (edge.getBottom(this) + (slot?.resting(this) ?: 0)).toDp() } + extra
        }
    }
}
