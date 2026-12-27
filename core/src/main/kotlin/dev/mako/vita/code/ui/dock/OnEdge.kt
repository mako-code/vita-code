package dev.mako.vita.code.ui.dock

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt

/**
 * Something that stands on the upper edge of the bar. It takes no room from the page or from the bar, and what it draws
 * begins at the left end of that edge. The [area] it draws in is kept small, because all of it is drawn anew with it.
 */
@Stable
interface OnEdge {
    /** In pixels from the left end of the edge, up is negative. Null while there is nothing to see. */
    val area: Rect?

    /** Drawn under the bar, which hides what lies below its edge. [seen] is how much of this page's bar there is. */
    fun DrawScope.behind(bar: Size, seen: Float)

    /** Drawn over the bar. */
    fun DrawScope.before(bar: Size, seen: Float)

    /** What of it can be touched, placed as [area] is. */
    @Composable
    fun Hands() = Unit
}

/** What a page leaves free above its bar, in pixels. The page says it, and only while somebody [wants] to know. */
@Stable
class Beside internal constructor(private val slot: DockSlot) {
    var wants by mutableStateOf(false)

    /** Above the whole bar. Less than nothing while words lie behind it. */
    var gap by mutableFloatStateOf(Float.NaN)

    /** Beside the last words, from one place in the window to another, and how high these words are. */
    var from by mutableFloatStateOf(0f)
    var to by mutableFloatStateOf(0f)
    var line by mutableFloatStateOf(0f)

    /** Where the bar begins in the window, and how wide it is. */
    val bar: Float get() = page + left
    internal var page by mutableFloatStateOf(0f)
    internal var left by mutableFloatStateOf(0f)
    var wide by mutableFloatStateOf(0f)
        internal set

    /** A card stands on the bar and needs the place. */
    val covered: Boolean get() = slot.stand.cards.isNotEmpty()

    /** Nothing beside the last words is known to be free. */
    fun closed() {
        from = 0f
        to = 0f
        line = 0f
    }
}

/** What is free above the bar of the page this is read in, or null without a bar. */
val DockHeight.beside: Beside? get() = (this as? DockSlot)?.free

/** Puts [what] on the edge of the bar while the page this is said in is in front. */
@Composable
fun StandsOnDock(what: OnEdge) {
    val slot = LocalDockHeight.current as? DockSlot ?: return
    DisposableEffect(slot, what) {
        slot.edgeOf = what
        onDispose { if (slot.edgeOf === what) slot.edgeOf = null }
    }
}

/** One of the two layers of what stands on the edge of [slot]. */
@Composable
internal fun EdgeLayer(slot: DockSlot, bar: DockPlace, shape: DockShape, over: Boolean) {
    val what = slot.edgeOf ?: return Spacer(Modifier)
    Spacer(
        // It has no size of its own and stands at the corner of the page, so this is where that is.
        Modifier.onGloballyPositioned { if (it.isAttached) slot.free.page = it.positionInWindow().x }.onEdge(bar, slot.free) { what.area }.graphicsLayer().drawBehind {
            val area = what.area ?: return@drawBehind
            val card = bar.card()
            val seen = shape.seen(slot) * shape.up.coerceIn(0f, 1f)
            if (card.width > 0f && seen > 0f) translate(-area.left, -area.top) { with(what) { if (over) before(card.size, seen) else behind(card.size, seen) } }
        },
    )
}

@Composable
internal fun EdgeHands(slot: DockSlot, bar: DockPlace) {
    val what = slot.edgeOf ?: return Spacer(Modifier)
    Box(Modifier.onEdge(bar, null) { what.area }) { what.Hands() }
}

/**
 * What lies below this feels every finger that is not used up here. Compose asks only the direct neighbours of the page
 * whether they share, so it is of no use on anything deeper inside.
 */
internal fun Modifier.sharesTouch(): Modifier = this then SharesTouch

private object SharesTouch : ModifierNodeElement<SharesTouchNode>() {
    override fun create() = SharesTouchNode()
    override fun update(node: SharesTouchNode) = Unit
    override fun hashCode() = 1
    override fun equals(other: Any?) = other === this
}

private class SharesTouchNode : Modifier.Node(), PointerInputModifierNode {
    override fun sharePointerInputWithSiblings() = true
    override fun onPointerEvent(pointerEvent: PointerEvent, pass: PointerEventPass, bounds: IntSize) = Unit
    override fun onCancelPointerInput() = Unit
}

/** As large as [area], and where that is on the edge now. Only this is placed anew when the bar moves. */
private fun Modifier.onEdge(bar: DockPlace, tells: Beside?, area: () -> Rect?): Modifier = layout { measurable, _ ->
    val own = area()
    val inside = measurable.measure(if (own == null) Constraints.fixed(0, 0) else Constraints.fixed(own.width.roundToInt(), own.height.roundToInt()))
    layout(0, 0) {
        val card = bar.card()
        if (tells != null) {
            tells.left = card.left
            tells.wide = card.width
        }
        if (own != null) inside.place((card.left + own.left).roundToInt(), (card.top + own.top).roundToInt())
    }
}

/** Light on the outline of the card that goes a little beyond it. The bar draws it over itself, since it cuts off whatever it holds. */
internal interface RimLight {
    val lit: Boolean

    /** [on] is what it is drawn on, and [seen] how much of its card there is. */
    fun DrawScope.draw(on: LayoutCoordinates, seen: Float)
}

/** Where a card hands over its [light]. */
@Stable
internal class Rim {
    var light: RimLight? by mutableStateOf(null)
}

internal val LocalRim = staticCompositionLocalOf<Rim?> { null }

/**
 * Draws what [rim] has, over everything below it. While nothing shines there is nothing here. A [slot] of the bar shows
 * only as much of it as of its card.
 */
@Composable
internal fun RimLayer(rim: Rim, modifier: Modifier = Modifier, slot: DockSlot? = null, shape: DockShape? = null, bar: DockPlace? = null) {
    val light = rim.light ?: return
    val lit by remember(light) { derivedStateOf { light.lit } }
    if (!lit) return
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    Spacer(
        modifier.onGloballyPositioned { place[0] = it }.graphicsLayer().drawBehind {
            val on = place[0] ?: return@drawBehind
            if (slot == null || shape == null || bar == null) return@drawBehind with(light) { draw(on, 1f) }
            val low = bar.card().bottom
            val seen = shape.seen(slot) * shape.up.coerceIn(0f, 1f)
            val from = shape.shownFrom(slot)
            val to = shape.shownTo(slot)
            if (seen <= 0f || to <= from) return@drawBehind
            if (from == 0f && to == Float.MAX_VALUE) with(light) { draw(on, seen) }
            else clipRect(top = if (to == Float.MAX_VALUE) 0f else low - to, bottom = if (from == 0f) size.height else low - from) { with(light) { draw(on, seen) } }
        },
    )
}
