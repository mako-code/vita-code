package dev.mako.vita.code.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density

/** Widest a block gets when nothing limits it. Far below what Compose can still measure. */
private const val WidestNatural = 100_000

/** Gives content that needs a limited width its own natural width when the parent has no limit. */
internal fun Modifier.limited(): Modifier = layout { inner, constraints ->
    val limits = if (constraints.hasBoundedWidth) constraints else constraints.copy(maxWidth = inner.maxIntrinsicWidth(constraints.maxHeight).coerceIn(constraints.minWidth, maxOf(WidestNatural, constraints.minWidth)))
    val placed = inner.measure(limits)
    layout(placed.width, placed.height) { placed.place(0, 0) }
}

/** What content that is only built once it knows its limits says about its size. Compose can't ask such content itself. */
internal interface NaturalSize {
    fun Density.narrowest(): Int
    fun Density.widest(): Int
    fun Density.height(width: Int): Int
}

internal fun Modifier.sized(natural: NaturalSize): Modifier = this then NaturalElement(natural)

private data class NaturalElement(val natural: NaturalSize) : ModifierNodeElement<NaturalNode>() {
    override fun create() = NaturalNode(natural)
    override fun update(node: NaturalNode) {
        node.natural = natural
    }
}

private class NaturalNode(var natural: NaturalSize) : Modifier.Node(), LayoutModifierNode {
    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placed = measurable.measure(constraints)
        return layout(placed.width, placed.height) { placed.place(0, 0) }
    }

    override fun IntrinsicMeasureScope.minIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = with(natural) { narrowest() }
    override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurable: IntrinsicMeasurable, height: Int) = with(natural) { widest() }
    override fun IntrinsicMeasureScope.minIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = with(natural) { height(width) }
    override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurable: IntrinsicMeasurable, width: Int) = with(natural) { height(width) }
}
