package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.RowItem

private val shrinks = setOf(RowItem.ProjectName, RowItem.Environment, RowItem.Branch, RowItem.Provider)

/**
 * Facts side by side. What follows a spacer stands at the far edge. When there is too much for the
 * line, names share what the numbers leave, and a short name never pays for a long one.
 */
@Composable
fun FactLine(items: List<RowItem>, modifier: Modifier = Modifier, content: @Composable () -> Unit) = Layout(content, modifier) { measurables, constraints ->
    val gap = 12.dp.roundToPx()
    val shown = items.indices.filter { items[it] != RowItem.Spacer }
    var room = constraints.maxWidth - gap * (shown.size - 1).coerceAtLeast(0)
    val loose = Constraints(maxHeight = constraints.maxHeight)
    val placed = arrayOfNulls<Placeable>(items.size)
    shown.filter { items[it] !in shrinks }.forEach { index ->
        placed[index] = measurables[index].measure(loose.copy(maxWidth = room.coerceAtLeast(0))).also { room -= it.width }
    }
    val names = shown.filter { items[it] in shrinks }.sortedBy { measurables[it].maxIntrinsicWidth(Constraints.Infinity) }
    names.forEachIndexed { at, index ->
        placed[index] = measurables[index].measure(loose.copy(maxWidth = (room / (names.size - at)).coerceAtLeast(0))).also { room -= it.width }
    }
    val height = placed.maxOfOrNull { it?.height ?: 0 } ?: 0
    val split = items.lastIndexOf(RowItem.Spacer)
    layout(constraints.maxWidth, height) {
        var x = 0
        for (index in 0 until if (split < 0) items.size else split) placed[index]?.let { it.placeRelative(x, (height - it.height) / 2); x += it.width + gap }
        x = constraints.maxWidth
        if (split >= 0) for (index in items.lastIndex downTo split + 1) placed[index]?.let { x -= it.width; it.placeRelative(x, (height - it.height) / 2); x -= gap }
    }
}
