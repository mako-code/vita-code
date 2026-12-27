package dev.mako.vita.code.ui.play

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.collection.MutableLongObjectMap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.ui.strand.lightOf
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveColors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

internal const val Pi = 3.1415927f

internal fun clamp(value: Float, least: Float = 0f, most: Float = 1f): Float = min(most, max(least, value))
internal fun mix(from: Float, to: Float, share: Float): Float = from + (to - from) * share
internal fun part(value: Float): Float = value - floor(value)
internal fun bell(value: Float): Float = exp(-value * value)
internal fun pow(base: Float, power: Float): Float = Math.pow(max(base, 0f).toDouble(), power.toDouble()).toFloat()
internal fun smooth(value: Float, from: Float = 0f, to: Float = 1f): Float = clamp((value - from) / (to - from)).let { it * it * (3f - 2f * it) }
internal fun pick(which: Boolean, one: Float, other: Float): Float = if (which) one else other
internal fun pick(which: Boolean, one: Int, other: Int): Int = if (which) one else other

/** Always the same number between 0 and 1 for the same [seed]. */
internal fun hash(seed: Float): Float = (Math.sin(seed * 127.1 + 11.7) * 43758.547).let { (it - Math.floor(it)).toFloat() }
internal fun hash(seed: Int): Float = hash(seed.toFloat())

/** Mixes two colors without their alpha, which the pen adds. */
internal fun tint(from: Int, to: Int, share: Float): Int {
    val much = clamp(share)
    fun one(shift: Int): Int = (from shr shift and 255).let { it + ((to shr shift and 255) - it) * much + 0.5f }.toInt() shl shift
    return one(16) or one(8) or one(0)
}

/** The shades a pet is drawn in, by what they are for. No pet has a color of its own, so all of them follow the wave and the look of the app. */
@Immutable
class Shades(colors: VitaColors, wave: WaveColors) {
    internal val dark = if (colors.dark) 1f else 0f
    private val light = lightOf(wave, colors.dark)
    private val start = wave.at(0f)

    internal val w0 = (if (colors.dark) start else lerp(start, Color.Black, 0.12f)).rgb
    internal val w1 = (if (colors.dark) wave.at(0.5f) else lerp(wave.at(0.5f), start, 0.45f)).rgb
    internal val w2 = (if (colors.dark) wave.at(1f) else lerp(wave.at(1f), start, 0.35f)).rgb
    internal val crest = (if (colors.dark) wave.light else lerp(wave.light, wave.at(0.5f), 0.3f)).rgb
    internal val glint = (if (colors.dark) light.crest else colors.ink).rgb
    internal val call = (if (colors.dark) wave.waiting else lerp(wave.waiting, Color(0xFF0B4F8A), 0.45f)).rgb
    internal val deep = lerp(start, Color.Black, 0.55f).rgb

    internal val ground = colors.ground.rgb
    internal val sheet = colors.sheet.rgb
    internal val ink = colors.ink.rgb
    internal val faint = colors.faint.rgb
    internal val rose = colors.rose.rgb

    /** Fur, paper, tin and stone, from light to dark: the grays of the look, so that they are warm or cold with it. */
    internal val snow = gray(colors, 0.02f, 0.10f)
    internal val furHi = gray(colors, 0.05f, 0.17f)
    internal val fur = gray(colors, 0.17f, 0.32f)
    internal val furLo = gray(colors, 0.41f, 0.52f)
    internal val rim = gray(colors, 0.55f, 0.70f)
    internal val furDeep = gray(colors, 0.64f, 0.70f)
    internal val coal = gray(colors, 0.76f, 0.82f)
    internal val pupil = lerp(Color.Black, if (colors.dark) colors.ground else colors.ink, 0.9f).rgb

    private fun gray(colors: VitaColors, dark: Float, light: Float): Int = (if (colors.dark) lerp(colors.ink, colors.ground, dark) else lerp(colors.ground, colors.ink, light)).rgb
}

private val Color.rgb: Int get() = toArgb() and 0xFFFFFF

/** One pet, or anything else that is drawn on the edge. [behind] is hidden by the bar where it lies below the edge, [before] is not. */
internal interface Drawing {
    fun Pen.behind(m: Mood)
    fun Pen.before(m: Mood) = Unit
}

/** Keeps the shaders of colors that were used, at five bits a color, so that one which changes makes few of them. */
private class Shaders(private val make: (Int, Int) -> Shader) {
    private val kept = MutableLongObjectMap<Shader>()

    fun of(one: Int, other: Int): Shader {
        val key = (one and Coarse).toLong() shl 32 or (other and Coarse).toLong()
        kept[key]?.let { return it }
        if (kept.size >= Most) kept.clear()
        return make(one, other).also { kept[key] = it }
    }

    private companion object {
        const val Coarse = 0xF8F8F8
        const val Most = 256
    }
}

private const val Full = 0xFF shl 24

/**
 * The few things a pet is drawn with, in dp from its seat on the edge, up is negative. Everything it needs is made
 * once: a frame allocates nothing, however many shapes it has.
 */
class Pen {
    private lateinit var canvas: Canvas
    private lateinit var shades: Shades
    private val path = Path()
    private val matrix = Matrix()

    /** For [shade]: the way back, and the path as it is seen from there. */
    private val back = Matrix()
    private val there = Path()
    private val flat = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shaded = Paint(Paint.ANTI_ALIAS_FLAG)
    private val drawn = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }

    private var hairline = 0f
    private val lines = Shaders { one, other -> LinearGradient(0f, 0f, 1f, 0f, one or Full, other or Full, Shader.TileMode.CLAMP) }
    private val balls = Shaders { one, other -> RadialGradient(0f, 0f, 1f, one or Full, other or Full, Shader.TileMode.CLAMP) }
    private val fades = Shaders { one, _ -> LinearGradient(0f, 0f, 1f, 0f, one or Full, one, Shader.TileMode.CLAMP) }
    private val ridges = Shaders { one, _ -> LinearGradient(0f, 0f, 1f, 0f, intArrayOf(one, one or Full, one), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP) }
    private val glows = Shaders { one, _ -> RadialGradient(0f, 0f, 1f, intArrayOf(one or Full, one or (71 shl 24), one), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP) }
    private val waters = Shaders { one, other -> LinearGradient(0f, 0f, 1f, 0f, intArrayOf(one, one or Full, other or Full, other), floatArrayOf(0f, 0.3f, 0.7f, 1f), Shader.TileMode.CLAMP) }

    internal val dark get() = shades.dark
    internal val w0 get() = shades.w0
    internal val w1 get() = shades.w1
    internal val w2 get() = shades.w2
    internal val crest get() = shades.crest
    internal val glint get() = shades.glint
    internal val call get() = shades.call
    internal val deep get() = shades.deep
    internal val ground get() = shades.ground
    internal val sheet get() = shades.sheet
    internal val ink get() = shades.ink
    internal val faint get() = shades.faint
    internal val rose get() = shades.rose
    internal val snow get() = shades.snow
    internal val furHi get() = shades.furHi
    internal val fur get() = shades.fur
    internal val furLo get() = shades.furLo
    internal val rim get() = shades.rim
    internal val furDeep get() = shades.furDeep
    internal val coal get() = shades.coal
    internal val pupil get() = shades.pupil

    /** How far each of the three later forms has come, from 0 to 1. Between two of them a pet is just growing. */
    internal var first = 0f
        private set
    internal var second = 0f
        private set
    internal var third = 0f
        private set

    /** What the pet wears, for the places in `Wear.kt`. */
    internal val worn = Worn()

    /** Draws with the seat at [x] and [y] in pixels. [face] is -1 for a pet that looks the other way, [form] its form from 0 to 3. */
    internal inline fun at(canvas: Canvas, shades: Shades, x: Float, y: Float, scale: Float, face: Float = 1f, look: Look = Look.Young, form: Float = look.stage.toFloat(), draw: Pen.() -> Unit) {
        this.canvas = canvas
        this.shades = shades
        hairline = 0.74f / scale
        first = clamp(form)
        second = clamp(form - 1f)
        third = clamp(form - 2f)
        worn.takes(look)
        val before = canvas.save()
        canvas.translate(x, y)
        canvas.scale(scale * face, scale)
        draw()
        canvas.restoreToCount(before)
    }

    fun begin() = path.rewind()
    fun move(x: Float, y: Float) = path.moveTo(x, y)
    fun to(x: Float, y: Float) = path.lineTo(x, y)
    fun quad(a: Float, b: Float, x: Float, y: Float) = path.quadTo(a, b, x, y)
    fun curve(a: Float, b: Float, c: Float, d: Float, x: Float, y: Float) = path.cubicTo(a, b, c, d, x, y)
    fun close() = path.close()
    fun oval(x: Float, y: Float, a: Float, b: Float) = path.addOval(x - a, y - b, x + a, y + b, Path.Direction.CW)
    fun box(x: Float, y: Float, wide: Float, high: Float, corner: Float) = path.addRoundRect(x, y, x + wide, y + high, corner, corner, Path.Direction.CW)

    private fun Paint.color(color: Int, alpha: Float) { this.color = color and 0xFFFFFF or ((clamp(alpha) * 255f + 0.5f).toInt() shl 24) }

    fun fill(color: Int, alpha: Float = 1f) {
        flat.color(color, alpha)
        canvas.drawPath(path, flat)
    }

    fun stroke(color: Int, wide: Float, alpha: Float = 1f) {
        drawn.shader = null
        drawn.strokeWidth = max(hairline, wide)
        drawn.color(color, alpha)
        canvas.drawPath(path, drawn)
    }

    /**
     * Fills or strokes the path with a [shader] that is one long and lies at the origin. The system makes one that is
     * moved anew, so the canvas goes where [matrix] says and the path comes back from there. It never stretches, for a
     * line would not be as wide everywhere.
     */
    private fun shade(paint: Paint, shader: Shader, alpha: Float) {
        if (!matrix.invert(back)) return
        path.transform(back, there)
        paint.shader = shader
        paint.color(0, alpha)
        canvas.save()
        canvas.concat(matrix)
        canvas.drawPath(there, paint)
        canvas.restore()
    }

    private fun line(shader: Shader, long: Float, wide: Float, alpha: Float) {
        drawn.strokeWidth = max(hairline, wide) / abs(long)
        shade(drawn, shader, alpha)
    }

    private fun along(from: Float, to: Float) {
        matrix.setScale(to - from, to - from)
        matrix.postTranslate(from, 0f)
    }

    /** From [one] at the height [from] to [other] at [to]. */
    fun down(one: Int, other: Int, from: Float, to: Float, alpha: Float = 1f) {
        along(from, to)
        matrix.postRotate(90f)
        shade(shaded, lines.of(one, other), alpha)
    }

    fun across(one: Int, other: Int, from: Float, to: Float, alpha: Float = 1f) {
        along(from, to)
        shade(shaded, lines.of(one, other), alpha)
    }

    fun ball(one: Int, other: Int, x: Float, y: Float, radius: Float, alpha: Float = 1f) {
        matrix.setScale(radius, radius)
        matrix.postTranslate(x, y)
        shade(shaded, balls.of(one, other), alpha)
    }

    /** A line that is gone at [to]. */
    fun fade(color: Int, from: Float, to: Float, wide: Float, alpha: Float = 1f) {
        along(from, to)
        line(fades.of(color, 0), to - from, wide, alpha)
    }

    /** A line that is brightest at [middle] and gone [half] of it to each side. */
    fun crest(color: Int, middle: Float, half: Float, wide: Float, alpha: Float) {
        along(middle - half, middle + half)
        line(ridges.of(color, 0), half * 2f, wide, alpha)
    }

    /** A surface that is gone at [to]. */
    fun beam(color: Int, from: Float, to: Float, alpha: Float = 1f) {
        along(from, to)
        shade(shaded, fades.of(color, 0), alpha)
    }

    fun glow(x: Float, y: Float, radius: Float, color: Int, alpha: Float = 1f) {
        shaded.shader = glows.of(color, 0)
        shaded.color(0, alpha)
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(radius, radius)
        canvas.drawCircle(0f, 0f, 1f, shaded)
        canvas.restore()
    }

    fun dot(x: Float, y: Float, radius: Float, color: Int, alpha: Float = 1f) {
        if (radius <= 0f || alpha <= 0f) return
        flat.color(color, alpha)
        canvas.drawCircle(x, y, radius, flat)
    }

    fun pill(x: Float, y: Float, wide: Float, high: Float, color: Int, alpha: Float = 1f, turn: Float = 0f) {
        flat.color(color, alpha)
        val corner = min(wide, high) / 2f
        if (turn != 0f) {
            canvas.save()
            canvas.rotate(turn * Degrees, x, y)
        }
        canvas.drawRoundRect(x - wide / 2f, y - high / 2f, x + wide / 2f, y + high / 2f, corner, corner, flat)
        if (turn != 0f) canvas.restore()
    }

    fun line(x: Float, y: Float, u: Float, v: Float, color: Int, wide: Float, alpha: Float = 1f) {
        drawn.shader = null
        drawn.strokeWidth = max(hairline, wide)
        drawn.color(color, alpha)
        canvas.drawLine(x, y, u, v, drawn)
    }

    fun save() { canvas.save() }
    fun restore() = canvas.restore()
    fun shift(x: Float, y: Float) = canvas.translate(x, y)
    fun turn(angle: Float) = canvas.rotate(angle * Degrees)
    fun grow(x: Float, y: Float) = canvas.scale(x, y)
    fun clip() { canvas.clipPath(path) }

    /** Nothing below this height. */
    fun above(y: Float) { canvas.clipRect(-200f, y - 200f, 200f, y) }

    /** One eye. It blinks, shuts, and is an arc when something is done. */
    internal fun eye(m: Mood, x: Float, y: Float, wide: Float, high: Float, color: Int, side: Float = 0f) {
        val at = x + clamp(m.gx, -1.25f, 1.25f) * wide * 0.28f
        val on = y + clamp(m.gy, -1f, 1f) * wide * 0.24f
        val smile = smooth(max(m.glad, m.comfort * 0.9f), 0.3f, 0.76f)
        val doze = smooth(m.sleep, 0.35f, 0.76f) * (1f - smile)
        val arc = max(smile, doze)
        if (arc < 1f) {
            val open = high * (1f + 0.14f * m.ask - 0.22f * m.worry - 0.18f * m.work - 0.45f * m.poke) * m.lid * (1f - arc)
            pill(at, on, wide * (1f + 0.12f * m.ask), max(wide * 0.28f, open), color, 1f - arc, side * m.worry * 0.38f)
            if (color == pupil && open > wide) dot(at - wide * 0.15f, on - open * 0.21f, wide * 0.14f, snow, 0.8f * smooth(open / wide, 1f, 1.5f))
        }
        if (arc > 0f) {
            val extent = wide * (0.55f + 0.24f * arc)
            val end = on + high * smile * 0.16f
            begin(); move(at - extent, end); quad(at, on + high * (0.42f * doze - 0.62f * smile), at + extent, end)
            stroke(color, wide * (0.38f + 0.08f * smile), arc)
        }
    }

    internal fun eyes(m: Mood, x: Float, y: Float, gap: Float, wide: Float, high: Float, color: Int) {
        eye(m, x - gap, y, wide, high, color, -1f)
        eye(m, x + gap, y, wide, high, color, 1f)
    }

    /** The edge as water: a line of light with ripples, and rings on it when something breaks it. */
    internal fun water(m: Mood, x: Float, half: Float, alpha: Float) {
        val long = half + 13f
        begin()
        for (i in 0..40) {
            val d = (i / 20f - 1f) * long
            val ring = if (m.st < 0.9f) 2f * exp(-m.st * 4f) * sin(abs(d) * 0.5f - m.st * 22f) * bell((abs(d) - m.st * 50f) / 16f) else 0f
            val y = 0.4f + 0.55f * sin(d * 0.33f - m.t * 2.6f) * bell(d / (half + 4f)) + ring
            if (i == 0) move(x + d, y) else to(x + d, y)
        }
        along(x - long, x + long)
        line(waters.of(w1, w2), long * 2f, 1.3f, alpha)
    }

    private val knots = FloatArray(32)
    private var tied = 0

    /** A closed line without corners through the [knot]s that are given between `loop(0f)` and `loop(1f)`. */
    fun loop(end: Float) {
        if (end < 0.5f) { tied = 0; return }
        begin()
        move(knots[0], knots[1])
        fun x(i: Int) = knots[(i + tied) % tied * 2]
        fun y(i: Int) = knots[(i + tied) % tied * 2 + 1]
        for (i in 0 until tied) curve(
            x(i) + (x(i + 1) - x(i - 1)) / 6f, y(i) + (y(i + 1) - y(i - 1)) / 6f,
            x(i + 1) - (x(i + 2) - x(i)) / 6f, y(i + 1) - (y(i + 2) - y(i)) / 6f, x(i + 1), y(i + 1),
        )
        close()
    }

    fun knot(x: Float, y: Float) {
        knots[tied * 2] = x
        knots[tied * 2 + 1] = y
        tied++
    }

    /** Where [trace] has come to. */
    internal var px = 0f
        private set
    internal var py = 0f
        private set

    private fun add(share: Float, x: Float, y: Float) {
        px += share * x
        py += share * y
    }

    /** The place on the body of Lume at [along], from its head to its end. Its shape is that of what goes on, mixed by how much of each there is. */
    internal fun trace(m: Mood, along: Float, rest: Float, all: Float) {
        val s = clamp(along)
        val t = m.t
        px = 0f
        py = 0f
        if (rest > 0.003f) add(rest, -13f + 29f * s, -13.5f - 5.5f * cos(s * 6.8f - t * 1.7f) * (1f - 0.25f * s) - 3f * (1f - s))
        if (m.listen > 0.003f) {
            val a = s * Pi * 1.08f
            add(clamp(m.listen) / all, -15f + 13.5f * (1f - cos(a)) + 0.6f * sin(t * 2f), -5.5f - 12.5f * sin(a * 0.96f + 0.02f) + s * 1.5f + 0.7f * sin(t * 3.3f - s * 5f))
        }
        if (m.work > 0.003f) {
            val a = -m.phase * 2.7f - 1.2f + s * Pi * (1.45f + 0.38f * m.effort)
            val r = 10.5f + 1.3f * sin(s * 9f - m.phase * 4f) * m.effort
            add(clamp(m.work) / all, r * cos(a) * 1.06f, -14.5f + r * sin(a))
        }
        if (m.ask > 0.003f) add(clamp(m.ask) / all, through(AskX, s) + 0.7f * sin(t * 2.4f + s * 2f), through(AskY, s) + 1.1f * sin(t * 2.4f))
        if (m.glad > 0.003f) {
            val turned = smooth((s - 0.52f) / 0.28f)
            val long = s / 0.66f
            val short = (s - 0.66f) / 0.34f
            add(clamp(m.glad) / all, mix(13f - 15.5f * long, -2.5f - 10f * short, turned), mix(-28f + 22.5f * long, -5.5f - 9f * short, turned) + 0.8f * sin(t * 5f))
        }
        if (m.worry > 0.003f) add(clamp(m.worry) / all, -10f + 21f * s + 0.5f * sin(t * 31f), -5.5f - 2.3f * sin(s * 13f - t * 2f) * (1f - 0.5f * s) + 0.35f * sin(t * 37f + s * 9f))
        if (m.sleep > 0.003f) add(clamp(m.sleep) / all, -14f + 30f * s, -3.3f + 2.3f * s - 0.35f * sin(t * 1.3f) * (1f - s))
        if (m.poke > 0.003f) add(clamp(m.poke) / all, -13f + 29f * s + 2.5f * sin(m.st * 26f - s * 7f), -15f - 5f * sin(s * 11f - m.st * 30f))
        // Each bend travels down the ribbon. The fin, stripes and the eyes use this same path.
        val coil = m[Part.Spiral]
        val spring = m[Part.CoilUp]
        val loop = m[Part.LoopTail]
        val knot = m[Part.BowTie]
        if (coil > 0f) {
            val a = 0.36f + s * 3.4f * Pi + 0.16f * sin(t * 5f)
            val r = 1.3f + 12.6f * s
            px = mix(px, cos(a) * r, coil); py = mix(py, -14f - sin(a) * r, coil)
        }
        if (spring > 0f) {
            px = mix(px, 11f * sin(6f * Pi * s), spring)
            py = mix(py, -23.6f + 19f * s - (2f + 1.65f * sin(t * 10f)) * sin(3f * Pi * s), spring)
        }
        if (loop > 0f) {
            val a = Pi * (0.88f + 1.94f * s)
            px = mix(px, 12.5f * cos(a), loop); py = mix(py, -14f + 10f * sin(a), loop)
        }
        if (knot > 0f) {
            val a = 2f * Pi * s
            px = mix(px, 15.6f * sin(a), knot); py = mix(py, -14.8f - 9.8f * sin(2f * a), knot)
        }
        if (m.comfort > 0f || m.release > 0f) {
            py += m.comfort * (3.4f + 3f * sin(8f * s + m.t * 4f)) - 3f * m.release * (1f - s)
            px += 2.4f * sin(7f * s + m.t * 6f) * m.comfort
        }
        val g = m.go
        if (g > 0f) {
            // It swims as an eel does, a wave running down its body. To turn it rears up and over.
            val turn = clamp(m.heading, -1f, 1f)
            val at = -17f + 35f * s
            px = mix(px, turn * at, g)
            py = mix(py, -13f + 0.62f * at * kotlin.math.sqrt(1f - turn * turn) + (2.2f + 3.4f * s) * (0.7f + 0.3f * m.fast) * sin(s * 6.6f - m.step * 2f * Pi), g)
        }
    }

    private fun through(points: FloatArray, s: Float): Float {
        val at = s * (points.size - 1)
        val i = min(points.size - 2, at.toInt())
        val f = at - i
        val a = points[max(0, i - 1)]
        val b = points[i]
        val c = points[i + 1]
        val d = points[min(points.size - 1, i + 2)]
        return 0.5f * (2f * b + (c - a) * f + (2f * a - 5f * b + 4f * c - d) * f * f + (3f * b - a - 3f * c + d) * f * f * f)
    }

    private companion object {
        const val Degrees = 57.29578f

        /** A question mark without its point. */
        val AskX = floatArrayOf(-8.5f, -5f, 2f, 8.2f, 7.6f, 2.5f, 0.4f, 0.2f)
        val AskY = floatArrayOf(-26f, -32.5f, -34f, -29.5f, -23f, -18.5f, -14f, -10.5f)
    }
}
