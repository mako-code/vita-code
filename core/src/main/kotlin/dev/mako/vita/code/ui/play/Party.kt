package dev.mako.vita.code.ui.play

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What deserves to be celebrated. Everything else is work. */
enum class Moment {
    /** A pull request was merged, or the very first task is done: paper. */
    Merged,

    /** The checks of a pull request pass after they had failed: points of light. */
    Green,

    /** A long run has ended well: a light that runs round the box. */
    Long,

    /** Nothing is open any more: a swell goes through the edge. */
    Clear,
}

/** How long one takes, in seconds. */
const val PartyLasts = 1.7f

/**
 * One celebration, each moment of it worked out from its time alone, so nothing is kept and it can stop anywhere. It is
 * drawn in the free place above the edge, [high] dp of it, and what falls goes behind the bar. The left end of the bar
 * is at 0 and [wide] is its right one. [tall] is its height. In [full] there is more of everything.
 */
internal class Party(val moment: Moment, val full: Boolean) {
    fun Pen.behind(t: Float, wide: Float, high: Float) = when (moment) {
        Moment.Merged -> paper(t, if (full) 58 else 14, wide - 40f, min(high, if (full) 104f else 58f))
        Moment.Green -> if (full) motes(t, 96, wide - 44f, 4f, min(high, 96f), -Pi / 2f, 2f, 0f) else Unit
        Moment.Long -> if (full && high >= RibbonNeeds) ribbon(t, wide) else Unit
        Moment.Clear -> Unit
    }

    fun Pen.before(t: Float, wide: Float, tall: Float, high: Float) = when (moment) {
        Moment.Merged -> Unit
        Moment.Green -> motes(t, 44, wide - 28f, tall - 28f, 66f, 0f, 2f * Pi, 21f)
        Moment.Long -> streak(t, wide, tall)
        Moment.Clear -> swell(t, wide, min(high - 4f, if (full) 17f else 5f))
    }

    private fun Pen.paper(t: Float, many: Int, from: Float, high: Float) {
        for (i in 0 until many) {
            val a = hash(i * 3 + 1)
            val b = hash(i * 3 + 2)
            val c = hash(i * 3 + 3)
            val q = t - 0.05f * c
            if (q < 0f) continue
            val slows = 2.7f + 1.3f * b
            val gone = (1f - exp(-slows * q)) / slows
            val angle = -2.05f + (a - 0.5f) * 1.35f
            // What does not go high floats down more slowly, so that both last as long.
            val throwing = (high * 5.2f + 30f) * (0.5f + 0.5f * b)
            val falls = (170f + 90f * c) * (0.45f + 0.55f * min(1f, high / 104f))
            val x = from + cos(angle) * throwing * gone + 9f * sin(q * (5f + 4f * a) + i) * clamp(q * 2f)
            val y = 10f + sin(angle) * throwing * gone + falls * (q - gone)
            val alpha = 1f - smooth(q, 1.25f, 1.6f)
            if (y > 14f || alpha <= 0f) continue
            val face = cos(q * (7f + 9f * a) + i)
            val base = when (i % 6) { 0, 4 -> w1; 1 -> w2; 2 -> crest; 3 -> w0; else -> tint(w2, crest, 0.5f) }
            save(); shift(x, y); turn(q * (3f + 5f * b) * (if (a > 0.5f) 1f else -1f) + i * 2f); grow(1f, abs(face) * 0.92f + 0.08f)
            begin(); box(-1.6f - 1.1f * c, -3f - 1.5f * a, 3.2f + 2.2f * c, 6f + 3f * a, 0.9f)
            fill(if (face > 0f) tint(base, snow, 0.18f * face) else tint(base, deep, 0.45f), alpha)
            restore()
        }
    }

    private fun Pen.motes(t: Float, many: Int, x0: Float, y0: Float, high: Float, way: Float, spread: Float, hole: Float) {
        for (i in 0 until many) {
            val a = hash(i * 5 + 1)
            val b = hash(i * 5 + 2)
            val c = hash(i * 5 + 3)
            val q = t - 0.08f * c
            val u = q / (0.7f + 0.8f * b)
            if (q <= 0f || u >= 1f) continue
            val slows = 3.6f + 2f * c
            val gone = (1f - exp(-slows * q)) / slows
            val angle = way + (a - 0.5f) * spread
            val far = high * 4.6f * (0.25f + 0.55f * b * b + 0.2f * c) * gone
            if (hole > 0f && far < hole) continue
            val color = tint(tint(w1, w2, a), crest, 0.35f + 0.5f * (1f - u) * b)
            val alpha = (1f - u) * (0.6f + 0.4f * sin(q * 20f + i))
            val r = (0.5f + 1.3f * c * c) * (1f - 0.4f * u)
            val x = x0 + cos(angle) * far + 5f * sin(q * 3f + i) * u
            val y = y0 + sin(angle) * far
            dot(x, y, r * 2.4f, color, alpha * 0.18f)
            dot(x, y, r, color, alpha)
        }
    }

    /** Along the outline from the middle of the right side over the upper edge to the left one. */
    private fun Pen.streak(t: Float, wide: Float, tall: Float) {
        val r = min(Round, tall / 2f)
        val side = tall / 2f - r
        val arc = r * Pi / 2f
        val whole = side * 2f + arc * 2f + wide - r * 2f
        val head = smooth(t, 0f, 1.15f) * (whole + Tail)
        val left = 1f - smooth(t, 1.1f, 1.55f)
        if (left <= 0f) return
        for (i in 0 until Pieces) {
            val a = head - Tail * (1f - i / Pieces.toFloat())
            val b = head - Tail * (1f - (i + 1) / Pieces.toFloat())
            if (b <= 0f || a >= whole) continue
            val u = i / Pieces.toFloat()
            val color = tint(tint(w0, w1, u), crest, smooth(u, 0.7f, 1f))
            line(rimX(max(a, 0f), wide, r, side, arc), rimY(max(a, 0f), wide, r, side, arc, tall), rimX(min(b, whole), wide, r, side, arc), rimY(min(b, whole), wide, r, side, arc, tall), color, 0.6f + 1.2f * u, u * u * left)
        }
        if (full) for (i in 0 until 40) {
            val at = hash(i + 3) * whole
            val u = (head - at) / 460f
            if (u < 0f || u > 1f) continue
            dot(rimX(at, wide, r, side, arc) + 8f * u * (hash(i) - 0.5f), rimY(at, wide, r, side, arc, tall) - 14f * u * (0.3f + hash(i + 8)), 0.5f + 0.8f * hash(i + 5), tint(w2, crest, 0.5f), (1f - u) * 0.8f * left)
        }
    }

    private fun rimX(s: Float, wide: Float, r: Float, side: Float, arc: Float): Float = when {
        s < side -> wide
        s < side + arc -> wide - r + r * cos((s - side) / r)
        s < side + arc + wide - 2f * r -> wide - r - (s - side - arc)
        else -> r - r * sin(min((s - side - arc - wide + 2f * r) / r, Pi / 2f))
    }

    private fun rimY(s: Float, wide: Float, r: Float, side: Float, arc: Float, tall: Float): Float = when {
        s < side -> tall / 2f - s
        s < side + arc -> r - r * sin((s - side) / r)
        s < side + arc + wide - 2f * r -> 0f
        else -> (s - side - arc - wide + 2f * r).let { over -> if (over < arc) r - r * cos(over / r) else r + over - arc }
    }

    /** A band of silk. It needs the air for itself, so without that only the light runs. */
    private fun Pen.ribbon(t: Float, wide: Float) {
        val alpha = 1f - smooth(t, 1.15f, 1.5f)
        if (alpha <= 0f) return
        val head = smooth(t, 0f, 1.15f) * 1.52f
        fun x(u: Float) = wide - 30f - (wide - 40f) * u
        fun y(u: Float) = -84f * sin(clamp(u) * Pi) * (1f - 0.25f * u) + (if (u > 1f) (u - 1f) * 220f else 0f) - 9f * sin(u * 15f - t * 4f) * sin(clamp(u) * Pi)
        for (i in 0 until 70) {
            val u = head - 0.4f * (1f - i / 70f)
            val v = head - 0.4f * (1f - (i + 1) / 70f)
            if (u < 0f || v > 1.06f) continue
            val one = cos(u * 21f - t * 3f)
            val other = cos(v * 21f - t * 3f)
            val a = 6.5f * smooth(i / 70f, 0f, 0.12f) * smooth(1f - i / 70f, 0f, 0.08f) * one
            val b = 6.5f * smooth((i + 1) / 70f, 0f, 0.12f) * smooth(1f - (i + 1) / 70f, 0f, 0.08f) * other
            begin(); move(x(u) - a * 0.35f, y(u) - a); to(x(v) - b * 0.35f, y(v) - b); to(x(v) + b * 0.35f, y(v) + b); to(x(u) + a * 0.35f, y(u) + a); close()
            val color = if (one > 0f) tint(w1, crest, 0.45f * one * one * one) else tint(w0, deep, 0.4f)
            fill(color, alpha); stroke(color, 0.5f, alpha)
        }
    }

    /** The edge itself rises and a wave goes through it from the right to the left. */
    private fun Pen.swell(t: Float, wide: Float, high: Float) {
        if (high <= 0f) return
        val middle = wide + 12f - t * (wide * 0.85f)
        val now = sin(clamp(t / 1.45f) * Pi)
        if (now < 0.01f) return
        for (pass in 0..1) {
            begin()
            for (i in 0..60) {
                val x = mix(Round, wide - Round, i / 60f)
                val y = -high * now * bell((x - middle) / 58f) * smooth(x, Round, 80f) * smooth(wide - Round - x, 0f, 50f)
                if (i == 0) move(x, if (pass == 0) 0.6f else y)
                if (i > 0 || pass == 0) to(x, y)
            }
            if (pass == 0) { to(wide - Round, 0.6f); close(); fill(sheet) } else crest(crest, middle, 120f, 1.5f, now)
        }
        if (full) for (i in 0 until 36) {
            val q = part(hash(i + 40) + t * 0.8f)
            val x = middle + (hash(i) - 0.35f) * 110f + q * 18f
            if (x < Round || x > wide - Round) continue
            dot(x, -high * now * bell((x - middle) / 58f) - q * min(high, 14f) * now - 1f, 0.5f + 0.8f * hash(i + 9), tint(w2, crest, 0.6f), now * (1f - q) * 0.9f)
        }
    }

    private companion object {
        const val Round = 30f
        const val Tail = 190f
        const val Pieces = 40
        const val RibbonNeeds = 108f
    }
}

/** What has settled on the edge in winter: [much] of it, from 0 to 1, for a bar as [wide] as this. */
internal fun Pen.snow(much: Float, wide: Float) {
    if (much <= 0.01f) return
    // It begins where the corners of the bar end, and is as thin as nothing there.
    fun high(x: Float) = (4.2f + 2.3f * sin(x * 0.045f + 1f) + 1.2f * sin(x * 0.13f) + 0.5f * sin(x * 0.31f)) * smooth(x, 27f, 60f) * smooth(wide - 27f - x, 0f, 33f) * much
    begin()
    move(27f, 0.3f)
    for (i in 0..90) mix(27f, wide - 27f, i / 90f).let { x -> to(x, 0.3f - high(x)) }
    close()
    down(snow, fur, -7f, 2f, min(1f, much * 2f))
}
