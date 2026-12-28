package dev.mako.vita.code.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.strand.of
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.ThreadStatus
import dev.mako.vita.protocol.failed
import dev.mako.vita.protocol.running

/** Home knows the counts. In a conversation the steps can also be completed out of order.
 * The label belongs to the surrounding row so it is read only once. */
@Composable
fun StepTrack(done: Int, total: Int, live: Boolean, modifier: Modifier = Modifier, steps: List<PlanStep>? = null) {
    if (total <= 0) return
    val colors = Vita.colors
    val ink = if (live || done == total) Vita.of(ThreadStatus.Working) else colors.muted
    val quiet = colors.ink.copy(alpha = 0.12f)
    val share = animateFloatAsState(done.toFloat() / total, Springs.settle(), label = "steps")
    val pieces = if (total > 8) 1 else total
    val ordered = pieces == 1 || steps == null || (0 until done).all { steps[it].status == "completed" }
    Spacer(modifier.fillMaxWidth().height(3.dp).drawBehind {
        val gap = minOf(4.dp.toPx(), size.width / (pieces * 3))
        val width = (size.width - gap * (pieces - 1)) / pieces
        val radius = CornerRadius(size.height / 2)
        fun piece(start: Float, fraction: Float, color: Color, alpha: Float = 1f) {
            val length = width * fraction
            val left = if (layoutDirection == LayoutDirection.Ltr) start else size.width - start - length
            drawRoundRect(color, Offset(left, 0f), Size(length, size.height), radius, alpha = alpha)
        }
        for (index in 0 until pieces) {
            val start = index * (width + gap)
            val step = if (pieces == total) steps?.getOrNull(index) else null
            val progress = when {
                ordered -> (share.value * pieces - index).coerceIn(0f, 1f)
                step?.status == "completed" -> 1f
                else -> 0f
            }
            piece(start, 1f, quiet)
            if (step?.failed == true) piece(start, 1f, colors.rose, 0.75f)
            else if (live && pieces > 1 && pieces == total && (step?.running ?: (index == done))) piece(start, 1f, ink, 0.4f)
            if (progress > 0f) piece(start, progress, ink)
        }
    })
}
