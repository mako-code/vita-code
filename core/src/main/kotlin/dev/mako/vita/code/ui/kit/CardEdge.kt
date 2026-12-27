package dev.mako.vita.code.ui.kit

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** As far from the edge of a card a bar ends that is held away from it, unless it stands farther from it by itself. */
private val Holds = 12.dp

/**
 * The edge of a card that grows. What is on the card has its whole size from the first picture on, so a bar or a ground
 * would be cut off straight wherever the card ends just then. Held by this, it ends before that edge in every picture,
 * as far as it does once the card is open.
 */
@Stable
internal class CardEdge(/** What can be seen of the card now, in the coordinates of what is on it. */ private val seen: () -> Rect) {
    var ground: LayoutCoordinates? = null

    /**
     * What is left of [lies], which is in the coordinates of [place]. It is empty for as long as the card does not reach
     * it. It ends [most] before the edge, or as near to it as it does by itself, and beside it never nearer than [least].
     */
    fun hold(lies: Rect, place: LayoutCoordinates?, least: Float, most: Float): Rect {
        val ground = ground?.takeIf { it.isAttached } ?: return lies
        val at = ground.localPositionOf(place?.takeIf { it.isAttached } ?: return lies, Offset.Zero)
        val card = seen()
        val wide = ground.size.width
        val high = ground.size.height
        val left = maxOf(lies.left, card.left + (lies.left + at.x).coerceIn(least, most) - at.x)
        val top = maxOf(lies.top, card.top + (lies.top + at.y).coerceAtMost(most) - at.y)
        val right = minOf(lies.right, card.right - (wide - lies.right - at.x).coerceIn(least, most) - at.x)
        val bottom = minOf(lies.bottom, card.bottom - (high - lies.bottom - at.y).coerceAtMost(most) - at.y)
        return if (right <= left || bottom <= top) Rect.Zero else Rect(left, top, right, bottom)
    }
}

internal val LocalCardEdge = staticCompositionLocalOf<CardEdge?> { null }

/** Holds [lies] away from the edge of the card that this is on, if it is on one. What [passes] goes on beyond that edge by itself, as things do that are scrolled sideways. */
internal fun <T> T.heldBy(lies: Rect, place: LayoutCoordinates?, passes: Boolean, scope: ContentDrawScope): Rect where T : CompositionLocalConsumerModifierNode, T : Modifier.Node =
    currentValueOf(LocalCardEdge)?.hold(lies, place, if (passes) Float.NEGATIVE_INFINITY else with(scope) { RowBar.toPx() }, with(scope) { Holds.toPx() }) ?: lies

/** A ground for something on a card over the bar. While the card grows it stays inside of it, with what stands on it. The bar of [glide] covers it. */
fun Modifier.cardGround(color: Color, shape: Shape, glide: Glide? = null): Modifier = this then GroundElement(color, shape, glide)

/** The same under the bar of [glide], with the [corner] that bar has. */
fun Modifier.cardGround(color: Color, corner: Dp, glide: Glide): Modifier = cardGround(color, RoundedCornerShape(corner), glide)

private data class GroundElement(val color: Color, val shape: Shape, val glide: Glide?) : ModifierNodeElement<GroundNode>() {
    override fun create() = GroundNode(color, shape, glide)
    override fun update(node: GroundNode) = node.change(color, shape, glide)
}

private class GroundNode(private var color: Color, private var shape: Shape, private var glide: Glide?) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, CompositionLocalConsumerModifierNode {
    private var place: LayoutCoordinates? = null
    private var outline: Outline? = null
    private var drawn = Size.Unspecified
    private val path = Path()

    fun change(color: Color, shape: Shape, glide: Glide?) {
        if (shape != this.shape) outline = null
        this.color = color
        this.shape = shape
        this.glide = glide
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) { place = coordinates }

    override fun ContentDrawScope.draw() {
        val whole = Rect(Offset.Zero, size)
        val held = heldBy(whole, place, passes = false, this)
        if (held.isEmpty) return
        val outline = outline?.takeIf { drawn == held.size } ?: shape.createOutline(held.size, layoutDirection, this).also { outline = it; drawn = held.size }
        // Drawn for the second time, it is the bar that lies there.
        if (glide?.inking != true) translate(held.left, held.top) { drawOutline(outline, color) }
        if (held == whole) return drawContent()
        path.rewind()
        path.addOutline(outline)
        path.translate(held.topLeft)
        clipPath(path) { this@draw.drawContent() }
    }
}
