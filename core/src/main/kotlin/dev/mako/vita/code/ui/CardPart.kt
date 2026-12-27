package dev.mako.vita.code.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.traverseAncestors
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** From the edge of the page to a card. */
internal val CardSide = 12.dp

/** The most room a card has beyond the words of its first and its last row. It belongs to them. */
private val EndRoom = 8.dp

private const val Glows = 0.07f

/** So much smaller what is written gets under a finger that holds it. */
private const val Settles = 0.01f

/** The light under a finger on a row, and how far the row has settled under it. */
@Stable
internal class RowLight {
    val glow = Animatable(0f)
    val sunk = Animatable(0f)
    var ink = Color.Unspecified

    /** Its menu grows out of all that belongs to it, so all of it lights up. */
    var holds = false

    /** The part of a card that shows it, or null for a row that lies in none. */
    var card by mutableStateOf<CardPart?>(null)
    var node: LightNode? = null

    /** A finger has come. */
    fun begin() {
        card = node?.card()?.takeIf { it.shows(this) }
    }
}

/** For the row that is touched: it looks for its card, and only without one it draws the light itself, [inset] from its sides. */
internal data class LightElement(val light: RowLight, val inset: Dp) : ModifierNodeElement<LightNode>() {
    override fun create() = LightNode(light, inset)
    override fun update(node: LightNode) = node.change(light, inset)
}

internal class LightNode(private var light: RowLight, private var inset: Dp) : Modifier.Node(), DrawModifierNode, LayoutAwareModifierNode {
    var at: LayoutCoordinates? = null
        private set

    fun change(light: RowLight, inset: Dp) {
        this.light = light
        this.inset = inset
        light.node = this
    }

    fun card(): CardPart? {
        var found: CardPart? = null
        traverseAncestors(CardPart) { found = it as? CardPart; false }
        return found
    }

    override fun onAttach() { light.node = this }

    override fun onDetach() {
        at = null
        light.card = null
    }

    override fun onPlaced(coordinates: LayoutCoordinates) { at = coordinates }

    override fun ContentDrawScope.draw() {
        if (light.card != null) return drawContent()
        if (light.glow.value > 0f) {
            val side = inset.toPx()
            drawRoundRect(light.ink, Offset(side, 1.dp.toPx()), Size(size.width - side * 2, size.height - 2.dp.toPx()), CornerRadius(18.dp.toPx()), alpha = light.glow.value * Glows)
        }
        settled(if (light.holds) light.sunk.value else 0f)
    }
}

private fun ContentDrawScope.settled(sunk: Float) = if (sunk == 0f) drawContent() else scale(1f - Settles * sunk) { this@settled.drawContent() }

/**
 * One row's part of a card. It shows the light under a finger for whatever is touched in it, since only it knows how far
 * the card goes there and which corners it has. Those who are touched find it by themselves.
 */
internal abstract class CardPart : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, TraversableNode {
    override val traverseKey: Any get() = CardPart

    protected var at: LayoutCoordinates? = null
    private var light by mutableStateOf<RowLight?>(null)

    /** Whether it lies in the card at this moment. */
    protected open val lies: Boolean get() = true

    /** How much smaller all that is written on it is under the finger. */
    val settled: Float get() = light?.takeIf { it.holds }?.let { Settles * it.sunk.value } ?: 0f

    /** Shows [light] from now on, if that is on something as wide as the card. A picture or a button on a row has a light of its own. */
    fun shows(light: RowLight): Boolean {
        val row = within(light) ?: return false
        val side = with(requireDensity()) { CardSide.toPx() }
        if (!lies || row.left > side + 1f || row.right < at!!.size.width - side - 1f) return false
        this.light = light
        return true
    }

    private fun within(light: RowLight) = light.node?.at?.takeIf { it.isAttached }?.let { row -> at?.takeIf { it.isAttached }?.localBoundingBoxOf(row, clipBounds = false) }

    /** The light, from edge to edge and over all that is on it, or a button there would vanish in it. The card has cut itself out before. */
    protected fun DrawScope.lit() {
        val light = light ?: return
        if (light.glow.value <= 0f) return
        val row = if (light.holds) null else within(light) ?: return
        val end = EndRoom.toPx()
        val from = row?.top?.takeIf { it > end } ?: 0f
        val to = row?.bottom?.takeIf { it < size.height - end } ?: size.height
        drawRect(shine, Offset(0f, from), Size(size.width, to - from))
    }

    protected fun ContentDrawScope.words() = settled(light?.takeIf { it.holds }?.sunk?.value ?: 0f)

    /** The color of the light at this moment, which is seen through. */
    val shine: Color get() = light?.let { it.ink.copy(alpha = it.glow.value * Glows) } ?: Color.Transparent

    /** For the menu that grows out of this row: [much] of what its words lie on, light and all, and else the [other] color. */
    abstract fun DrawScope.ground(much: Float, other: Color)

    /** In one color, so that no shade is rounded twice and goes the wrong way. */
    protected fun DrawScope.plain(color: Color, much: Float, other: Color) = drawRect(lerp(other, shine.compositeOver(color), much))

    override fun onDetach() {
        at = null
        light = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) { at = coordinates }

    companion object
}
