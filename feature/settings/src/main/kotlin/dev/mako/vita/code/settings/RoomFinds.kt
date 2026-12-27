package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.play.FindPicture
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.Finds

/** The newest at the start of the wave. The rest of the collection stays in the album. */
@Composable
internal fun RoomFinds(finds: Map<FindId, Long>) {
    val latest = remember(finds) { finds.entries.sortedByDescending { it.value }.mapNotNull { Finds.of(it.key) }.take(4) }
    if (latest.isEmpty()) return
    Layout(modifier = Modifier.fillMaxWidth(), content = {
        latest.forEachIndexed { index, find ->
            FindPicture(find.id, Modifier.size(when (index) { 0 -> 40.dp; 1 -> 32.dp; 2 -> 30.dp; else -> 24.dp }))
        }
    }) { children, constraints ->
        val pieces = children.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, 190.dp.roundToPx()) {
            fun put(index: Int, at: Float, y: Int) {
                val piece = pieces.getOrNull(index) ?: return
                piece.placeRelative((at * constraints.maxWidth).toInt() - piece.width / 2, y.dp.roundToPx() - piece.height)
            }
            put(0, 0.145f, 165)
            put(1, 0.85f, 156)
            put(2, 0.065f, 158)
            put(3, 0.93f, 164)
        }
    }
}
