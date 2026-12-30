package dev.mako.vita.code.ui.tour

import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** What the tour shows, in its order. */
enum class TourSpot {
    Bar, Thread, Answer, Polish, Send, Push, Tools, Model;

    /** Two lessons share one composer. Keep the same spotlight and accessibility target. */
    internal val target get() = if (this == Polish) Send else this
}

/** The tour while it runs: what it shows now, and where that is on the screen. */
@Stable
class Tour(first: TourSpot = TourSpot.entries.first()) {
    var spot by mutableStateOf(first)
        private set

    /** The places stand in a rail at the side, where all of them can be seen. */
    var rail by mutableStateOf(false)

    /** The person tries out what they opened. The light goes and the card is only its buttons, at the top, so that Next is always there. */
    var aside by mutableStateOf(false)

    /** Only the sample composer registers this. The card offers the same action as holding Send. */
    class Rewrite(val undo: Boolean, val perform: () -> Unit)
    var rewrite by mutableStateOf<Rewrite?>(null)

    /** What is lit has to stand between these two, below the clock and above the card, in pixels of the window. */
    internal var head = 0f
    internal var free = Float.MAX_VALUE

    private val nodes = ArrayList<SpotNode>()
    private var moves by mutableIntStateOf(0)

    fun show(next: TourSpot) { spot = next }

    /** Where [spot] is in the window, or null while it is on no page in front. Read while placing or drawing. */
    fun bounds(): Rect? = lit()?.at

    /** What the card must not cover either. The words in the message box are read with every button of it. */
    internal fun keep(): Rect? = if (spot == TourSpot.Model) of(TourSpot.Send)?.at else null

    /** What is lit now. Of several rows the highest counts, and what makes up the bar counts together. */
    internal fun lit(): Lit? = of(spot.target)

    private fun of(spot: TourSpot): Lit? {
        moves
        var best: Lit? = null
        for (index in nodes.indices) {
            val node = nodes[index]
            if (node.spot != spot) continue
            val seen = node.at?.takeIf { it.isAttached }?.boundsInWindow() ?: continue
            if (seen.height <= 1f || seen.width <= 1f) continue
            val other = best
            best = when {
                other == null -> Lit(node, seen, node.shape)
                spot == TourSpot.Bar -> Lit(other.who, Rect(minOf(other.at.left, seen.left), minOf(other.at.top, seen.top), maxOf(other.at.right, seen.right), maxOf(other.at.bottom, seen.bottom)), node.shape)
                else -> if (seen.top < other.at.top) Lit(node, seen, node.shape) else other
            }
        }
        return best
    }

    internal fun add(node: SpotNode) { nodes += node; moves++ }
    internal fun drop(node: SpotNode) { nodes -= node; moves++ }
    internal fun moved(node: SpotNode) { if (node.spot == spot.target || node.spot == TourSpot.Send) moves++ }
}

/** What a light looks like on what it lies on: how far inside of its edges it ends, and how round it is there. */
@Immutable
data class LightShape(val round: Dp, val sides: Dp = 0.dp, val ends: Dp = 0.dp) {
    companion object {
        /** As round as it can be, like the bar and a button. */
        val Pill = LightShape(100.dp)
    }
}

/** One thing in the light. [who] tells it from another one that takes its place. */
internal class Lit(val who: Any, val at: Rect, val shape: LightShape)

/** Null while no tour runs. */
val LocalTour = staticCompositionLocalOf<Tour?> { null }

/** Brings the item at [index] of [list] to where it can be seen, when the tour shows [spot] and it is not there. */
@Composable
fun TourReaches(spot: TourSpot, list: LazyListState, index: () -> Int) {
    val tour = LocalTour.current ?: return
    val at by rememberUpdatedState(index)
    LaunchedEffect(tour, tour.spot) {
        if (tour.spot != spot) return@LaunchedEffect
        // The page may only just be coming back.
        delay(450)
        val room = list.layoutInfo.viewportSize.height
        val seen = tour.bounds()
        if (at() >= 0 && (seen == null || seen.bottom > minOf(room * 0.7f, tour.free))) list.animateScrollToItem(at(), -minOf(room / 6f, tour.free - (seen?.height ?: 0f)).coerceAtLeast(0f).toInt())
        // On a low screen it may still reach below the card.
        val now = tour.bounds() ?: return@LaunchedEffect
        if (now.bottom > tour.free) list.animateScrollBy(minOf(now.bottom - tour.free, now.top - tour.head).coerceAtLeast(0f))
    }
}

/** The dimmed area does not accept a touch. Keep keyboard and screen-reader focus in the light too. */
@Composable
fun Modifier.tourAccess(first: TourSpot? = null, second: TourSpot? = null, name: String? = null): Modifier {
    val tour = LocalTour.current ?: return this
    if (tour.aside || tour.spot.target == first || tour.spot.target == second) return this
    return focusProperties { canFocus = false }.clearAndSetSemantics { if (name != null) contentDescription = name }
}

/** Marks what the tour lights at [spot], in the [shape] it has itself. Costs nothing while none runs. */
@Composable
fun Modifier.tourSpot(spot: TourSpot, shape: LightShape = LightShape.Pill): Modifier {
    val tour = LocalTour.current ?: return this
    val lit = then(SpotElement(tour, spot, shape))
    // The model chip is inside the message box. The header keeps the thread name even when dimmed.
    return when (spot) {
        TourSpot.Bar, TourSpot.Answer, TourSpot.Thread -> lit.tourAccess(spot)
        TourSpot.Polish, TourSpot.Send, TourSpot.Model -> lit.tourAccess(TourSpot.Send, TourSpot.Model)
        TourSpot.Push, TourSpot.Tools -> lit
    }
}

private data class SpotElement(val tour: Tour, val spot: TourSpot, val shape: LightShape) : ModifierNodeElement<SpotNode>() {
    override fun create() = SpotNode(tour, spot, shape)
    override fun update(node: SpotNode) = node.follow(tour, spot, shape)
}

internal class SpotNode(private var tour: Tour, var spot: TourSpot, var shape: LightShape) : Modifier.Node(), GlobalPositionAwareModifierNode {
    var at: LayoutCoordinates? = null
        private set

    override fun onAttach() = tour.add(this)

    override fun onDetach() {
        tour.drop(this)
        at = null
    }

    fun follow(next: Tour, place: TourSpot, form: LightShape) {
        tour.drop(this)
        tour = next
        spot = place
        shape = form
        tour.add(this)
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        at = coordinates
        tour.moved(this)
    }
}
