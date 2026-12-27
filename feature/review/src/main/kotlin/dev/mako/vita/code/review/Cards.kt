package dev.mako.vita.code.review

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.CardPlace
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.line

/** Where row [index] of [count] stands when they are all one card. */
internal fun placeOf(index: Int, count: Int) = CardPlace(first = index == 0, last = index == count - 1)

private fun DrawScope.hair(color: Color, y: Float, start: Dp, end: Dp) {
    val width = 0.75.dp.toPx().coerceAtLeast(1f)
    val ltr = layoutDirection == LayoutDirection.Ltr
    drawLine(color, Offset((if (ltr) start else end).toPx(), y - width / 2), Offset(size.width - (if (ltr) end else start).toPx(), y - width / 2), width)
}

/** The line under a row that lies in no card and no sheet, such as one of a table. */
@Composable
internal fun Modifier.rowLine(last: Boolean = false, start: Dp = 4.dp): Modifier {
    if (last) return this
    val line = Vita.colors.line
    return drawBehind { hair(line, size.height, start, 4.dp) }
}
