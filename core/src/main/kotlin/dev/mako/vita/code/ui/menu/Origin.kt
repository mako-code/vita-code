package dev.mako.vita.code.ui.menu

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.traverseAncestors
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.CardPart

/** What a menu's head takes over from the thing that was touched, so that none of it blinks or jumps. */
enum class OriginPart { Tile, Title, Detail, Aside }

/**
 * The thing a menu grows out of and closes back into, wherever it is by then. Its ground has [corner] and
 * lies [side] in from the left and right edge of the element with [menuOrigin].
 */
@Stable
class Origin(internal val corner: Dp = 22.dp, internal val side: Dp = 12.dp, /** It has no ground of its own, so the menu comes up over it. */ internal val bare: Boolean = false) {
    internal var place: LayoutCoordinates? = null
    internal val parts = arrayOfNulls<LayoutCoordinates>(OriginPart.entries.size)

    /** The part of a card it lies on. */
    internal var card: CardPart? = null

    /** While a menu stands in its place it draws nothing itself. */
    internal var taken by mutableStateOf(false)

    /** The color of its title, which may be quieter than in the head. */
    internal var ink = Color.Unspecified
    internal var weight: FontWeight? = null

    /** All of it that the head does not take over, for the first moments on the menu's surface. The menu brings it along, so that it is there in its first frame. */
    internal var picture: GraphicsLayer? = null

    fun lend(graphics: GraphicsContext) {
        if (place != null && picture?.isReleased != false) picture = graphics.createGraphicsLayer()
    }

    /** While a page grows out of it or closes back into it, its tile and title are drawn on their way, from these. */
    internal var flying by mutableStateOf(false)
    /** How near its title is to its place meanwhile, for what stands beside it. */
    internal var landed: (() -> Float)? = null
    internal val pictures = arrayOfNulls<GraphicsLayer>(OriginPart.entries.size)

    internal companion object {
        /** All that are laid out now. Only touched on the main thread. */
        val onScreen = LinkedHashSet<Origin>()
    }

    /** Where it is in the window, without the room beside its ground. */
    internal fun inWindow(): Rect? = place?.takeIf { it.isAttached }?.boundsInRoot()?.let { Rect(it.left, it.top, it.right, it.bottom) }

    /** Where [part] is, seen from the upper left corner of the element. */
    internal fun rect(part: OriginPart): Rect? {
        val place = place?.takeIf { it.isAttached } ?: return null
        return parts[part.ordinal]?.takeIf { it.isAttached }?.let { place.localBoundingBoxOf(it, clipBounds = false) }
    }
}

@Composable
fun rememberOrigin(corner: Dp = 22.dp, side: Dp = 12.dp): Origin = remember(corner, side) { Origin(corner, side) }

/** The origin of the row around this, for its parts to find. */
val LocalOrigin = staticCompositionLocalOf<Origin?> { null }

/** Marks the element a menu grows out of. */
fun Modifier.menuOrigin(origin: Origin): Modifier = this then OriginElement(origin)

/** Marks what the head of the menu takes over. Without an origin around it this does nothing. A title tells its [ink] and [weight] where they are not those of a row. */
@Composable
fun Modifier.menuPart(part: OriginPart, ink: Color = Color.Unspecified, weight: FontWeight? = null): Modifier = LocalOrigin.current?.let { this then PartElement(it, part, ink, weight) } ?: this

/** As above, for the element that has the [origin] at hand. */
fun Modifier.menuPart(origin: Origin, part: OriginPart, ink: Color = Color.Unspecified): Modifier = this then PartElement(origin, part, ink)

private data class OriginElement(val origin: Origin) : ModifierNodeElement<OriginNode>() {
    override fun create() = OriginNode(origin)
    override fun update(node: OriginNode) {
        Origin.onScreen -= node.origin
        node.origin = origin
        Origin.onScreen += origin
        node.findCard()
    }
}

private class OriginNode(var origin: Origin) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {
    override fun onAttach() {
        Origin.onScreen += origin
        findCard()
    }

    fun findCard() {
        origin.card = null
        traverseAncestors(CardPart) { origin.card = it as? CardPart; false }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) { origin.place = coordinates }

    override fun ContentDrawScope.draw() {
        if (!origin.taken) {
            free()
            return drawContent()
        }
        val picture = origin.picture?.takeIf { !it.isReleased } ?: requireGraphicsContext().createGraphicsLayer().also { origin.picture = it }
        picture.record { this@draw.drawContent() }
    }

    private fun free() {
        origin.picture?.let { if (!it.isReleased) requireGraphicsContext().releaseGraphicsLayer(it) }
        origin.picture = null
    }

    override fun onDetach() {
        free()
        origin.place = null
        origin.card = null
        Origin.onScreen -= origin
    }
}

private data class PartElement(val origin: Origin, val part: OriginPart, val ink: Color, val weight: FontWeight? = null) : ModifierNodeElement<PartNode>() {
    override fun create() = PartNode(origin, part).also { tell() }
    override fun update(node: PartNode) { node.origin = origin; node.part = part; tell() }
    private fun tell() {
        if (part != OriginPart.Title) return
        origin.ink = ink
        origin.weight = weight
    }
}

private class PartNode(var origin: Origin, var part: OriginPart) : Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode {
    override fun onGloballyPositioned(coordinates: LayoutCoordinates) { origin.parts[part.ordinal] = coordinates }
    override fun ContentDrawScope.draw() {
        if (origin.taken) return
        if (origin.flying && part == OriginPart.Detail) origin.landed?.let { landed ->
            val seen = landed()
            if (seen >= 1f) return drawContent()
            if (seen <= 0f) return
            drawContext.canvas.saveLayer(Rect(Offset.Zero, size), Paint().apply { alpha = seen })
            drawContent()
            return drawContext.canvas.restore()
        }
        if (!origin.flying || part != OriginPart.Title && part != OriginPart.Tile) {
            free()
            return drawContent()
        }
        val picture = origin.pictures[part.ordinal]?.takeIf { !it.isReleased } ?: requireGraphicsContext().createGraphicsLayer().also { origin.pictures[part.ordinal] = it }
        picture.record { this@draw.drawContent() }
    }

    private fun free() {
        origin.pictures[part.ordinal]?.let { if (!it.isReleased) requireGraphicsContext().releaseGraphicsLayer(it) }
        origin.pictures[part.ordinal] = null
    }

    override fun onDetach() {
        free()
        origin.parts[part.ordinal] = null
    }
}
