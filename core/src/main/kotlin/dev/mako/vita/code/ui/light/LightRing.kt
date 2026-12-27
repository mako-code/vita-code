package dev.mako.vita.code.ui.light

import android.graphics.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.Dp
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.strand.flows
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.strand.rememberFlow
import dev.mako.vita.code.ui.strand.toward
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveLook
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** What goes on in the thing that a light runs round. */
enum class RingMood(internal val rounds: Float, internal val strength: Float) {
    /** It is the place to look at. */
    Calm(0.11f, 1f),

    /** Something is on its way. */
    Works(0.7f, 1f),

    /** That was not it. The light turns red for a moment. */
    Wrong(0.11f, 1f),

    /** It did not work out, and the words say why. */
    Rests(0.05f, 0.4f),
}

/**
 * The light of the wave round one thing. It begins at the lower edge, where the hand is, and closes at the top. Then one
 * brighter place goes round it for as long as it is seen.
 */
@Stable
class LightRing {
    private val strips = Strips(2, Columns, Across.size)
    private val ink = Dye()
    private val dyes = FloatArray(WavePose.Dyes)
    private var look: WaveLook? = null

    /** Seconds since it set out, and how much of it was there before. */
    private var since = 0f
    private var before = 0f
    private var drift = 0f
    private var strong = 1f
    private var red = 0f
    var mood by mutableStateOf(RingMood.Calm)

    fun wear(next: WaveLook) {
        if (next == look) return
        look = next
        WavePose.dye(next.colors, dyes)
    }

    /** It runs round once more. What is there already stays, and only its bright head goes along it, unless it begins [anew]. */
    fun run(anew: Boolean) {
        before = if (anew) 0f else 1f
        since = 0f
        if (anew) drift = 0f
    }

    fun go(seconds: Float) {
        since += seconds
        drift += seconds * mood.rounds
        strong = strong.toward(mood.strength, 5f, seconds)
        red = red.toward(if (mood == RingMood.Wrong) 1f else 0f, if (mood == RingMood.Wrong) 18f else 3f, seconds)
    }

    /** Where it comes to rest, for people who turned animations off. */
    fun land() {
        since = Takes
        strong = mood.strength
        red = if (mood == RingMood.Wrong) 1f else 0f
    }

    fun draw(canvas: Canvas, at: RoundRect, strength: Float, dp: Float, colors: VitaColors) {
        if (strength <= 0.003f || at.width < 1f || at.height < 1f) return
        val way = ease(since / Takes)
        val corner = at.topLeftCornerRadius.x.coerceAtLeast(1f).coerceAtMost(minOf(at.width, at.height) / 2)
        val foot = at.width / 2 - corner
        val side = at.height - 2 * corner
        val arc = corner * PI.toFloat() / 2
        val whole = 2 * (foot + arc) + side
        val middleX = (at.left + at.right) / 2
        val middleY = (at.top + at.bottom) / 2
        strips.begin()
        for (turn in 0..1) for (i in 0 until Columns) {
            val s = i / (Columns - 1f)
            var left = s * whole
            // From the middle of the foot to the middle of the head, x and y from the center.
            var x: Float; var y: Float; var nx: Float; var ny: Float
            if (left <= foot) { x = left; y = at.height / 2; nx = 0f; ny = 1f }
            else {
                left -= foot
                if (left < arc) { val a = left / corner; nx = sin(a); ny = cos(a); x = foot + nx * corner; y = side / 2 + ny * corner }
                else {
                    left -= arc
                    if (left <= side) { x = at.width / 2; y = side / 2 - left; nx = 1f; ny = 0f }
                    else {
                        left -= side
                        if (left < arc) { val a = left / corner; nx = cos(a); ny = -sin(a); x = foot + nx * corner; y = -side / 2 + ny * corner }
                        else { left -= arc; x = foot - left; y = -at.height / 2; nx = 0f; ny = -1f }
                    }
                }
            }
            if (turn == 1) { x = -x; nx = -nx }
            val behind = way * 1.1f - s
            val head = if (behind < 0f) hill(behind / 0.02f) else hill(behind / 0.16f)
            val along = if (turn == 0) 0.5f + s / 2 else 0.5f - s / 2
            val sun = ((along - drift) % 1f + 1f) % 1f
            val calm = 0.5f + 0.4f * hill((sun - 0.5f) / 0.2f)
            val lit = maxOf(soft(behind / 0.08f + 0.2f), before) * calm + head * 0.7f * (1f - soft((way - 0.85f) / 0.15f))
            ink.toward(dyes, 0.5f - 0.5f * cos(along * 2f * PI.toFloat()), 1f)
            val white = (0.25f * calm + 0.5f * head * (1f - way)).coerceAtMost(1f)
            ink.red = mix(ink.red, dyes[WavePose.Light], white)
            ink.green = mix(ink.green, dyes[WavePose.Light + 1], white)
            ink.blue = mix(ink.blue, dyes[WavePose.Light + 2], white)
            if (red > 0f) ink.toward(colors.rose, red)
            for (row in Across.indices) strips.put(middleX + x + nx * Across[row] * dp, middleY + y + ny * Across[row] * dp, ink.red, ink.green, ink.blue, lit * strength * strong * Lights[row])
        }
        strips.draw(canvas, colors.dark)
    }

    private companion object {
        const val Columns = 180

        /** Seconds. */
        const val Takes = 0.95f
        val Across = floatArrayOf(-0.4f, 0.3f, 1.4f, 2.4f, 5f, 12f, 30f)
        val Lights = floatArrayOf(0f, 1f, 1f, 0.34f, 0.18f, 0.07f, 0f)
    }
}

/** One light for its place in the tree, in the colors of the wave. */
@Composable
fun rememberLightRing(): LightRing {
    val look = Vita.wave
    return remember { LightRing() }.also { ring -> remember(look) { ring.wear(look) } }
}

fun DrawScope.drawRing(ring: LightRing, at: RoundRect, strength: Float, colors: VitaColors) = drawIntoCanvas { ring.draw(it.nativeCanvas, at, strength, density, colors) }

/** The light round this alone, in corners of [round]. */
@Composable
internal fun Modifier.ringed(round: Dp, mood: RingMood): Modifier {
    val colors = Vita.colors
    val ring = rememberLightRing()
    remember(mood) { ring.mood = mood }
    val below = LocalBelow.current
    val flow = rememberFlow { below?.stay(); ring.go(it); true }
    return flows(flow).drawWithContent {
        drawContent()
        flow.follow()
        if (flow.still) ring.land()
        drawRing(ring, RoundRect(Rect(0f, 0f, size.width, size.height), round.toPx(), round.toPx()), 1f, colors)
    }
}
