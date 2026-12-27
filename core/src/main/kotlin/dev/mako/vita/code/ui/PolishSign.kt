package dev.mako.vita.code.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.strand.LiveLight
import kotlin.math.sin

/** Two lines of words and one that becomes calm, drawn as far as the press has come, and the ring that fills around the button. */
class PolishSign {
    private val path = android.graphics.Path()
    private val wave = path.asComposePath()

    /** The words write themselves one below the other. */
    fun DrawScope.words(share: Float, since: Float, ink: Color) {
        val unit = 20.dp.toPx() / 24f
        val line = 1.9f * unit
        for (row in 0..1) {
            val on = eased(share * 1.8f - 0.35f * row)
            if (on > 0f) Offset(center.x - 7f * unit, center.y + (row * 5f - 5.4f) * unit).let { drawLine(ink, it, it + Offset(14f * unit * on, 0f), line, StrokeCap.Round) }
        }
        val on = eased(share * 1.8f - 0.7f)
        if (on <= 0f) return
        path.rewind()
        for (i in 0..Steps) {
            val u = i / Steps.toFloat() * on
            val y = center.y + (5.4f + 1.7f * sin(u * 9.4f - since.coerceAtMost(600f) * 5f)) * unit
            if (i == 0) path.moveTo(center.x + (u * 14f - 7f) * unit, y) else path.lineTo(center.x + (u * 14f - 7f) * unit, y)
        }
        drawPath(wave, ink, style = Stroke(line, cap = StrokeCap.Round, join = StrokeJoin.Round))
    }

    /** It closes while the finger rests, thicker and brighter the fuller it is. How it leaves is drawn with the edge. Without motion it stays for as long as it works. */
    fun DrawScope.ring(state: PolishState, light: LiveLight) {
        val share = if (state.busy) (if (state.still) 1f else 0f) else state.held
        if (share <= 0.01f) return
        val r = EdgeLight.RingRadius.dp.toPx()
        val color = lerp(lerp(light.start, light.end, share), lerp(light.body, light.crest, 0.35f), share * share)
        drawArc(color, -90f, 360f * share, false, center - Offset(r, r), Size(r * 2, r * 2), alpha = (share * 5f).coerceAtMost(1f), style = Stroke((2.6f + 1.7f * share).dp.toPx(), cap = StrokeCap.Round))
    }

    companion object {
        private const val Steps = 18
        fun eased(value: Float): Float = value.coerceIn(0f, 1f).let { it * it * (3f - 2f * it) }
    }
}
