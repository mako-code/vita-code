package dev.mako.vita.code.ui.strand

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.rememberLoop
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.ink
import dev.mako.vita.code.ui.theme.WaveColors
import dev.mako.vita.protocol.ThreadStatus
import kotlin.math.cos
import kotlin.math.sin

/**
 * The light of the wave where there is no wave: in what thinks, in the message box, over words that are being
 * rewritten. It always runs from [start] over [body] to [end] and is brightest at its [crest].
 */
@Immutable
data class LiveLight(val start: Color, val body: Color, val end: Color, val crest: Color)

/** The colors of the wave the user has chosen, wherever something shines. */
val Vita.light: LiveLight
    @Composable get() {
        val wave = Vita.wave.colors
        val dark = Vita.colors.dark
        return remember(wave, dark) { lightOf(wave, dark) }
    }

/** The light of polishing. It is the same unless the user gave it colors of its own. */
val Vita.polish: LiveLight
    @Composable get() {
        val own = Vita.polishColors ?: return Vita.light
        val dark = Vita.colors.dark
        return remember(own, dark) { lightOf(own, dark) }
    }

internal fun lightOf(wave: WaveColors, dark: Boolean) = LiveLight(wave.at(0.3f), wave.at(0.55f), wave.at(0.95f), if (dark) lerp(wave.light, Color.White, 0.35f) else wave.light)

/** What a thread does, as the color of the words for it. Whatever works has the color of the wave. */
@Composable
fun Vita.of(status: ThreadStatus): Color = when (status) {
    ThreadStatus.Approval, ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Request -> asks
    ThreadStatus.Preparing, ThreadStatus.Working, ThreadStatus.Waiting -> light.body.let { if (colors.dark) it else it.ink(ReadOnPaper) }
    ThreadStatus.Failed, ThreadStatus.Limited -> colors.rose
    ThreadStatus.Done -> colors.ink
    ThreadStatus.Connecting, ThreadStatus.Offline, ThreadStatus.Ready -> colors.faint
}

/** Whatever waits for the user has the color in which the wave swells for it. */
val Vita.asks: Color
    @Composable get() = wave.colors.asks(colors.dark)

/** The same for whoever draws outside of a composition. */
fun WaveColors.asks(dark: Boolean): Color = if (dark) waiting else waiting.ink(ReadOnPaper)

/** With this much light a color can still be read on a white card. A wave is only looked at and may have more. */
private const val ReadOnPaper = 0.15f

/** What a small ring can say. All of them are the same ring, so that they read as one thing that changes. */
enum class LiveKind { Works, Waits, Trouble, Queued, Settled, Asleep, Awake }

/** One ring for everything that goes on. While something works, a light runs round it. */
@Composable
fun LiveSign(kind: LiveKind, modifier: Modifier = Modifier, size: Dp = 16.dp) {
    val colors = Vita.colors
    val light = Vita.light
    val asks = Vita.asks
    val turn = rememberLoop(Round, kind == LiveKind.Works)
    Spacer(
        modifier.size(size).drawWithCache {
            val runner = Runner(light, density)
            val r = this.size.minDimension / 2 - 2.2.dp.toPx()
            val check = Path().apply { moveTo(-0.42f * r, 0.04f * r); lineTo(-0.1f * r, 0.36f * r); lineTo(0.46f * r, -0.3f * r) }
            onDrawBehind {
                val thin = 1.6.dp.toPx()
                fun ring(color: Color) = drawCircle(color, r, style = Stroke(thin))
                when (kind) {
                    LiveKind.Works -> with(runner) { draw(center, r, turn.value, colors.line) }
                    LiveKind.Waits -> { ring(asks); drawCircle(asks, r * 0.4f) }
                    LiveKind.Trouble -> { ring(colors.rose); drawLine(colors.rose, center - Offset(r * 0.4f, 0f), center + Offset(r * 0.4f, 0f), thin, StrokeCap.Round) }
                    LiveKind.Queued -> repeat(3) { drawArc(colors.faint, it * 120f - 80f, 76f, false, center - Offset(r, r), Size(r * 2, r * 2), style = Stroke(thin, cap = StrokeCap.Round)) }
                    LiveKind.Settled -> { ring(colors.faint); translate(center.x, center.y) { drawPath(check, colors.muted, style = Stroke(thin, cap = StrokeCap.Round, join = StrokeJoin.Round)) } }
                    LiveKind.Asleep -> {
                        ring(colors.faint)
                        drawLine(colors.muted, center, center - Offset(0f, r * 0.5f), thin, StrokeCap.Round)
                        drawLine(colors.muted, center, center + Offset(r * 0.36f, 0f), thin, StrokeCap.Round)
                    }
                    LiveKind.Awake -> { ring(colors.muted); drawCircle(colors.muted, r * 0.36f) }
                }
            }
        },
    )
}

/** The light goes round once in this time. */
const val Round = 2_800

/** A light with a long tail that runs round a ring, as it runs along the edge of the message box. One drawing, turned. */
class Runner(private val light: LiveLight, density: Float) {
    private val dp = density
    private val tail = Brush.sweepGradient(0f to light.start.copy(alpha = 0f), 0.3f to light.start.copy(alpha = 0.25f), 0.75f to light.body, 0.93f to light.end, 1f to light.crest, center = Offset.Zero)
    private val glow = Brush.radialGradient(0f to light.body.copy(alpha = 0.55f), 0.5f to light.end.copy(alpha = 0.16f), 1f to light.end.copy(alpha = 0f), center = Offset.Zero, radius = 1f)

    /** [turn] is how far round it has come, from 0 to 1. */
    fun DrawScope.draw(at: Offset, r: Float, turn: Float, quiet: Color) = translate(at.x, at.y) {
        val wide = 2f * dp
        drawCircle(quiet, r, Offset.Zero, style = Stroke(1.6f * dp))
        val angle = turn * 360f - 90f
        rotate(angle, Offset.Zero) { drawCircle(tail, r, Offset.Zero, style = Stroke(wide)) }
        val rad = Math.toRadians(angle.toDouble())
        val head = Offset(cos(rad).toFloat() * r, sin(rad).toFloat() * r)
        val far = 6.5f * dp
        translate(head.x, head.y) {
            drawContext.canvas.save()
            drawContext.canvas.scale(far, far)
            drawCircle(glow, 1f, Offset.Zero)
            drawContext.canvas.restore()
            drawCircle(light.crest, wide * 0.82f, Offset.Zero)
        }
    }
}
