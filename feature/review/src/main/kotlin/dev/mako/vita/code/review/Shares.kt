package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Dot
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.protocol.review.ForgeLabel
import dev.mako.vita.protocol.take
import kotlin.math.sqrt

/** Added and removed lines in the colors of what they count. */
internal fun changedLines(additions: Int, deletions: Int, colors: VitaColors): AnnotatedString = buildAnnotatedString {
    if (additions > 0 || deletions == 0) withStyle(SpanStyle(colors.mint)) { append("+${grouped(additions)}") }
    if (additions > 0 && deletions > 0) append(" ")
    if (deletions > 0) withStyle(SpanStyle(colors.rose)) { append("−${grouped(deletions)}") }
}

private val Longest = 72.dp
private val Shortest = 6.dp

/**
 * How much of a change lies in one file, and how it parts into added and removed. The length goes by the root
 * of the count, so one long lock file does not make points of all others.
 */
@Composable
internal fun ShareBar(additions: Int, deletions: Int, largest: Int, modifier: Modifier = Modifier) {
    val colors = Vita.colors
    Spacer(
        modifier.size(Longest, 5.dp).semantics { contentDescription = say(R.string.review_spoken_lines, grouped(additions), grouped(deletions)) }.drawBehind {
            val all = additions.toLong() + deletions
            if (all <= 0 || largest <= 0 || size.width == 0f) return@drawBehind
            val both = additions > 0 && deletions > 0
            // As the pane narrows, shrink the two ends and the gap together.
            val gap = if (both) minOf(3.dp.toPx(), size.width / 5) else 0f
            val available = size.width - gap
            val minimum = minOf(available, Shortest.toPx() * if (both) 2 else 1)
            val wide = (size.width * sqrt(all / largest.toFloat()) - gap).coerceIn(minimum, available)
            val added = when {
                additions == 0 -> 0f
                deletions == 0 -> wide
                else -> (wide * additions / all).coerceIn(minimum / 2, wide - minimum / 2)
            }
            val round = CornerRadius(size.height / 2)
            val ltr = layoutDirection == LayoutDirection.Ltr
            fun part(from: Float, width: Float, color: Color) { if (width > 0f) drawRoundRect(color, Offset(if (ltr) from else size.width - from - width, 0f), Size(width, size.height), round) }
            // They end where the values of all other rows end.
            val start = size.width - wide - gap
            part(start, added, colors.mint)
            part(start + added + gap, wide - added, colors.rose)
        },
    )
}

/** The colors a host gave its labels, one over the edge of the other. Their names stand beside them. */
@Composable
internal fun LabelDots(labels: List<ForgeLabel>) = Row(Modifier.clearAndSetSemantics { }, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
    labels.take(4).forEach { Dot(labelColor(it.color) ?: Vita.colors.faint) }
}
