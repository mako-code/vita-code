package dev.mako.vita.code.ui.strand

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.os.Build
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/** So many particles fly when so much is going on. */
internal fun particles(lift: Float): Int = (Quiet + (Most - Quiet) * lift.coerceIn(0f, 1f).pow(1.2f)).toInt()

private const val Quiet = 440
private const val Most = 1_000

/**
 * A stream of many fine threads that wind around each other, with light that flows along them, a soft body of light
 * behind them, and dust that is carried along.
 *
 * Every thread is a thin strip, a grid whose vertex colors carry the light. The particles are small round fans in the
 * same mesh, each a pure function of its number and the time, so nothing is remembered from frame to frame and
 * everything goes to the renderer in a single call.
 */
class Ribbon internal constructor(private val corners: Corners) {
    // The renderer takes a copy, and only the main thread draws, so all waves on the screen share one mesh.
    constructor() : this(Corners.shared)

    private lateinit var vertices: FloatArray
    private lateinit var shades: IntArray
    private val paint = Paint().apply { isAntiAlias = false }
    private val bare by lazy(LazyThreadSafetyMode.NONE) { Paint().apply { isAntiAlias = false } }
    private var at = 0
    private var flying = 0
    private val course = Course(Columns)
    private val cords = Array(Threads.Cords) { FloatArray(Columns) }
    private val bends = Array(Threads.Cords) { FloatArray(Columns) }
    private val slice = Slice()
    private val lights = Slice()
    private val leaving = Slice()

    /** What the light that already lies there leaves of each color. */
    private val less = FloatArray(Columns * 3)

    /** The colors along the set, [Shades] of them. */
    private val hues = FloatArray((Shades + 1) * 3)
    private var red = 0f
    private var green = 0f
    private var blue = 0f
    private var dark = true
    private var tall = 0f

    internal val size get() = at
    internal val shown get() = flying
    internal val crestNow get() = course.axis
    internal val places get() = corners.vertices
    internal val colors get() = corners.shades

    fun draw(canvas: Canvas, pose: WavePose, stage: StrandStage) {
        if (paint.shader == null) paint.shader = Grain
        // Light adds up. On white it lies there like ink.
        paint.blendMode = if (stage.dark) BlendMode.PLUS else BlendMode.SRC_OVER
        if (Build.VERSION.SDK_INT >= 35 && canvas.isHardwareAccelerated) {
            course.begin(pose, stage)
            if (RibbonMesh.draw(canvas, pose, stage, course, count(pose, course.low), paint)) return
        }
        build(pose, stage)
        spread(canvas, paint)
    }

    /** The same with every corner where [shape] puts it. That is worked out here and never by the renderer, and has no grain. */
    internal fun bend(canvas: Canvas, pose: WavePose, stage: StrandStage, shape: () -> Unit) {
        bare.blendMode = if (stage.dark) BlendMode.PLUS else BlendMode.SRC_OVER
        build(pose, stage)
        shape()
        spread(canvas, bare)
    }

    private fun spread(canvas: Canvas, paint: Paint) {
        // The grain lies on the screen, so a vertex is also its own place in it.
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, at * 2, vertices, 0, vertices, 0, shades, 0, Net.order, 0, StreamIndices + flying * FanIndices, paint)
    }

    internal fun build(pose: WavePose, stage: StrandStage) {
        // The hardware renderer does not need these. Resolve the software buffers once per mesh.
        vertices = corners.vertices
        shades = corners.shades
        at = 0
        flying = 0
        dark = stage.dark
        tall = stage.height
        course.lay(pose, stage)
        for (shade in 0..Shades) dye(pose, shade.toFloat() / Shades, shade)
        body(pose, stage)
        for (cord in 0 until Threads.Cords) {
            slice.lay(cord * 7.1f - course.stream * Course.Far, course.turn * Course.Long * 0.15f + cord * 2.3f, 1.25f)
            for (i in 0 until Columns) {
                cords[cord][i] = 2.3f * slice.at(i / (Columns - 1f) * course.long * 1.25f)
                bends[cord][i] = 2.3f * 1.25f * course.long * slice.slope
            }
        }
        for (thread in 0 until Threads.Many) thread(thread, pose, stage)
        fly(pose, stage)
        if (stage.mirrored) for (i in 0 until at) vertices[i * 2] = stage.width - vertices[i * 2]
    }

    internal fun count(pose: WavePose, low: Float) = (particles(pose.lift) * pose.dust * (1f - 0.72f * low)).toInt().coerceAtMost(Room)

    private fun dye(pose: WavePose, along: Float, shade: Int) {
        val place = along * (WavePose.Steps - 1f)
        val step = place.toInt().coerceIn(0, WavePose.Steps - 2)
        for (channel in 0..2) hues[shade * 3 + channel] = pose.dyes[step * 3 + channel].let { it + (pose.dyes[step * 3 + 3 + channel] - it) * (place - step) }
    }

    /** The color [along] the set, turned to the waiting color where somebody waits and to the light where a finger is, and [white] of the way to ice. */
    private fun tone(pose: WavePose, along: Float, called: Float, touched: Float, white: Float) {
        val dyes = pose.dyes
        val place = along.coerceIn(0f, 1f) * Shades
        val step = min(place.toInt(), Shades - 1)
        val over = place - step
        val calls = max(min(called, 1f), touched * pose.touchCalls * 0.9f)
        val lights = touched * (1f - pose.touchCalls) * 0.45f
        fun of(channel: Int): Float {
            val from = hues[step * 3 + channel]
            val own = from + (hues[step * 3 + 3 + channel] - from) * over
            val lighter = own + (dyes[WavePose.Light + channel] - own) * lights
            val called = lighter + (dyes[WavePose.Waiting + channel] - lighter) * calls
            return called + (dyes[WavePose.Light + channel] - called) * white
        }
        red = of(0)
        green = of(1)
        blue = of(2)
    }

    /** Words lie below the stream. Its light may still shimmer behind them. */
    private fun words(y: Float) = 1f - (0.82f * smooth((y / tall - 0.53f) / 0.15f) + 0.18f * smooth((y / tall - 0.68f) / 0.3f)) * (1f - course.low)

    /** Whatever is bright is gone where the words begin. */
    private fun clear(y: Float) = 1f - smooth((y / tall - 0.52f) / 0.15f) * (1f - course.low)

    private fun near(u: Float) = 0.1f + 0.9f * smooth((u - 0.16f) / 0.72f)

    private fun body(pose: WavePose, stage: StrandStage) {
        for (i in 0 until Columns) {
            val u = i / (Columns - 1f)
            val lit = course.sheen[i]
            val round = course.round[i] / course.unit
            val wide = sqrt(round * round * 1.1f + 30f)
            tone(pose, near(u), course.called[i], course.touched[i], 0f)
            val light = (0.35f + 0.8f * lit + 0.6f * course.called[i] + 0.5f * course.touched[i]) * course.sides[i] * course.lively
            for (row in 0 until BodyRows) {
                val away = Rows[row] * wide + Ends[row]
                val y = course.axis[i] + away * course.unit
                val q = if (Fades[row] == 0f) 0f else (0.27f * exp(-away * away / (wide * wide)) * (1.25f - 0.5f * course.open[i]) + 0.065f * exp(-abs(away) / 34f)) * light * veil(y)
                point(at++, u * stage.width, y, shade(q, i, 0f))
            }
            // Where many lie on one another each gives less, so that it stays a color and never becomes a white bar.
            val much = 0.54f * (0.55f + 0.85f * lit + 0.8f * course.called[i]) * course.lively * course.threads * stage.dp / (9f * course.unit + course.round[i])
            less[i * 3] = left(red * much)
            less[i * 3 + 1] = left(green * much)
            less[i * 3 + 2] = left(blue * much)
        }
    }

    private fun veil(y: Float) = words(y).let { it + (clear(y) - it) * 0.45f }

    private fun thread(n: Int, pose: WavePose, stage: StrandStage) {
        val own = n * Threads.Numbers
        val there = (course.threads - n).coerceIn(0f, 1f)
        val cord = cords[n % Threads.Cords]
        val bend = bends[n % Threads.Cords]
        val of = Threads.of
        val winds = of[own + Threads.Winds] * course.long
        val angle = of[own + Threads.Angle] - (course.stream * of[own + Threads.Rounds]).let { it - floor(it) } * 2f * PI.toFloat()
        val lane = of[own + Threads.Lane]
        val follow = of[own + Threads.Lights] * course.long
        val leaves = of[own + Threads.Leaves] * 44f * (0.6f + 0.5f * course.energy) * course.unit * (1f - 0.5f * course.low)
        val flow = course.stream * Course.Far
        val seconds = course.turn * Course.Long
        slice.lay(n * 3.1f - flow, seconds * 0.19f + n * 1.3f, 1.9f)
        lights.lay(n * 7.3f - course.stream * of[own + Threads.Speed], seconds * 0.21f + n, 3.6f)
        leaving.lay(n * 5.3f - flow * 1.125f, seconds * 0.13f + n * 1.7f, 1.15f)
        val thin = stage.dp * (1f - 0.2f * course.low)
        for (i in 0 until Columns) {
            val u = i / (Columns - 1f)
            val w = u * course.long
            val turn = angle + u * winds + cord[i] + 0.8f * slice.at(w * 1.9f)
            val z = Rounds.sine(turn)
            val turned = -z * (winds + bend[i] + 0.8f * 1.9f * course.long * slice.slope)
            val away = if (leaves == 0f) 0f else max(0f, leaving.at(w * 1.15f) * 2.3f - 0.42f)
            val y = course.axis[i] + Rounds.sine(turn + Quarter) * course.round[i] * lane + away * leaves
            val steep = (course.slope[i] + turned * course.round[i] * lane) / stage.width
            val front = 0.5f + 0.5f * z
            val soft = (1.8f - 1.2f * front + 0.5f * away) * thin
            // Thinner than this it would flicker from pixel to pixel, so there it gets fainter instead.
            val seen = max(soft, Finest)
            val called = course.called[i]
            val touched = course.touched[i]
            val lit = course.sheen[i]
            val step = course.surge[i]
            val some = (0.5f + 1.15f * lights.at(u * follow)).coerceIn(0f, 1f)
            val run = 2.1f * some * some * (0.8f + 0.2f * some)
            val light = (0.13f + run * (1f + 0.25f * step) + 0.08f * step) * (0.15f + 0.85f * front * front) * (0.42f + 0.85f * lit + 0.8f * called + 0.6f * touched) * (1f - 0.35f * min(away, 1f))
            // Drawn tight they lie on one another, so each gives less there and keeps its color.
            val loose = smooth(course.round[i] / (14f * stage.dp)).let { it + (1f - it) * min(away, 1f) }
            tone(pose, 0.1f + 0.55f * u + of[own + Threads.Hue] + 0.1f * z, called, touched, min((0.34f * front * run * lit + 0.05f * step * front) * (0.35f + 0.65f * loose), 0.7f))
            val shade = shade(Strong * (0.55f + 0.45f * loose) * light * there * course.sides[i] * course.lively * veil(y) * soft / seen, i, 1f - min(away, 1f))
            val reach = seen * Reach * sqrt(1f + steep * steep)
            // Both edges of the thread have the same opacity. Compute each shade
            // once and write the two vertices together.
            val x = u * stage.width
            val middle = Across.size / 2
            for (row in 0 until middle) {
                val color = fade(shade, AcrossLight[row])
                val offset = Across[row] * reach
                point(at + row, x, y + offset, color)
                point(at + Across.lastIndex - row, x, y - offset, color)
            }
            point(at + middle, x, y, shade)
            at += Across.size
        }
    }

    /** How far along the screen a particle is, as a share of its width. */
    internal fun particleNow(i: Int) = part(seed(i, 0) + course.stream * paces[i]) * 1.12f - 0.06f

    private fun fly(pose: WavePose, stage: StrandStage) {
        val count = count(pose, course.low)
        val flow = course.stream * Course.Far
        val seconds = course.turn * Course.Long
        val energy = course.energy
        for (i in 0 until count) {
            val s0 = seed(i, 0)
            val s1 = seed(i, 1)
            val s2 = seed(i, 2)
            val s3 = seed(i, 3)
            val s4 = seed(i, 4)
            val s5 = seed(i, 5)
            var u = particleNow(i)
            val ends = smooth((u + 0.06f) / 0.14f) * smooth((1.06f - u) / 0.14f)
            // They gather where the stream swells.
            val drawn = if (pose.touch > 0f) pose.touch * bell((u - pose.touchAt) / 0.2f) else 0f
            u += (pose.touchAt - u) * 0.42f * drawn
            val called = if (course.call > 0f) course.call * bell((u - pose.callAt) / 0.2f) else 0f
            u += (pose.callAt - u) * 0.3f * called
            val place = u.coerceIn(0f, 1f) * (Columns - 1f)
            val column = min(place.toInt(), Columns - 2)
            val over = place - column
            fun of(line: FloatArray) = line[column] + (line[column + 1] - line[column]) * over
            // Most only shimmer. Now and then one catches the light.
            val shimmer = 0.45f + 0.4f * wave(course.turn * floor((0.6f + 1.9f * s4) * Cycles) + s0 * 8f)
            val glint = if (s4 < 0.7f) 0f else (0.5f + 0.5f * wave(course.turn * floor((0.4f + 1.1f * s5) * Cycles) + s3 * 9.5f)).let { val four = it * it * it * it; val eight = four * four; eight * eight * eight * it * it }
            val free = s2 < 0.5f
            val life = part(s3 + course.turn * floor((0.028f + 0.05f * s4) * Course.Long))
            val born = if (free) smooth(life / 0.14f) * (1f - smooth((life - 0.32f) / 0.68f)) else 1f
            val blurred = i < Blurs
            val lit = of(course.sheen)
            val step = of(course.surge)
            var q = (0.12f + 0.95f * min(lit, 1.4f) + 0.45f * step * s5 + 1.1f * called + 1.1f * drawn) * (shimmer * 0.7f + 2.3f * glint) * born * ends * course.lively * if (blurred) 0.07f else 1.05f
            if (q < 0.02f) continue
            // It is carried by eddies of its own, and a step throws it up.
            val x = (u * 4f - flow * 1.375f + s3 * 3f).toDouble()
            val up = (seconds * 0.23f + s2 * 4f).toDouble()
            val round = of(course.round)
            val swell = of(course.heave)
            val rises = Hills.at(x + 17.0, up)
            val y = of(course.axis) + if (free) -round * 0.6f + course.unit * (22f * rises - (1f + 46f * life * sqrt(life) * (0.2f + 0.8f * s5)) * (0.45f + 0.6f * energy) - 15f * swell * s5 * s5)
            else round * 1.43f * (s4 + s5 + s1 - 1.5f) + course.unit * (13f * rises - 8f * swell * s5)
            q *= clear(y)
            if (q < 0.02f) continue
            u += 0.05f * Hills.at(x, up)
            val size = if (blurred) (3f + 5f * s1) * stage.dp * (1f - 0.5f * course.low) else max(sizes[i] * stage.dp * (1f - 0.45f * course.low), Smallest)
            tone(pose, near(u), called, drawn, if (dark) min(0.42f + 0.5f * glint + 0.06f * step, 1f) else 0.15f)
            fan(u * stage.width, y, size, shade(if (dark) q * 1.35f else q * 1.1f, column, 0f), if (blurred) Flat else 0.6f)
        }
    }

    /** A point of light that falls to [inner] on the way to its half. */
    private fun fan(x: Float, y: Float, reach: Float, shade: Int, inner: Float) {
        val inside = fade(shade, inner)
        val edge = shade and 0xFFFFFF
        point(at, x, y, shade)
        for (side in 0 until Sides) {
            val dx = Cos[side] * reach
            val dy = Sin[side] * reach
            point(at + 1 + side, x + dx * Half, y + dy * Half, inside)
            point(at + 1 + Sides + side, x + dx, y + dy, edge)
        }
        at += FanSize
        flying++
    }

    /** [q] of the color as a vertex has it, where the light of others leaves room for it: [crowded] is how much it lies among them. */
    private fun shade(q: Float, column: Int, crowded: Float): Int {
        if (!dark) return pack(full(q * 1.15f), red, green, blue)
        // Much light goes towards white and never past it, each color by itself.
        fun of(color: Float, channel: Int) = full(color * q * 1.25f) * (1f - crowded * (1f - less[column * 3 + channel]))
        val r = of(red, 0)
        val g = of(green, 1)
        val b = of(blue, 2)
        val most = max(r, max(g, b))
        return if (most < 0.0005f) 0 else pack(most, r / most, g / most, b / most)
    }

    private fun fade(shade: Int, share: Float) =
        (((shade ushr 24) * share + 0.5f).toInt() shl 24) or (shade and 0xFFFFFF)

    private fun point(index: Int, x: Float, y: Float, shade: Int) {
        val vertices = vertices
        vertices[index * 2] = x
        vertices[index * 2 + 1] = y
        shades[index] = shade
    }

    /** 1 - e^-x, near enough for light and without the price. */
    private fun full(x: Float) = 1f - 1f / (1f + x * (1f + x * (0.5f + x * 0.1667f)))

    /** How much of a light is left once [x] of it lie on one another. */
    private fun left(x: Float) = (1f + x * (0.5f + x * 0.1667f)) / (1f + x * (1f + x * (0.5f + x * 0.1667f)))

    private fun pack(alpha: Float, red: Float, green: Float, blue: Float) =
        ((alpha * 255f + 0.5f).toInt() shl 24) or ((red * 255f).toInt() shl 16) or ((green * 255f).toInt() shl 8) or (blue * 255f).toInt()

    private fun part(value: Float) = value - floor(value)

    /** A sine of so many rounds. */
    private fun wave(rounds: Float) = Rounds.sine(rounds * 2f * PI.toFloat())

    /** Sines from a table. */
    private object Rounds {
        private const val Points = 1_024
        private const val Each = Points / 6.2831855f
        private val table = FloatArray(Points + 1) { sin(it / Each) }

        fun sine(angle: Float): Float {
            val at = angle * Each
            val step = floor(at)
            val i = step.toInt() and Points - 1
            return table[i] + (table[i + 1] - table[i]) * (at - step)
        }
    }

    /** Where a drawing is worked out. Whoever draws beside the main thread brings one of its own. */
    internal class Corners {
        // A hardware mesh never uses the software canvas buffers.
        val vertices by lazy(LazyThreadSafetyMode.NONE) { FloatArray(Vertices * 2) }
        val shades by lazy(LazyThreadSafetyMode.NONE) { IntArray(Vertices) }

        companion object { val shared by lazy(::Corners) }
    }

    private object Net {
        val order = ShortArray(StreamIndices + Room * FanIndices)

        init {
            var i = 0
            var first = 0
            fun grid(rows: Int) {
                for (column in 0 until Columns - 1) for (row in 0 until rows - 1) {
                    val a = first + column * rows + row
                    val b = a + rows
                    order[i++] = a.toShort(); order[i++] = (a + 1).toShort(); order[i++] = b.toShort()
                    order[i++] = (a + 1).toShort(); order[i++] = (b + 1).toShort(); order[i++] = b.toShort()
                }
                first += Columns * rows
            }
            grid(BodyRows)
            repeat(Threads.Many) { grid(Across.size) }
            repeat(Room) {
                for (side in 0 until Sides) {
                    val inner = first + 1 + side
                    val next = first + 1 + (side + 1) % Sides
                    order[i++] = first.toShort(); order[i++] = inner.toShort(); order[i++] = next.toShort()
                    order[i++] = inner.toShort(); order[i++] = (inner + Sides).toShort(); order[i++] = next.toShort()
                    order[i++] = next.toShort(); order[i++] = (inner + Sides).toShort(); order[i++] = (next + Sides).toShort()
                }
                first += FanSize
            }
        }
    }

    companion object {
        /** Makes what is only made once, which can be done on any thread. */
        fun warm() { if (Build.VERSION.SDK_INT >= 35) RibbonMesh.warm() }

        internal const val Columns = 72

        /** The most particles there can be, for somebody who wants them all. */
        internal const val Room = 1_550

        /** The first of them are out of focus: large, faint and flat. */
        internal const val Blurs = 14
        internal const val Flat = 0.9f
        internal const val Half = 0.45f
        private const val Shades = 48
        private const val Quarter = PI.toFloat() / 2f

        /** The light of one thread, among so many. */
        internal const val Strong = 0.52f

        /** So many of its softnesses a thread reaches, and no line and no point is finer than this, in pixels. */
        internal const val Reach = 3.3f
        internal const val Finest = 1.1f
        internal const val Smallest = 1.7f

        /** From seconds that go round to rounds in [Course.Long]. */
        internal const val Cycles = Course.Long / 6.2831855f
        private const val Sides = 6
        internal const val FanSize = 1 + 2 * Sides
        private const val FanIndices = Sides * 9

        /** Rows of the body, in widths of the stream and then in units beyond it, and whether there is still light. */
        internal val Rows = floatArrayOf(-2.2f, -2.2f, -2.2f, -1.4f, -0.8f, -0.4f, 0f, 0.4f, 0.8f, 1.4f, 2.2f, 2.2f, 2.2f)
        internal val Ends = floatArrayOf(-88f, -34f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 34f, 88f)
        internal val Fades = FloatArray(Rows.size) { if (it == 0 || it == Rows.size - 1) 0f else 1f }
        internal val BodyRows = Rows.size

        /** Rows of a thread and their light: a fine line with a little breath around it. */
        internal val Across = floatArrayOf(-1f, -0.5f, -0.24f, 0f, 0.24f, 0.5f, 1f)
        internal val AcrossLight = floatArrayOf(0f, 0.09f, 0.54f, 1f, 0.54f, 0.09f, 0f)

        private val StreamIndices = (Columns - 1) * 6 * (BodyRows - 1 + Threads.Many * (Across.size - 1))
        internal val Vertices = Columns * (BodyRows + Threads.Many * Across.size) + Room * FanSize

        private val Cos = FloatArray(Sides) { cos(it * 2f * PI.toFloat() / Sides) }
        private val Sin = FloatArray(Sides) { sin(it * 2f * PI.toFloat() / Sides) }

        /** The same for every wave and every start, so a particle is always the same one. */
        internal const val Numbers = 6
        internal val Seeds = Random(5).let { random -> FloatArray(Room * Numbers) { random.nextFloat() } }
        private fun seed(particle: Int, number: Int) = Seeds[particle * Numbers + number]

        /** Whole widths each goes in [Course.Far], so that there is no seam where the circle joins. */
        private val paces = FloatArray(Room) { floor((0.05f + 0.16f * seed(it, 4)) * Course.Far) }

        private val sizes = FloatArray(Room) { 0.85f + 0.6f * seed(it, 2) + 1.6f * seed(it, 1).pow(9) }

        internal const val GrainSide = 128

        /** A trace of paper in the light, without which the steps between two dark colors would show as bands. */
        internal val Grain by lazy {
            val random = Random(11)
            val side = GrainSide
            val dots = IntArray(side * side) { val v = 255 - random.nextInt(16); (255 shl 24) or (v shl 16) or (v shl 8) or v }
            BitmapShader(Bitmap.createBitmap(dots, side, side, Bitmap.Config.ARGB_8888), Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
        }
    }
}
