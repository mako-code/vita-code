package dev.mako.vita.code.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.VerticalAlignmentLine
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Glide
import dev.mako.vita.code.ui.kit.LocalGlide
import dev.mako.vita.code.ui.kit.beneathGlide
import dev.mako.vita.code.ui.theme.Vita

/** Where a row stands in its card. A card is as many rows as follow each other without a heading. */
data class CardPlace(val first: Boolean, val last: Boolean)

/** Finds the place of every row. [inCard] is false for headings and the like, which part two cards. */
fun <T> cardPlaces(items: List<T>, inCard: (T) -> Boolean): List<CardPlace?> = items.mapIndexed { index, item ->
    if (!inCard(item)) null
    else CardPlace(first = index == 0 || !inCard(items[index - 1]), last = index == items.lastIndex || !inCard(items[index + 1]))
}

/**
 * The solid ground a list row lies on. Neighbours join into one card, parted by a thin line that starts
 * where the text does and ends [end] from the edge of the page. It draws in the row's own layer, so a
 * lazy list needs no surface around it.
 */
@Composable
fun Modifier.listCard(place: CardPlace?, textStart: Dp = 24.dp, corner: Dp = 22.dp, end: Dp = 24.dp): Modifier {
    if (place == null) return this
    return this then StillPartElement(place, textStart, corner, end, Vita.colors.raised, Vita.colors.line)
}

private data class StillPartElement(val place: CardPlace, val textStart: Dp, val corner: Dp, val end: Dp, val color: Color, val line: Color) : ModifierNodeElement<StillPart>() {
    override fun create() = StillPart(this)
    override fun update(node: StillPart) = node.wear(this)
}

/** The part of a row that does not move. */
private class StillPart(private var look: StillPartElement) : CardPart() {
    private val block = Path()
    private var cut = Size.Unspecified

    fun wear(look: StillPartElement) {
        this.look = look
        cut = Size.Unspecified
        invalidateDraw()
    }

    override fun DrawScope.ground(much: Float, other: Color) = plain(look.color, much, other)

    override fun ContentDrawScope.draw() {
        if (cut != size) {
            cut = size
            val side = CardSide.toPx()
            val round = CornerRadius(look.corner.toPx())
            val top = if (look.place.first) round else CornerRadius.Zero
            val bottom = if (look.place.last) round else CornerRadius.Zero
            block.rewind()
            block.addRoundRect(RoundRect(side, 0f, size.width - side, size.height, top, top, bottom, bottom))
        }
        drawPath(block, look.color)
        if (!look.place.last) {
            val hair = hair()
            val ltr = layoutDirection == LayoutDirection.Ltr
            drawLine(look.line, Offset((if (ltr) look.textStart else look.end).toPx(), size.height - hair / 2), Offset(size.width - (if (ltr) look.end else look.textStart).toPx(), size.height - hair / 2), hair)
        }
        words()
        clipPath(block) { lit() }
    }
}

internal fun Density.hair() = HairWidth.toPx().coerceAtLeast(1f)
private val HairWidth = 0.75.dp

/** Where the text of a row starts, from the left. It passes through whatever wraps the row, so a card still finds it. */
private val RowText = VerticalAlignmentLine(::minOf)

/** Makes this one row of its card, whose text starts [start] from its edge. */
fun Modifier.cardRow(start: Dp): Modifier = sheetRow().layout { measurable, constraints ->
    val row = measurable.measure(constraints)
    layout(row.width, row.height, mapOf(RowText to if (layoutDirection == LayoutDirection.Ltr) start.roundToPx() else row.width - start.roundToPx())) { row.place(0, 0) }
}

private data class RowLine(val y: Int, val text: Int, val alpha: Float)

/**
 * Rows below each other, parted by the line of [listCard]. A line belongs to two rows that can both be
 * seen: none stands before the first or after the last one, or between a row and what explains it or a
 * button below it. While a row grows in or shrinks away, its line comes and goes with it.
 */
@Composable
fun CardRows(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    // Within a card its lines are lines of that card.
    val glide = LocalGlide.current
    CardRows(modifier, if (glide == null) 12.dp else 20.dp, glide, content)
}

/** The lines end [inset] from the edge and give way to the bar of [glide]. */
@Composable
internal fun CardRows(modifier: Modifier, inset: Dp, glide: Glide?, content: @Composable () -> Unit) {
    val color = Vita.colors.line
    val place = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var lines by remember { mutableStateOf(emptyList<RowLine>()) }
    Layout(
        // The card draws them, also when it lies in a sheet.
        { WithoutRowLines(content) },
        modifier.fillMaxWidth().then(if (glide == null) Modifier else Modifier.onPlaced { place[0] = it }).beneathGlide(glide) {
            val end = inset.toPx()
            val hair = hair()
            for (line in lines) {
                val y = line.y - hair / 2
                val seen = line.alpha * (1f - (glide?.nearness(place[0], y, 6.dp.toPx()) ?: 0f))
                if (layoutDirection == LayoutDirection.Ltr) drawLine(color, Offset(line.text.toFloat(), y), Offset(size.width - end, y), hair, alpha = seen)
                else drawLine(color, Offset(end, y), Offset(line.text.toFloat(), y), hair, alpha = seen)
            }
        },
    ) { measurables, constraints ->
        val rows = measurables.map { it.measure(constraints.copy(minHeight = 0)) }
        val whole = 32.dp.toPx()
        val found = ArrayList<RowLine>()
        var y = 0
        var above = AlignmentLine.Unspecified
        // How much there is to see of the fullest row so far. A line needs one above it.
        var seen = 0f
        for (row in rows) {
            if (row.height == 0) continue
            val text = row[RowText]
            if (text != AlignmentLine.Unspecified) {
                val here = (row.height / whole).coerceAtMost(1f)
                if (above != AlignmentLine.Unspecified) found += RowLine(y, above, minOf(here, seen))
                above = text
                seen = maxOf(seen, here)
            }
            y += row.height
        }
        lines = found
        layout(rows.maxOfOrNull { it.width } ?: constraints.minWidth, y.coerceAtLeast(constraints.minHeight)) {
            var top = 0
            rows.forEach { row ->
                row.placeRelative(0, top)
                top += row.height
            }
        }
    }
}
