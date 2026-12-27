package dev.mako.vita.code.ui.strand

import androidx.compose.ui.graphics.Color
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/** Where a spark is while there is none. One that sets out begins before the phone, so it does not flash up there. */
internal const val NoSpark = -1f

/** Where a line between phone and computer stands, on its way from what it was a moment ago. */
class LinkPose {
    /** How far the line has come from the phone to the computer, from 0 to 1. */
    var reach = 0f

    /** From 0, held up between both, to 1, fallen to the floor. */
    var fall = 0f

    /** How far the strands stand apart: 0 is a bare line, 1 a live one. */
    var live = 0f

    /** From 0 to 1, seen or not. */
    var shown = 1f

    /** Radians the strands have turned, and where the spark is on its way, from 0 to 1. Both only grow, but for a spark that sets out anew. */
    var turn = 0f
    var spark = NoSpark

    /** Edges of both devices, the height the line leaves them at and the floor, in pixels. */
    var from = 0f
    var to = 0f
    var level = 0f
    var floor = 0f

    var near = Color.White
    var far = Color.White
    var down = Color.White
}

/**
 * How many seconds a spark takes from the phone to the computer, for a real delay of [ms] there and back. The
 * eye can't tell 4 ms from 18, so it is stretched: each tenfold delay adds the same again.
 */
fun crossing(ms: Int): Float = 0.55f + 0.85f * (ln(1f + ms.coerceAtLeast(0) / 4f) / ln(10f))

/** The live line between phone and computer. A broken one has let go of the computer and lies on the floor. */
class LinkForm(private val pose: LinkPose) : StrandForm() {
    override fun strands(family: Int) = Count

    override fun lay(line: StrandLine, family: Int, strand: Int, stage: StrandStage) {
        val points = line.points
        val dp = stage.dp
        val m = strand / (Count - 1f)
        val edge = strand == 0 || strand == Count - 1
        val length = pose.to - pose.from
        val up = 1f - pose.fall
        val drop = pose.floor - pose.level
        for (i in 0 until points) {
            val u = i / (points - 1f)
            val at = u * pose.reach
            val held = sin(at * PI.toFloat()).coerceAtLeast(0f).pow(0.8f)
            // A line that has not arrived tapers off at its loose end.
            val loose = if (pose.reach >= 0.999f) 1f else 1f - u.pow(3f) * (1f - smooth((pose.reach - 0.9f) / 0.1f))
            val open = pose.live * up * held * loose * min(stage.height * 0.19f, 44f * dp)
            val swing = sin(at * PI.toFloat() * 2.1f - pose.turn)
            val hang = 0.08f * sin(at * PI.toFloat()) * (1f - pose.live) * up
            val high = pose.level - open * swing * (1f - 2f * m) * 0.95f + hang * drop
            // Fallen, it drops from the phone, lies in loose curls and ends short of the computer.
            val along = smooth(u / 0.24f)
            val curl = (5.5f * dp * sin(u * 15f + m * 1.1f) + 3.4f * dp * sin(u * 31f + m * 2f)) * along * (0.35f + 0.65f * (1f - u))
            val low = pose.level + (drop - 2f * dp - abs(curl) * (0.4f + 0.6f * m)) * along
            val lying = pose.from + length * (0.04f * along + 0.74f * u.pow(1.2f)) + 2f * dp * sin(u * 9f + m * 3f) * along
            line.x[i] = pose.from + length * at + (lying - pose.from - length * at) * pose.fall
            line.y[i] = high + (low - high) * pose.fall
            line.near[i] = (swing * (1f - 2f * m)) * up + 0.2f * pose.fall
            line.flash[i] = if (pose.spark == NoSpark) 0f else 0.8f * pose.live * up * bell((at - pose.spark) / 0.075f)
            line.veil[i] = pose.shown * (if (pose.reach < 0.999f) 1f - smooth((u - 0.8f) / 0.2f) * (1f - smooth((pose.reach - 0.94f) / 0.06f)) * up else 1f)
            val over = smooth((at - 0.22f) / 0.56f)
            // Light leaves one device and arrives at the other.
            val white = (bell(at / 0.13f) + bell((at - 1f) / 0.13f)).coerceAtMost(1f) * 0.75f * up
            fun of(a: Float, b: Float, c: Float, w: Float) = (a + (b - a) * over).let { it + (w - it) * white }.let { it + (c - it) * pose.fall }
            line.red[i] = of(pose.near.red, pose.far.red, pose.down.red, stage.crest.red)
            line.green[i] = of(pose.near.green, pose.far.green, pose.down.green, stage.crest.green)
            line.blue[i] = of(pose.near.blue, pose.far.blue, pose.down.blue, stage.crest.blue)
        }
        val bare = 1f - max(pose.live, 0f) * up
        // Strands that lie on one another would add up to a single glaring line.
        val fine = (if (strand % 4 == 0) 0.5f else 0.3f) * (1f - 0.8f * bare)
        line.reach = if (edge) 1.4f * dp else max(1.1f, 0.62f * dp)
        line.alpha = if (edge) 0.92f - (if (strand == 0) 0f else 0.55f * bare) else fine
        if (edge) {
            line.white = 0.18f * up
            line.glowReach = 8f * dp
            line.glow = 0.17f * (if (stage.dark) 1f else 0.5f) * (1f - 0.6f * bare)
            line.coreReach = 0.7f * dp
            line.core = 0.6f * (1f - 0.75f * bare)
            line.coreWhite = 1f
        }
    }

    private fun min(a: Float, b: Float) = if (a < b) a else b

    companion object {
        const val Count = 17
    }
}
