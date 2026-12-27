package dev.mako.vita.code.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.TraversableNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.findNearestAncestor
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.tellsTouch
import dev.mako.vita.code.ui.theme.LocalColors
import kotlin.math.abs
import kotlinx.coroutines.launch

/**
 * The rows of one sheet. They may lie in columns, in lazy lists or in the sheet itself, so no layout
 * knows them all. Each one looks for the row that ends where it begins, and draws the line between them.
 */
internal class RowLines(val inset: Dp = 24.dp) {
    var sheet: LayoutCoordinates? = null
    val rows = ArrayList<RowNode>()
}

internal val LocalRowLines = staticCompositionLocalOf<RowLines?> { null }

/** Parts the rows inside by a thin line that ends [inset] from the edge, wherever two of them touch. A sheet does this by itself. */
@Composable
fun WithRowLines(inset: Dp, content: @Composable (Modifier) -> Unit) {
    val lines = remember { RowLines(inset) }
    CompositionLocalProvider(LocalRowLines provides lines) { content(Modifier.onPlaced { lines.sheet = it }) }
}

/** For what lies in a sheet without being a list: a conversation, or a heading that can be tapped. */
@Composable
fun WithoutRowLines(content: @Composable () -> Unit) = CompositionLocalProvider(LocalRowLines provides null, content)

private val TextLeft = VerticalAlignmentLine(::minOf)
private val TextRight = VerticalAlignmentLine(::maxOf)

/** Lets the row around a text find where it starts, on either side. [Text] has it, other text in a row of a sheet needs it. */
@Composable
fun Modifier.rowText(): Modifier = if (LocalRowLines.current == null) this else layout { measurable, constraints ->
    val text = measurable.measure(constraints)
    layout(text.width, text.height, mapOf(TextLeft to 0, TextRight to text.width)) { text.place(0, 0) }
}

/** Makes this a row of its sheet. On a page it is what the next page grows out of. */
internal fun Modifier.sheetRow(): Modifier = (this then RowElement).tellsTouch()

private data object RowElement : ModifierNodeElement<RowNode>() {
    override fun create() = RowNode()
    override fun update(node: RowNode) = Unit
}

internal class RowNode : Modifier.Node(), GlobalPositionAwareModifierNode, DrawModifierNode, CompositionLocalConsumerModifierNode, TraversableNode {
    override val traverseKey: Any get() = RowNode
    private var lines: RowLines? = null
    private var place: LayoutCoordinates? = null
    private var above: RowNode? = null
    private var parted = false
    private var from = 0f
    private var to = 0f
    private val shown = Animatable(0f)

    override fun onDetach() {
        val left = lines
        left?.rows?.remove(this)
        lines = null
        place = null
        above = null
        left?.rows?.forEach { row -> if (row.above === this) row.place?.takeIf { it.isAttached }?.let(row::onGloballyPositioned) }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val lines = lines ?: join() ?: return
        val first = place == null
        place = coordinates
        val next = above?.takeIf { counts() && it.endsAt(coordinates) } ?: if (counts()) lines.rows.firstOrNull { it !== this && it.endsAt(coordinates) } else null
        above = next
        if (next != null && place(next)) invalidateDraw()
        if (parted == (next != null)) return
        parted = next != null
        // A list that opens has its lines at once. Later ones come and go softly, like the rows they part.
        coroutineScope.launch { if (first) shown.snapTo(if (parted) 1f else 0f) else shown.animateTo(if (parted) 1f else 0f, tween(180)) }
    }

    /** A row inside another one, such as the touch area of a list row, leaves the line to it. */
    private fun join(): RowLines? {
        val own = currentValueOf(LocalRowLines) ?: return null
        if (findNearestAncestor() != null) return null
        own.rows += this
        lines = own
        return own
    }

    /** Whether this has words and is as wide as a row, which a tile or a chip is not. */
    private fun counts(): Boolean {
        val sheet = lines?.sheet?.takeIf { it.isAttached } ?: return false
        val place = place?.takeIf { it.isAttached } ?: return false
        return place.size.height > 0 && place.size.width >= sheet.size.width * 0.7f && place[TextLeft] != AlignmentLine.Unspecified
    }

    private fun endsAt(below: LayoutCoordinates): Boolean {
        val here = place?.takeIf { it.isAttached } ?: return false
        return below.isAttached && abs(below.localPositionOf(here, Offset(0f, here.size.height.toFloat())).y) < 1f && counts()
    }

    /** The line starts below the words of the row above, as in a card. True if it moved. */
    private fun place(above: RowNode): Boolean {
        val here = place ?: return false
        val over = above.place ?: return false
        val lines = lines ?: return false
        val sheet = lines.sheet ?: return false
        val inset = lines.inset.value * currentValueOf(LocalDensity).density
        val edge = here.localPositionOf(sheet, Offset.Zero).x
        val left: Float
        val right: Float
        if (currentValueOf(LocalLayoutDirection) == LayoutDirection.Ltr) {
            left = maxOf(edge + inset, here.localPositionOf(over, Offset(over[TextLeft].toFloat(), 0f)).x)
            right = minOf(here.size.width.toFloat(), edge + sheet.size.width - inset)
        } else {
            left = maxOf(0f, edge + inset)
            right = minOf(edge + sheet.size.width - inset, here.localPositionOf(over, Offset(over[TextRight].toFloat(), 0f)).x)
        }
        if (left == from && right == to) return false
        from = left
        to = right
        return true
    }

    override fun ContentDrawScope.draw() {
        val seen = shown.value
        if (seen > 0f) hair().let { drawLine(lineColor(), Offset(from, it / 2), Offset(to, it / 2), it, alpha = seen) }
        drawContent()
    }

    private fun lineColor(): Color = currentValueOf(LocalColors).line

    private companion object
}
