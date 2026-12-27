package dev.mako.vita.code.ui

import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import dev.mako.vita.code.ui.strand.LiveLight
import dev.mako.vita.code.ui.theme.VitaColors
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/** The most the flood covers of the box, which is right after the button has let go. */
private const val Flooded = 0.28f

/** What the light of polishing is made of, on a box of the color [ground]. */
internal class PolishColors(colors: VitaColors, light: LiveLight, val ground: Color) {
    val start = light.start
    val body = light.body
    val end = light.end
    val crest = light.crest
    val dark = colors.dark

    val glow = if (dark) 1f else PaperGlow

    /** The box under the strongest flood, on which every word still has to be read. */
    private val flooded = lerp(ground, body, Flooded)
    private val ink = colors.ink
    private fun readable(color: Color): Color = (0..20).map { lerp(color, ink, it / 20f) }.first { contrast(it, flooded) >= 4.6f || it == ink }

    /** The same light on the words. */
    val words = LiveLight(readable(start), readable(body), readable(end), readable(crest))

    /** The words between two passes. */
    val rest = readable(lerp(colors.muted, colors.ink, 0.12f))

    private companion object {
        fun contrast(a: Color, b: Color): Float = (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)
    }
}

/**
 * The light on the edge at one moment, as pure numbers: lengths in dp, times in seconds. While the button is held the
 * edge swells there. Let go, the light shoots round the box both ways, and then the button keeps sending pulses. At the
 * end it goes back the way it came.
 */
internal class EdgeMoment {
    /** From the button to the far side of the box. */
    private var half = 1f
    private var held = 0f
    private var shown = 0f
    private var work = 0f
    private var time = 0f
    private var shot = 0f
    private var head = 0f
    private var tips = 0f
    private var pulses = 0f
    private var after = 0f
    private var base = 0f

    /** What [at] has found out: how thick the line is, how bright, and how much of the crest is in it. */
    var width = 0f
        private set
    var bright = 0f
        private set
    var hot = 0f
        private set

    /** What falls from the edge into the box. */
    var falls = 0f
        private set

    /** [charge] while it is held, [glow] and [time] once it works, [gather] at its end. [push] is how full it was when it let go. */
    fun set(half: Float, charge: Float, glow: Float, time: Float, gather: Float, push: Float, still: Boolean) {
        this.half = half
        this.time = time
        held = if (still && charge > 0f) StillHeld else charge
        shown = if (still && charge > 0f) 1f else PolishTiming.smooth(charge * 3f)
        val back = PolishTiming.smooth(gather / Returns)
        work = glow * (1f - ((gather - Returns) / (1f - Returns)).coerceIn(0f, 1f))
        shot = if (still) 0f else exp(-time * 1.6f)
        val out = if (still) Past else Past * (1f - (1f - (time / Shot).coerceAtMost(1f)).pow(2.4f))
        head = minOf(out, Past * (1f - back))
        tips = if (still) 0f else maxOf(1f - PolishTiming.smooth((time - 0.5f) / 0.3f), sin(back * PI.toFloat()))
        pulses = if (still) 0f else PolishTiming.smooth((time - 0.35f) / 0.4f) * (1f - back)
        after = if (still) 0f else push * exp(-time * 8f)
        base = if (still) 0.6f else 0.28f
    }

    /** Looks at the place that is [way] of the way from the button, 0, to the far side, 1. */
    fun at(way: Float) {
        width = 0f
        bright = 0f
        hot = 0f
        falls = 0f
        val far = way * half
        if (held > 0f) {
            val u = far / (15f + (Swell - 15f) * held * held)
            if (u < 2.6f) {
                width = (1.2f + 4f * held) * exp(-1.1f * u) + 0.8f
                bright = exp(-u * u) * shown * 1.7f
                hot = 0.75f * held * exp(-1.6f * u)
            }
        }
        if (work <= 0f) return
        val body = maxOf(PolishTiming.smooth((head - way) / 0.05f), if (after > 0.01f) after * exp(-(far / Swell).pow(2)) else 0f)
        val tip = if (tips > 0f) tips * exp(-((way - head) / 0.055f).pow(2)) else 0f
        // Each pulse leaves the button wide and thins out on its way.
        val pulse = if (pulses > 0f) (0.5f + 0.5f * cos(2f * PI.toFloat() * (time * 0.78f - way * 1.05f))).pow(3) * pulses * exp(-1.1f * way) else 0f
        val now = (body * (base + 0.55f * shot) * exp(-0.55f * way) + 0.85f * pulse + 0.95f * tip) * work
        falls = (0.1f * pulse + 0.12f * shot * body) * exp(-2f * way) * work
        width = maxOf(width, (Far + (5.2f * shot + Near - Far) * exp(-4.2f * way)) * (0.8f + 0.55f * pulse))
        if (now < bright) return
        bright = now
        hot = (0.55f * pulse + 0.8f * tip + 0.7f * shot * exp(-5f * way)).coerceAtMost(1f)
    }

    companion object {
        /** The light has shot round the box in this time. */
        const val Shot = 0.62f

        /** The end of the way back that it spends in the button. */
        const val Returns = 0.72f

        /** So far to each side the edge swells when the button is full. */
        private const val Swell = 118f

        /** A little beyond the far side, where the two lights meet. */
        private const val Past = 1.08f
        private const val Near = 3f
        private const val Far = 1.05f

        /** Without motion the edge simply stands as if the button were this full. */
        private const val StillHeld = 0.8f
    }
}

/** Fine grains between the words and the button. Each one has its own way, and where it is follows from the moment alone. */
internal class Dust(private val dp: Float, colors: PolishColors) {
    private val first = FloatArray(Grains) { hash(it.toFloat()) }
    private val second = FloatArray(Grains) { hash(it + 31f) }
    private val third = FloatArray(Grains) { hash(it + 77f) }
    private val vertices = FloatArray(Grains * Corners * 2)
    private val shades = IntArray(Grains * Corners)
    private val order = ShortArray(Grains * Sides * 3)
    private val turnX = FloatArray(Sides) { cos(it * 2f * PI.toFloat() / Sides) }
    private val turnY = FloatArray(Sides) { sin(it * 2f * PI.toFloat() / Sides) }
    private val dark = colors.dark
    private val color = lerp(colors.body, colors.crest, 0.6f).toArgb() and 0xFFFFFF
    private val paint = Paint().apply { blendMode = if (dark) android.graphics.BlendMode.PLUS else android.graphics.BlendMode.SRC_OVER }
    private var used = 0

    init {
        var i = 0
        for (grain in 0 until Grains) for (side in 0 until Sides) {
            order[i++] = (grain * Corners).toShort()
            order[i++] = (grain * Corners + 1 + side).toShort()
            order[i++] = (grain * Corners + 1 + (side + 1) % Sides).toShort()
        }
    }

    /** Comes out of the words and gathers in the button, as far as [charge] says. It is as bright as [strength]. */
    fun gathers(charge: Float, strength: Float, x: Float, y: Float, toWords: Float) {
        used = 0
        for (i in 0 until Grains) {
            val life = (charge - first[i] * 0.62f) / 0.38f
            if (life <= 0f || life >= 1f) continue
            val angle = PI.toFloat() * (0.98f + 0.62f * second[i])
            val far = 46f + 170f * third[i]
            val outX = cos(angle) * far
            val outY = sin(angle) * 0.62f * far
            val left = 1f - life.pow(2.2f)
            val bow = sin(PI.toFloat() * life)
            grain(
                x + (outX * left + outY * 0.12f * bow) * toWords * dp, y + (outY * left - outX * 0.12f * bow - 9f * bow * (first[i] - 0.3f)) * dp, 0.42f + 0.45f * second[i] * second[i],
                PolishTiming.smooth(life * 4f) * (0.35f + 1.1f * life) * 1.3f * strength,
            )
        }
    }

    /** Leaves the button again, [time] after it was full. */
    fun leaves(time: Float, strength: Float, x: Float, y: Float, toWords: Float) {
        used = 0
        if (time < Gone) for (i in 0 until Grains) {
            val life = time / (0.55f + 0.5f * second[i])
            if (life >= 1f) continue
            val angle = PI.toFloat() * (0.9f + 0.75f * first[i])
            val far = 22f + (60f + 190f * third[i]) * (1f - (1f - life).pow(2.6f))
            grain(x + cos(angle) * far * toWords * dp, y + sin(angle) * 0.6f * far * dp, 0.42f + 0.4f * second[i], (1f - life) * (1f - life) * 1.5f * strength)
        }
    }

    private fun grain(x: Float, y: Float, size: Float, bright: Float) {
        val v = used * Corners
        val r = size * 2.3f * dp
        vertices[v * 2] = x
        vertices[v * 2 + 1] = y
        shades[v] = color or ((tone(bright) * 255f).toInt() shl 24)
        for (side in 0 until Sides) {
            vertices[(v + 1 + side) * 2] = x + turnX[side] * r
            vertices[(v + 1 + side) * 2 + 1] = y + turnY[side] * r
            shades[v + 1 + side] = color
        }
        used++
    }

    fun draw(canvas: Canvas) {
        if (used > 0) canvas.drawVertices(Canvas.VertexMode.TRIANGLES, used * Corners * 2, vertices, 0, null, 0, shades, 0, order, 0, used * Sides * 3, paint)
    }

    private companion object {
        const val Grains = 96
        const val Sides = 6
        const val Corners = Sides + 1

        /** After this time the last grain is gone. */
        const val Gone = 1.1f
        fun hash(n: Float): Float = (sin(n * 127.1) * 43758.5453).let { (it - floor(it)).toFloat() }
    }
}

/** On paper the button glows less, or it would look like a stain. */
internal const val PaperGlow = 0.55f

/** So far the glow of the button reaches from its middle, in dp, and how much of it there is [far] from there: even under the button, and from its edge on less and less. */
internal const val GlowReach = 52f
internal fun glowAt(far: Float): Float = if (far >= GlowReach) 0f else exp(-(far - 20f).coerceAtLeast(0f) / 9f)

/** Light that is added up comes close to full and never beyond it, as a film takes it. */
private fun tone(light: Float): Float = Tones[(light * 256f).toInt().coerceIn(0, Tones.size - 1)]
private val Tones = FloatArray(1024) { 1f - exp(-it / 256f * 1.25f) }

/** The outline of the box as a mesh of points, so that light can lie on it anywhere, as thick as it likes, without a new path. */
internal class EdgeLight(private val outline: Path, private val size: Size, private val dp: Float, private val rtl: Boolean, private val paints: PolishColors) {
    private val xs = FloatArray(Points)
    private val ys = FloatArray(Points)
    private val nx = FloatArray(Points)
    private val ny = FloatArray(Points)

    /** How far along the outline each point is, how far from the button, and how much it gives way under the thumb. */
    private val along = FloatArray(Points)
    private val ways = FloatArray(Points)
    private val gives = FloatArray(Points)
    private var length = 0f
    private var into = Offset.Unspecified
    private var goal = Offset.Zero

    private val vertices = FloatArray(Points * Across.size * 2)
    private val shades = IntArray(Points * Across.size)
    private val order = strip(Across.size)
    private val paint = Paint().apply { blendMode = if (paints.dark) android.graphics.BlendMode.PLUS else android.graphics.BlendMode.SRC_OVER }

    /** What lies beyond the outline: the box itself where it gives way, and the glow of the button. */
    private val outside = FloatArray(Points * Beyond * 2)
    private val outer = IntArray(Points * Beyond)
    private val outsideOrder = strip(Beyond)
    private val plain = Paint()

    private val lines = if (paints.dark) Lines else Inks
    private val moment = EdgeMoment()
    private val dust = Dust(dp, paints)
    private val flood = gauss(paints.body, paints.end)
    private val ring = Brush.radialGradient(
        *Array(13) { val at = it / 12f; at to lerp(paints.body, paints.end, at).copy(alpha = if (it == 12) 0f else exp(-((at - RingAt) / 0.17f).pow(2))) }, center = Offset.Zero, radius = 1f,
    )

    /** What leaves the button when it is full: a thin soft ring that grows. */
    private val leaving = Brush.radialGradient(
        0f to paints.body.copy(alpha = 0f), 0.76f to paints.body.copy(alpha = 0f), 0.82f to paints.body.copy(alpha = 0.3f), 0.88f to paints.body, 0.94f to paints.body.copy(alpha = 0.3f), 1f to paints.body.copy(alpha = 0f), center = Offset.Zero, radius = 1f,
    )

    init {
        val measure = PathMeasure().apply { setPath(outline, true) }
        length = measure.length
        // Half of the points are spread evenly over the way and half over the turns, so that corners are round on a large box too.
        val fine = FloatArray(Fine + 1)
        var before = measure.getTangent(0f)
        for (i in 1..Fine) {
            val way = measure.getTangent(length * i / Fine * 0.9999f)
            fine[i] = fine[i - 1] + 1f / Fine + abs(atan2(before.x * way.y - before.y * way.x, before.x * way.x + before.y * way.y)) / (2f * PI.toFloat())
            before = way
        }
        var from = 0
        for (i in 0 until Points) {
            val wanted = fine[Fine] * i / (Points - 1)
            while (from < Fine - 1 && fine[from + 1] < wanted) from++
            along[i] = ((from + (wanted - fine[from]) / (fine[from + 1] - fine[from])) / Fine).coerceIn(0f, 1f)
            val at = length * along[i] * 0.9999f
            val point = measure.getPosition(at)
            val way = measure.getTangent(at)
            xs[i] = point.x
            ys[i] = point.y
            nx[i] = -way.y
            ny[i] = way.x
        }
        // It closes without a gap.
        val last = Points - 1
        xs[last] = xs[0]; ys[last] = ys[0]; nx[last] = nx[0]; ny[last] = ny[0]; along[last] = 1f
    }

    private fun gauss(near: Color, far: Color) = Brush.radialGradient(
        *Array(9) { val at = it / 8f; at to lerp(near, far, PolishTiming.smooth(at)).copy(alpha = if (it == 8) 0f else exp(-4f * at * at)) }, center = Offset.Zero, radius = 1f,
    )

    /** Everything is measured from the button. It hardly ever moves, so this is kept. */
    private fun from(button: Offset) {
        if (button == into) return
        into = button
        var least = Float.MAX_VALUE
        for (i in 0 until Points) least = minOf(least, far(i))
        // In a slim box a whole end of it is equally near, and the middle of that is meant.
        var x = 0f
        var y = 0f
        for (i in 1 until Points - 1) {
            val weight = exp((least - far(i)) / (1.5f * dp)) * (along[i + 1] - along[i - 1])
            x += cos(along[i] * 2f * PI.toFloat()) * weight
            y += sin(along[i] * 2f * PI.toFloat()) * weight
        }
        val target = (atan2(y, x) / (2f * PI.toFloat())).let { if (it < 0f) it + 1f else it }
        var nearest = 0
        for (i in 0 until Points) {
            val way = abs(along[i] - target)
            ways[i] = minOf(way, 1f - way) * 2f
            if (ways[i] < ways[nearest]) nearest = i
            gives[i] = exp(-(far(i) / dp).pow(2) / 2_600f)
        }
        goal = Offset(xs[nearest], ys[nearest])
    }

    private fun far(i: Int): Float = Offset(xs[i] - into.x, ys[i] - into.y).getDistance()

    fun move(state: PolishState, place: LayoutCoordinates?) {
        val button = state.button?.takeIf { it.isAttached && place?.isAttached == true }
        from(if (button != null) place!!.localPositionOf(button, Offset(button.size.width / 2f, button.size.height / 2f)) else Offset(if (rtl) 28f * dp else size.width - 28f * dp, size.height - 28f * dp))
        moment.set(length / dp / 2f, state.held, state.works, state.time, state.gather, state.push, state.still)
    }

    /** What lies in the box under its words: the flood, and the dust on its way. [cut] where nobody else keeps it inside. */
    fun DrawScope.inside(state: PolishState, cut: Boolean) {
        if (state.still) return
        if (cut) clipPath(outline) { floods(state) } else floods(state)
    }

    private fun DrawScope.floods(state: PolishState) {
        val held = state.held
        val works = state.works
        if (held > 0f) light(flood, into, 2f * (40f + 230f * held), 0.19f * held)
        if (works > 0f) {
            val t = state.time
            // What the press had flooded goes, and out of it one soft ring runs over the box from the button.
            val front = 620f * (1f - exp(-2.6f * t))
            light(flood, into, 540f, 0.19f * state.push * exp(-5f * t))
            light(ring, into, (60f + front) / RingAt, 0.26f * (1f - exp(-12f * t)) * exp(-2.6f * t - front / 260f) * works)
            light(flood, into, 220f, 0.12f * (0.7f + 0.3f * sin(t * 4.9f)) * PolishTiming.smooth(t / 0.5f) * works * (1f - state.gather))
            val back = ((state.gather - 0.55f) / 0.45f).coerceIn(0f, 1f)
            if (back > 0f) light(flood, Offset(goal.x + (into.x - goal.x) * back, goal.y + (into.y - goal.y) * back), 60f - 20f * back, 0.7f * back * works)
        }
        val toWords = if (into.x < size.width / 2f) -1f else 1f
        if (held > 0f) dust.gathers(state.drawn, state.wanes, into.x, into.y, toWords) else dust.leaves(state.time, works, into.x, into.y, toWords)
        drawIntoCanvas { dust.draw(it.nativeCanvas) }
    }

    private fun DrawScope.light(brush: Brush, at: Offset, reach: Float, alpha: Float) {
        if (alpha > 0.002f) translate(at.x, at.y) { scale(reach * dp, reach * dp, Offset.Zero) { drawCircle(brush, 1f, Offset.Zero, alpha = alpha.coerceAtMost(1f)) } }
    }

    /** The edge itself. It goes a little beyond the box, so nothing may cut it off there. */
    fun DrawScope.edge(state: PolishState, seen: Float) {
        val give = Give * dp * state.gives
        drawIntoCanvas {
            it.nativeCanvas.beyond(give, state.glows * paints.glow, 0.16f * state.held, seen)
            it.nativeCanvas.line(give, seen)
        }
        val away = state.time / Leaves
        if (state.still || state.works <= 0f || away >= 1f) return
        light(leaving, into, (RingRadius + 21f * PolishTiming.smooth(away)) / 0.88f, (1f - away) * 0.8f * state.works * seen)
    }

    /** The box where it gives way, lit as it is beside that, and the glow of the button beyond it. */
    private fun Canvas.beyond(give: Float, glow: Float, flood: Float, seen: Float) {
        for (i in 0 until Points) {
            val far = far(i) / dp
            val near = glow * glowAt(far)
            val out = give * gives[i]
            // Also over the outline itself, where the box fades into its shadow and would leave a dark hair in the light.
            val shown = seen * maxOf(PolishTiming.smooth(out / dp), (near * 8f).coerceAtMost(1f))
            val lit = argb(paints.ground, paints.body, near + flood, shown)
            val v = i * Beyond
            corner(outside, v, i, dp)
            corner(outside, v + 1, i, -out)
            outer[v] = lit
            outer[v + 1] = lit
            for (row in Spills.indices) {
                corner(outside, v + 2 + row, i, 0.2f * dp - out - Spills[row] * dp)
                outer[v + 2 + row] = argb(paints.body, paints.body, 0f, if (row == Spills.lastIndex || near < 0.004f) 0f else seen * glow * glowAt(far + out / dp + Spills[row]))
            }
        }
        drawVertices(Canvas.VertexMode.TRIANGLES, outside.size, outside, 0, null, 0, outer, 0, outsideOrder, 0, outsideOrder.size, plain)
    }

    private fun argb(from: Color, to: Color, share: Float, alpha: Float): Int =
        rgb(mix(from.red, to.red, share), mix(from.green, to.green, share), mix(from.blue, to.blue, share)) or ((alpha * 255f).toInt().coerceIn(0, 255) shl 24)

    /** Puts a corner of a mesh [deep] pixels inside of the outline at point [i]. */
    private fun corner(mesh: FloatArray, at: Int, i: Int, deep: Float) {
        mesh[at * 2] = xs[i] + nx[i] * deep
        mesh[at * 2 + 1] = ys[i] + ny[i] * deep
    }

    private fun Canvas.line(give: Float, seen: Float) {
        for (i in 0 until Points) {
            val way = ways[i]
            moment.at(way)
            val bright = moment.bright * seen
            val falls = moment.falls * seen
            val width = moment.width * dp
            // From the body of the wave at the button through its end to its start on the far side.
            val one = if (way < 0.5f) paints.body else paints.end
            val two = if (way < 0.5f) paints.end else paints.start
            val share = (way * 2f).let { if (it < 1f) it else it - 1f }.coerceIn(0f, 1f)
            val red = mix(one.red, two.red, share)
            val green = mix(one.green, two.green, share)
            val blue = mix(one.blue, two.blue, share)
            for (row in Across.indices) {
                // The line lies just inside of the outline, however thick it is.
                val last = row == Across.lastIndex
                val deep = if (last) maxOf(width * 5.35f, 26f * dp) else width * (0.35f + Across[row])
                val v = i * Across.size + row
                corner(vertices, v, i, deep - give * gives[i])
                // Only its core is as white as the crest, what lies around it keeps its color.
                val hot = moment.hot * Cores[row]
                shades[v] = if (last || row == 0) 0 else shade(mix(red, paints.crest.red, hot), mix(green, paints.crest.green, hot), mix(blue, paints.crest.blue, hot), bright * lines[row] + if (falls > 0f && deep > 0f) falls * exp(-deep / (20f * dp)) else 0f)
            }
        }
        drawVertices(Canvas.VertexMode.TRIANGLES, vertices.size, vertices, 0, null, 0, shades, 0, order, 0, order.size, paint)
    }

    private fun mix(a: Float, b: Float, share: Float) = a + (b - a) * share

    /** On a dark ground light is added to what is there, on paper it covers it as ink does. */
    private fun shade(r: Float, g: Float, b: Float, light: Float): Int =
        if (paints.dark) rgb(tone(r * light), tone(g * light), tone(b * light)) or (0xFF shl 24)
        else rgb(r, g, b).let { it or ((tone(light) * 255f).toInt() shl 24) }

    private fun rgb(r: Float, g: Float, b: Float): Int = ((r * 255f).toInt() shl 16) or ((g * 255f).toInt() shl 8) or (b * 255f).toInt()

    companion object {
        /** Where the ring on the button runs, and how long it takes to leave. */
        const val RingRadius = 23.5f
        private const val Leaves = 0.42f

        /** So far the box gives way under the thumb. */
        private const val Give = 3.2f
        private const val Points = 200

        /** How far beyond the box the glow of the button is taken along, in dp. */
        private val Spills = floatArrayOf(0f, 4f, 10f, 24f)
        private val Beyond = 2 + Spills.size
        private const val Fine = 800
        private const val RingAt = 0.7f

        /** The line from its outer to its inner side in shares of its width, and how bright it is there: a core and a wide faint glow. */
        private val Across = floatArrayOf(-5f, -2.2f, -1.1f, -0.75f, -0.45f, -0.2f, 0f, 0.2f, 0.45f, 0.75f, 1.1f, 2.2f, 5f)
        private val Lines = lines(0.16f)

        /** Ink does not glow, it only runs a little. */
        private val Inks = lines(0.05f)
        private fun lines(glow: Float) = FloatArray(Across.size) { exp(-(Across[it] / 0.55f).pow(2)) + glow * exp(-abs(Across[it]) / 2.6f) }
        private val Cores = FloatArray(Across.size) { (1.2f - abs(Across[it]) * 0.9f).coerceIn(0.2f, 1f) }

        /** Joins neighboring points, each of which has [rows] corners. */
        private fun strip(rows: Int): ShortArray {
            val order = ShortArray((Points - 1) * (rows - 1) * 6)
            var i = 0
            for (point in 0 until Points - 1) for (row in 0 until rows - 1) {
                val a = point * rows + row
                val b = a + rows
                order[i++] = a.toShort(); order[i++] = (a + 1).toShort(); order[i++] = b.toShort()
                order[i++] = (a + 1).toShort(); order[i++] = (b + 1).toShort(); order[i++] = b.toShort()
            }
            return order
        }
    }
}
