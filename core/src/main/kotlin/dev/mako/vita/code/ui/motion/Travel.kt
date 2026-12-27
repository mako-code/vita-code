package dev.mako.vita.code.ui.motion

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.statusBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.OriginPart
import kotlinx.coroutines.flow.collectLatest
import kotlin.math.abs

/**
 * The title and the tile of what was touched, on their way to the head of the page that grows out of it,
 * and back into the row when the page closes. Both ends draw into pictures meanwhile, so nothing is laid
 * out again and neither can be seen twice.
 */
internal class Travel(private val origin: Rect, private val heads: Heads, private val kind: Class<*>, private val far: () -> Float) {
    var row by mutableStateOf<Origin?>(null)
    var head by mutableStateOf<Origin?>(null)

    /** How far it is known where the head of the page is. Before that the words go along with the page. */
    val known = Animatable(0f)

    /** The page is built and has no such head, so the words give way to it. */
    val lost = Animatable(0f)
    var over: LayoutCoordinates? = null

    fun findRow() {
        val at = over?.positionInRoot() ?: return
        val wanted = origin.translate(at)
        row = Origin.onScreen.firstOrNull { one ->
            val bounds = one.place?.takeIf { it.isAttached }?.boundsInRoot() ?: return@firstOrNull false
            one.parts[OriginPart.Title.ordinal] != null && abs(bounds.top - wanted.top) < 4f && abs(bounds.left - wanted.left) < 4f && abs(bounds.bottom - wanted.bottom) < 4f
        }
    }

    /** The upper one of the page's own things that have a title. */
    fun findHead(page: LayoutCoordinates) {
        head = Origin.onScreen.filter { one ->
            one !== row && one.parts[OriginPart.Title.ordinal] != null && generateSequence(one.place?.takeIf { it.isAttached }) { it.parentCoordinates }.any { it === page }
        }.minByOrNull { page.localPositionOf(it.place!!, Offset.Zero).y }
    }

    fun fly(on: Boolean) {
        row?.flying = on
        head?.let(if (on) ::lift else { it -> it.flying = false; it.landed = null })
    }

    /** How far the words of the row have given way to those of the head. */
    private fun turned(t: Float): Float = smooth((t - 0.25f) / 0.4f) * known.value.coerceIn(0f, 1f)

    /** What stands below the title in the head comes once the title is nearly there and the row's is gone, since that may have more lines. */
    private fun lift(head: Origin) {
        head.landed = { smooth((far() - 0.72f) / 0.25f) * smooth((turned(far()) - 0.85f) / 0.15f) }
        head.flying = true
    }

    /** Lands on the head as it is now, and remembers for the next page of this kind where that was. */
    private fun rest(part: OriginPart, page: LayoutCoordinates?): Rect? {
        val at = page?.takeIf { it.isAttached }?.let { inside -> head?.parts?.get(part.ordinal)?.takeIf { it.isAttached }?.let { inside.localBoundingBoxOf(it, clipBounds = false) } }
        if (at != null) heads.at.getOrPut(kind) { arrayOfNulls(OriginPart.entries.size) }[part.ordinal] = at
        return at
    }

    fun DrawScope.draw(t: Float, page: LayoutCoordinates?, top: Float) {
        val over = over?.takeIf { it.isAttached } ?: return
        for (part in Parts) {
            val from = row?.parts?.get(part.ordinal)?.takeIf { it.isAttached }?.let { over.localBoundingBoxOf(it, clipBounds = false) } ?: continue
            // Where it comes to rest, without the way the page itself still has to go.
            val to = rest(part, page)
            val before = heads.at[kind]?.get(part.ordinal)
            // Without a place to go to, the words rise with the page's upper edge and stop below the clock.
            val along = if (before != null) lerp(from, before, t) else from.translate(0f, (-origin.top * t).coerceAtLeast(minOf(0f, top - from.top)))
            val at = if (to == null) along else lerp(along, between(from, to, t), known.value.coerceIn(0f, 1f))
            val way = if (to == null) 0f else turned(t)
            // Both tiles show the same moment of the same stream, so one takes over from the other at once. Seen through, a window would be cut off at its tile.
            val turned = if (part == OriginPart.Tile) (if (way < 0.5f) 0f else 1f) else way
            val gone = if (to == null) lost.value.coerceIn(0f, 1f) else 0f
            picture(row?.pictures?.get(part.ordinal), at, part == OriginPart.Tile, (1f - turned) * (1f - gone))
            picture(head?.pictures?.get(part.ordinal), at, part == OriginPart.Tile, turned)
        }
    }

    /** On the way from the row to the head. Near the head it goes with the page, whose other words lie around it. */
    private fun between(from: Rect, to: Rect, t: Float): Rect {
        val left = 1f - t
        val page = origin.top * PageWay
        val y = to.top + page * left + (from.top - to.top - page) * left * left
        return lerp(from, to, t).let { it.translate(0f, y - it.top) }
    }

    private fun DrawScope.picture(layer: GraphicsLayer?, at: Rect, fits: Boolean, alpha: Float) {
        if (layer == null || layer.isReleased || alpha <= 0.004f) return
        val scale = if (fits && layer.size.width > 0) at.width / layer.size.toSize().width else 1f
        layer.alpha = alpha
        // Where a tile has to fade, for want of a head, it does so without a buffer of its size, beyond which its window reaches.
        if (fits) layer.compositingStrategy = CompositingStrategy.ModulateAlpha
        withTransform({ translate(at.left, at.top); scale(scale, scale, Offset.Zero) }) { drawLayer(layer) }
    }

    private companion object {
        val Parts = listOf(OriginPart.Tile, OriginPart.Title)
        fun smooth(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    }
}

/** How much of the way of its upper edge the content of a page goes too. */
internal const val PageWay = 0.9f

/** Where the heads of pages were the last time, by the kind of page. */
internal class Heads { val at = HashMap<Class<*>, Array<Rect?>>() }

/** Over [layer] while it opens or closes. [page] is the content of the layer, once there is any. */
@Composable
internal fun <S> Travelling(layer: Layer<S>, heads: Heads, page: () -> LayoutCoordinates?) {
    val origin = layer.origin ?: return
    val screen = layer.screen ?: return
    val travel = remember(layer) { Travel(origin, heads, screen.javaClass) { layer.progress.value } }
    val clock = WindowInsets.statusBars
    // Also at the end of the way, for as long as the page that is to take the words over is not built.
    val moving by remember(travel) {
        derivedStateOf { layer.progress.value > 0.001f && (layer.progress.value < 0.999f || (if (travel.head != null) travel.known.value else travel.lost.value) < 0.999f) }
    }
    LaunchedEffect(travel, moving) { travel.fly(moving && travel.row?.parts?.get(OriginPart.Title.ordinal) != null) }
    LaunchedEffect(travel) {
        snapshotFlow { layer.dock.form != null && travel.head == null }.collectLatest { alone ->
            if (!alone) return@collectLatest
            // Its head may still be laid out.
            repeat(6) { withFrameNanos { } }
            travel.lost.animateTo(1f, Springs.settle())
        }
    }
    LaunchedEffect(travel, travel.head) { if (travel.head != null) travel.known.animateTo(1f, Springs.settle()) }
    DisposableEffect(travel) { onDispose { travel.fly(false) } }
    Spacer(
        Modifier.fillMaxSize().onPlaced {
            travel.over = it
            if (travel.row == null) travel.findRow()
        }.drawBehind {
            val t = layer.progress.value
            // Until the row and the head draw their own again, however late that is, these stay.
            if (travel.row?.flying != true) return@drawBehind
            if (travel.head?.place?.isAttached != true) page()?.takeIf { it.isAttached }?.let {
                travel.findHead(it)
                if (travel.row?.flying == true) travel.fly(true)
            }
            with(travel) { draw(t.coerceIn(0f, 1f), page(), clock.getTop(this@drawBehind) + 13.dp.toPx()) }
        },
    )
}
