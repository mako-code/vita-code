package dev.mako.vita.code.ui.strand

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.Streams
import dev.mako.vita.code.ui.motion.drifts
import dev.mako.vita.code.ui.motion.rememberLoop
import dev.mako.vita.code.ui.theme.Vita
import kotlin.math.PI
import kotlin.math.sin

/** The width that every sign in front of a line about now has, so that its words stand still when it changes. */
val SignWidth = 24.dp

/**
 * An agent at work, as a short piece of the wave that flows by. It is for what goes on as a whole. The ring that turns,
 * [LiveSign], is for the one step that runs. It lies on nothing but the color [on].
 */
@Composable
fun WorkSign(modifier: Modifier = Modifier, on: Color = Vita.colors.sheet) {
    val light = Vita.light
    val flow = rememberLoop(Passes, true)
    val strands = remember(light) { listOf(light.start, light.end, light.crest).map { color -> Brush.horizontalGradient(0f to color.copy(alpha = 0f), 0.28f to color, 0.72f to color, 1f to color.copy(alpha = 0f)) } }
    val line = remember { Path() }
    Spacer(
        modifier.size(SignWidth, 16.dp).drifts(Streams, on, 2, mark = { flow.value.toBits() }, runs = { true }) {
            val stroke = Stroke(1.3.dp.toPx(), cap = StrokeCap.Round)
            val turn = flow.value * 2 * PI.toFloat()
            strands.forEachIndexed { index, color ->
                line.rewind()
                for (at in 0..Points) {
                    val along = at / Points.toFloat()
                    // It is still at both ends and swings in between. Whole turns only, so that no pass begins with a jump.
                    val swing = sin(PI.toFloat() * along)
                    val wave = 0.31f * sin(2 * PI.toFloat() * along - turn + index * 0.95f) + 0.08f * sin(4 * PI.toFloat() * along - 2 * turn + index * 1.9f)
                    val y = size.height * (0.5f + swing * wave)
                    if (at == 0) line.moveTo(0f, y) else line.lineTo(size.width * along, y)
                }
                drawPath(line, color, 0.5f + 0.25f * index, stroke)
            }
        },
    )
}

/** One crest goes by in this time. */
private const val Passes = 2_400
private const val Points = 24
