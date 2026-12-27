package dev.mako.vita.code.ui.sign

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RuntimeShader
import android.graphics.Typeface
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.asImageBitmap
import dev.mako.vita.code.data.Spare
import dev.mako.vita.code.ui.icon.IconLines
import dev.mako.vita.code.ui.strand.Hills
import dev.mako.vita.code.ui.strand.bell
import dev.mako.vita.code.ui.strand.smooth
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.apart
import dev.mako.vita.code.ui.theme.waveLook
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private const val Round = 2f * PI.toFloat()

/** The most threads a window has. */
internal const val Strands = 9

/** How wide what stands in the middle is, as a part of the window. */
internal const val Core = 0.56f

/** What makes a window the one it is, whatever its stream does at the moment. Without a [set] it belongs to no project. */
internal data class WindowLook(val set: WaveSet?, val seed: Int, /** Something stands in the middle. */ val full: Boolean, val px: Int, val strands: Int, val dark: Boolean, val asks: Color, val rose: Color) {
    /** Four numbers for each thread: how it winds, its place among the colors, its pace, and how far out it lies. */
    val threads = FloatArray(Strands * 4)
    val east: Float
    val north: Float

    init {
        val random = Random(seed)
        east = random.nextFloat() * Hills.Span
        north = random.nextFloat() * Hills.Span
        val begin = random.nextFloat() * Round
        for (n in 0 until Strands) {
            threads[n * 4] = if (full) 1f + random.nextInt(2) else 1.4f + 0.5f * random.nextFloat()
            threads[n * 4 + 1] = if (full) begin + 0.6f * random.nextFloat() else 0.2f + 0.3f * random.nextFloat()
            threads[n * 4 + 2] = if (full) 0.7f + 0.4f * random.nextFloat() else 0.9f + 0.5f * random.nextFloat()
            threads[n * 4 + 3] = sqrt((n + 0.7f) / strands)
        }
    }
}

/** Where a stream is, and how much of each state there is to see, from 0 to 1. */
internal class WindowPose {
    /** Seconds of its own. Kept as fine after a day as in the first minute. */
    var time = 0.0
    var works = 0f
    var waits = 0f
    var failed = 0f
    var rests = 0f

    fun stand(going: Going) {
        works = if (going == Going.Works || going == Going.Shown) 1f else 0f
        waits = if (going == Going.Waits) 1f else 0f
        failed = if (going == Going.Failed) 1f else 0f
        rests = if (going == Going.Rests) 1f else 0f
    }
}

/** The numbers of one moment, which the renderer and the phone's own processor both draw from. */
internal class WindowMoment {
    val from = FloatArray(3)
    val to = FloatArray(3)

    /** Four for each thread: its angle, how it winds, its place among the colors, and how far out it lies. */
    val threads = FloatArray(Strands * 4)

    /** Where on the hills the two courses are. */
    val drift = FloatArray(4)
    var breath = 0f

    /** Where the light is that runs along. */
    var head = 0f
    var quiet = 1f

    fun set(context: Context, look: WindowLook, pose: WindowPose) {
        val hues = hues(context, look.set)
        fun mixed(at: Int, asks: Float, rose: Float) = hues[at].let { it + (asks - it) * pose.waits }.let { it + (rose - it) * pose.failed }
        for (end in 0..1) (if (end == 0) from else to).let {
            it[0] = mixed(end * 3, look.asks.red, look.rose.red)
            it[1] = mixed(end * 3 + 1, look.asks.green, look.rose.green)
            it[2] = mixed(end * 3 + 2, look.asks.blue, look.rose.blue)
        }
        val t = pose.time
        for (n in 0 until Strands) {
            threads[n * 4] = turn(n * 2.4 - t * look.threads[n * 4 + 2])
            threads[n * 4 + 1] = look.threads[n * 4]
            threads[n * 4 + 2] = look.threads[n * 4 + 1]
            threads[n * 4 + 3] = look.threads[n * 4 + 3]
        }
        drift[0] = field(look.east - t * if (look.full) 0.16 else 0.35)
        drift[1] = field(look.north + t * if (look.full) 0.13 else 0.2)
        drift[2] = field(look.east + 3 - t * 0.42)
        drift[3] = field(look.north + 5 + t * 0.16)
        breath = sin(turn(t * 2))
        head = if (look.full) (0.5 - t * 0.16).let { (it - floor(it)).toFloat() } else (t * 0.23).let { (it - floor(it)).toFloat() } * 3.4f - 1.7f
        quiet = 1f - Dimmed * pose.rests
    }

    private fun turn(angle: Double) = (angle / (2 * PI)).let { (it - floor(it)).toFloat() } * Round
    private fun field(at: Double) = (at / Hills.Span).let { (it - floor(it)).toFloat() } * Hills.Span

    companion object {
        private val known = ConcurrentHashMap<WaveSet, FloatArray>()
        /** How much a stream at rest loses. With more of it the window is as dark as its card and looks like a stain there. */
        private const val Dimmed = 0.34f
        private val gray = floatArrayOf(0.78f, 0.8f, 0.83f, 0.6f, 0.62f, 0.66f)

        /** The two colors of a set: its body, and the end that looks least like it. */
        private fun hues(context: Context, set: WaveSet?): FloatArray = if (set == null) gray else known.getOrPut(set) {
            val colors = waveLook(context, WaveChoice(set), dark = true).colors
            val far = if (apart(colors.body, colors.stops.last()) >= apart(colors.body, colors.stops.first())) colors.stops.last() else colors.stops.first()
            floatArrayOf(colors.body.red, colors.body.green, colors.body.blue, far.red, far.green, far.blue)
        }
    }
}

/**
 * A round window into a small stream. With nothing in the middle the stream crosses it, and otherwise it runs round what
 * stands there. Every thread is a strip whose corners have the very light that [WindowShader] works out for a point, so
 * the two look the same. This one also draws without a renderer: what rests, what older phones show, and notifications.
 */
internal class WindowDrawing {
    private val moment = WindowMoment()

    /** Corners with their colors. */
    private class Corners(most: Int) {
        val places = FloatArray(most * 2)
        val shades = IntArray(most)
        var at = 0

        fun draw(canvas: Canvas, order: ShortArray, count: Int, paint: Paint) = canvas.drawVertices(Canvas.VertexMode.TRIANGLES, at * 2, places, 0, null, 0, shades, 0, order, 0, count, paint)
    }

    private val below = Corners(Ground.points)
    private val lines = Corners(max(Across.points, Around.points))
    private var into = below
    private val round = Path()
    private val ground = Paint().apply { isAntiAlias = false }
    private val light = Paint().apply { isAntiAlias = false }
    private val open = FloatArray(Columns)
    private val axis = FloatArray(Columns)
    private var look: WindowLook? = null
    private var radius = 0f
    private var x = 0f
    private var y = 0f
    private var red = 0f
    private var green = 0f
    private var blue = 0f

    fun draw(canvas: Canvas, context: Context, look: WindowLook, pose: WindowPose, x: Float, y: Float) {
        build(context, look, pose, x, y)
        below.draw(canvas, Ground.order, Ground.order.size, ground)
        // Light adds up and never goes past white. On paper it lies there like ink.
        light.blendMode = if (look.dark) BlendMode.SCREEN else BlendMode.SRC_OVER
        round.rewind()
        round.addCircle(x, y, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(round)
        val net = if (look.full) Around else Across
        lines.draw(canvas, net.order, look.strands * net.order.size / Strands, light)
        canvas.restore()
    }

    /** Works out the corners of the ground and of the threads. */
    internal fun build(context: Context, look: WindowLook, pose: WindowPose, x: Float, y: Float) {
        this.look = look
        this.x = x
        this.y = y
        radius = look.px / 2f - 0.5f
        moment.set(context, look, pose)
        into = below.also { it.at = 0 }
        ground(look)
        into = lines.also { it.at = 0 }
        if (look.full) around(look, pose) else across(look, pose)
    }

    private fun tint(along: Float) {
        val share = along.coerceIn(0f, 1f)
        red = moment.from[0] + (moment.to[0] - moment.from[0]) * share
        green = moment.from[1] + (moment.to[1] - moment.from[1]) * share
        blue = moment.from[2] + (moment.to[2] - moment.from[2]) * share
    }

    /** What stands in the middle lies a little above the window. In the dark it shades it, and on paper the threads give way to it. */
    private fun under(px: Float, py: Float): Float {
        if (!look!!.full) return 0f
        if (px * px + py * py > 0.85f) return 0f
        val a = abs(px) - Core / 2
        val b = abs(py) - Core / 2
        val q = sqrt(max(a, 0f) * max(a, 0f) + max(b, 0f) * max(b, 0f)) + min(max(a, b), 0f) - Core / 2
        return faded(max(q, 0f) * 11f) * Under
    }

    private fun ground(look: WindowLook) {
        val soft = 1f / radius
        for (column in 0..Sides) {
            val c = cos(column * Round / Sides)
            val s = sin(column * Round / Sides)
            for (ring in Rings.indices) {
                val r = if (ring == Rings.lastIndex) 1f + soft / 2 else if (ring == Rings.lastIndex - 1) 1f - soft / 2 else Rings[ring]
                val px = c * r
                tint(0.5f + 0.4f * px)
                val under = under(px, s * r)
                val quiet = moment.quiet
                val shade = if (look.dark) {
                    val much = 0.55f * quiet + 0.12f
                    val falls = 1f - 0.28f * r * r
                    val rim = 0.1f * smooth((r - 0.8f) / 0.2f) * quiet
                    val tr = (0.145f + (red * Deep - 0.145f) * much) * falls
                    val tg = (0.145f + (green * Deep - 0.145f) * much) * falls
                    val tb = (0.145f + (blue * Deep - 0.145f) * much) * falls
                    tint(0.5f)
                    opaque((tr + red * rim) * (1f - under), (tg + green * rim) * (1f - under), (tb + blue * rim) * (1f - under))
                } else {
                    val much = 0.45f + 0.55f * quiet
                    val falls = 1f - 0.04f * r * r
                    fun of(color: Float) = (0.93f + (1f + (color - 1f) * Pale - 0.93f) * much) * falls
                    opaque(of(red), of(green), of(blue))
                }
                put(px, s * r, if (ring == Rings.lastIndex) shade and 0xFFFFFF else shade)
            }
        }
    }

    private fun across(look: WindowLook, pose: WindowPose) {
        val thin = if (look.strands < 7) 1.9f else 1f
        for (i in 0 until Columns) {
            val u = Across.at(i)
            open[i] = 0.3f + 0.16f * Hills.at(u * 0.8 + moment.drift[0], moment.drift[1].toDouble()) + 0.12f * pose.waits * (0.6f + 0.4f * moment.breath)
            axis[i] = 0.5f * Hills.at(u * 0.85 + moment.drift[2], moment.drift[3].toDouble()) - 0.22f * pose.waits * bell(u / 0.6f)
        }
        val lively = 0.55f + 0.7f * pose.works + 0.5f * pose.waits + 0.3f * pose.failed
        for (n in 0 until look.strands) for (i in 0 until Columns) {
            val u = Across.at(i)
            val a = moment.threads[n * 4] + u * moment.threads[n * 4 + 1]
            val f = 0.5f + 0.5f * sin(a)
            val middle = axis[i] + cos(a) * open[i] * moment.threads[n * 4 + 3]
            val wide = (0.085f - 0.053f * f) * thin
            tint(moment.threads[n * 4 + 2] + 0.5f * u)
            val much = (0.25f + 0.75f * f) * lively * (0.8f + 0.7f * bell((u - moment.head) / 0.5f) * pose.works)
            for (row in Widths.indices) {
                val d = Widths[row] * wide + Beyond[row]
                val q = if (row == 0 || row == Widths.lastIndex) 0f else (faded(d * d / (wide * wide)) * 0.8f + 0.1f * faded(abs(d) / 0.16f)) * much
                put(u, middle + d, thread(u, q))
            }
        }
    }

    private fun around(look: WindowLook, pose: WindowPose) {
        val thin = if (look.strands < 7) 1.9f else 1f
        val lively = 0.62f + 0.3f * pose.works + 0.12f * pose.waits + 0.2f * pose.failed
        for (n in 0 until look.strands) for (i in 0 until Columns) {
            val g = Around.at(i)
            val c = cos(g)
            val s = sin(g)
            val a = moment.threads[n * 4] + g * moment.threads[n * 4 + 1]
            val f = 0.5f + 0.5f * sin(a)
            val wanders = Hills.at(c * 0.9 + moment.drift[0] + n * 0.21, s * 0.9 + moment.drift[1])
            val middle = Way + Room * (cos(a) * 0.62f * moment.threads[n * 4 + 3] + wanders * 0.55f + 0.1f * pose.waits * moment.breath)
            val wide = (0.046f - 0.026f * f) * thin
            val at = (g / Round + moment.head).let { it - floor(it) }
            tint(0.5f + 0.5f * sin(g + moment.threads[n * 4 + 2]))
            val much = (0.14f + 0.86f * f * f) * lively * (0.6f + 0.85f * (exp(-(1f - at) * 3.4f) + exp(-at * 22f)) * pose.works + 0.28f * (1f - pose.works))
            for (row in Widths.indices) {
                val d = Widths[row] * wide + Beyond[row] * 0.6f
                val q = if (row == 0 || row == Widths.lastIndex) 0f else (faded(d * d / (wide * wide)) * 0.8f + 0.045f * faded(abs(d) / 0.1f)) * much
                val r = middle + d
                put(c * r, s * r, thread(c * r, q * (1f - under(c * r, s * r))))
            }
        }
    }

    /** [q] of the light of a thread at [px], in the color last asked for. */
    private fun thread(px: Float, q: Float): Int {
        val quiet = moment.quiet
        if (!look!!.dark) {
            tint(0.3f + 0.5f * px)
            val gray = 0.3f * red + 0.59f * green + 0.11f * blue
            fun of(color: Float) = 0.62f + (((gray + (color - gray) * 1.25f) * Ink).coerceIn(0f, 1f) - 0.62f) * (0.3f + 0.7f * quiet)
            val alpha = 1f - faded(q * 1.15f * (0.4f + 0.5f * quiet))
            return ((alpha * 255f + 0.5f).toInt() shl 24) or (opaque(of(red), of(green), of(blue)) and 0xFFFFFF)
        }
        val gray = (red + green + blue) * 0.33f
        fun of(color: Float) = 1f - faded((gray + (color - gray) * (0.35f + 0.65f * quiet)) * q * quiet * 0.95f * 1.25f)
        val r = of(red)
        val g = of(green)
        val b = of(blue)
        val most = max(r, max(g, b))
        return if (most < 0.001f) 0 else ((most * 255f + 0.5f).toInt() shl 24) or (opaque(r / most, g / most, b / most) and 0xFFFFFF)
    }

    /** e to the power of -[x], from a table. */
    private fun faded(x: Float): Float {
        val at = x * FadeSteps
        val i = at.toInt()
        return if (i >= Fade.size - 1) 0f else Fade[i] + (Fade[i + 1] - Fade[i]) * (at - i)
    }

    private fun opaque(r: Float, g: Float, b: Float): Int {
        fun of(value: Float) = (value.coerceIn(0f, 1f) * 255f + 0.5f).toInt()
        return (0xFF shl 24) or (of(r) shl 16) or (of(g) shl 8) or of(b)
    }

    private fun put(px: Float, py: Float, shade: Int) {
        val into = into
        into.places[into.at * 2] = x + px * radius
        into.places[into.at * 2 + 1] = y + py * radius
        into.shades[into.at++] = shade
    }

    /** Strips of [rows] corners across, which begin at [first] and are [long]. */
    private class Net(strips: Int, val columns: Int, rows: Int, private val first: Float, private val long: Float) {
        val points = strips * columns * rows
        val order = ShortArray(strips * (columns - 1) * (rows - 1) * 6).also { order ->
            var i = 0
            for (strip in 0 until strips) for (column in 0 until columns - 1) for (row in 0 until rows - 1) {
                val a = (strip * columns + column) * rows + row
                val b = a + rows
                order[i++] = a.toShort(); order[i++] = (a + 1).toShort(); order[i++] = b.toShort()
                order[i++] = (a + 1).toShort(); order[i++] = (b + 1).toShort(); order[i++] = b.toShort()
            }
        }

        fun at(column: Int) = first + long * column / (columns - 1)
    }

    companion object {
        /** Places along a thread. */
        private const val Columns = 52
        private const val Sides = 72

        /** Where the threads run round the middle, and how much room they have there. */
        const val Way = (Core * 1.2f + 1f) / 2
        const val Room = (1f - Core * 1.1f) * 0.52f
        const val Under = 0.22f
        const val Deep = 0.36f
        const val Pale = 0.24f
        const val Ink = 0.74f

        private const val FadeSteps = 64f
        private val Fade = FloatArray(8 * 64 + 1) { exp(-it / FadeSteps) }

        /** Rows across a thread, in its widths and then beyond them. */
        private val Widths = floatArrayOf(-2f, -2f, -2f, -1.45f, -1f, -0.5f, 0f, 0.5f, 1f, 1.45f, 2f, 2f, 2f)
        private val Beyond = floatArrayOf(-0.6f, -0.22f, -0.07f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0.07f, 0.22f, 0.6f)
        private val Rings = floatArrayOf(0f, 0.25f, 0.42f, 0.54f, 0.62f, 0.7f, 0.8f, 0.87f, 0.93f, 1f, 1f)
        private val Ground = Net(1, Sides + 1, Rings.size, 0f, 1f)
        private val Across = Net(Strands, Columns, Widths.size, -1f, 2f)
        // Where it closes no row of points lies on its edge, which would be drawn twice.
        private val Around = Net(Strands, Columns, Widths.size, 0.37f, Round)
    }
}

/** The same window for the renderer, one point at a time. WindowTest holds the two together. */
@RequiresApi(33)
internal object WindowShader {
    private val moment = WindowMoment()

    /** Null on a phone that does not take it. */
    private val shader: RuntimeShader? by lazy { runCatching { RuntimeShader(Light) }.onFailure { Log.w("Window", "drawn without the renderer's help", it) }.getOrNull() }
    private val paint = Paint()

    /** False if it cannot draw here. */
    fun draw(canvas: Canvas, context: Context, look: WindowLook, pose: WindowPose, x: Float, y: Float): Boolean {
        val shader = shader ?: return false
        val radius = look.px / 2f - 0.5f
        moment.set(context, look, pose)
        shader.setFloatUniform("place", x, y, radius, if (look.dark) 1f else 0f)
        shader.setFloatUniform("going", pose.works, pose.waits, pose.failed, moment.quiet)
        shader.setFloatUniform("own", if (look.full) Core else 0f, look.strands.toFloat(), moment.breath, moment.head)
        shader.setFloatUniform("from", moment.from)
        shader.setFloatUniform("to", moment.to)
        shader.setFloatUniform("drift", moment.drift)
        shader.setFloatUniform("threads", moment.threads)
        paint.shader = shader
        canvas.drawRect(x - radius - 1f, y - radius - 1f, x + radius + 1f, y + radius + 1f, paint)
        return true
    }

    internal const val Light = """
        uniform float4 place;
        uniform float4 going;
        uniform float4 own;
        uniform float3 from;
        uniform float3 to;
        uniform float4 drift;
        uniform float4 threads[$Strands];

        float bell(float x) { return exp(-x * x); }
        ${Hills.Shader}
        float3 tint(float x) { return mix(from, to, clamp(x, 0.0, 1.0)); }

        half4 main(float2 at) {
            float2 p = (at - place.xy) / place.z;
            float r = length(p);
            float seen = clamp(0.5 - (r - 1.0) * place.z, 0.0, 1.0);
            if (seen <= 0.0) { return half4(0.0); }
            float quiet = going.w;
            float thin = own.y < 7.0 ? 1.9 : 1.0;
            float3 light = float3(0.0);
            float ink = 0.0;
            float shade = 0.0;
            if (own.x > 0.0) {
                float2 b = abs(p) - own.x * 0.5;
                float q = length(max(b, float2(0.0))) + min(max(b.x, b.y), 0.0) - own.x * 0.5;
                shade = exp(-max(q, 0.0) * 11.0) * ${WindowDrawing.Under};
                float g = atan(p.y, p.x);
                float2 c = p / max(r, 0.001);
                float along = fract(g / 6.2831853 + own.w);
                float much = (0.62 + 0.3 * going.x + 0.12 * going.y + 0.2 * going.z) * (0.6 + 0.85 * (exp(-(1.0 - along) * 3.4) + exp(-along * 22.0)) * going.x + 0.28 * (1.0 - going.x));
                for (int i = 0; i < $Strands; i++) {
                    float n = float(i);
                    if (n < own.y) {
                        float a = threads[i].x + g * threads[i].y;
                        float f = 0.5 + 0.5 * sin(a);
                        float middle = ${WindowDrawing.Way} + ${WindowDrawing.Room} * (cos(a) * 0.62 * threads[i].w + hills(c.x * 0.9 + drift.x + n * 0.21, c.y * 0.9 + drift.y).x * 0.55 + 0.1 * going.y * own.z);
                        float d = r - middle;
                        float q = (bell(d / ((0.046 - 0.026 * f) * thin)) * 0.8 + 0.045 * exp(-abs(d) / 0.1)) * (0.14 + 0.86 * f * f) * much;
                        light += tint(0.5 + 0.5 * sin(g + threads[i].z)) * q;
                        ink += q;
                    }
                }
            } else {
                float open = 0.3 + 0.16 * hills(p.x * 0.8 + drift.x, drift.y).x + 0.12 * going.y * (0.6 + 0.4 * own.z);
                float axis = 0.5 * hills(p.x * 0.85 + drift.z, drift.w).x - 0.22 * going.y * bell(p.x / 0.6);
                float much = (0.55 + 0.7 * going.x + 0.5 * going.y + 0.3 * going.z) * (0.8 + 0.7 * bell((p.x - own.w) / 0.5) * going.x);
                for (int i = 0; i < $Strands; i++) {
                    if (float(i) < own.y) {
                        float a = threads[i].x + p.x * threads[i].y;
                        float f = 0.5 + 0.5 * sin(a);
                        float d = p.y - axis - cos(a) * open * threads[i].w;
                        float q = (bell(d / ((0.085 - 0.053 * f) * thin)) * 0.8 + 0.1 * exp(-abs(d) / 0.16)) * (0.25 + 0.75 * f) * much;
                        light += tint(threads[i].z + 0.5 * p.x) * q;
                        ink += q;
                    }
                }
            }
            float3 c;
            if (place.w > 0.5) {
                c = mix(float3(0.145), tint(0.5 + 0.4 * p.x) * ${WindowDrawing.Deep}, 0.55 * quiet + 0.12) * (1.0 - 0.28 * r * r) + tint(0.5) * 0.1 * smoothstep(0.8, 1.0, r) * quiet;
                light = mix(float3((light.x + light.y + light.z) * 0.33), light, 0.35 + 0.65 * quiet) * quiet * 0.95;
                float3 f = 1.0 - exp(-light * 1.25);
                c = (c + f * (1.0 - c)) * (1.0 - shade);
            } else {
                c = mix(float3(0.93), mix(float3(1.0), tint(0.5 + 0.4 * p.x), ${WindowDrawing.Pale}), 0.45 + 0.55 * quiet) * (1.0 - 0.04 * r * r);
                float3 deep = tint(0.3 + 0.5 * p.x);
                deep = clamp(mix(float3(dot(deep, float3(0.3, 0.59, 0.11))), deep, 1.25) * ${WindowDrawing.Ink}, 0.0, 1.0);
                c = mix(c, mix(float3(0.62), deep, 0.3 + 0.7 * quiet), 1.0 - exp(-ink * 1.15 * (0.4 + 0.5 * quiet) * (1.0 - shade)));
            }
            return half4(half3(c * seen), half(seen));
        }
    """
}

/** Windows that stand still, each drawn once and then only shown. */
internal object WindowArt {
    /** A picture that comes as soon as it is drawn. */
    @Stable
    class Still {
        var picture by mutableStateOf<ImageBitmap?>(null)
            internal set
    }

    private data class Key(val look: WindowLook, val going: Going)

    // Reserve the ARGB bitmap's bytes before the worker fills in the still.
    private val known = Spare.Pictures.Icons.cache<Key, Still> { key, _ -> 4L * key.look.px * key.look.px }
    // The painter is shared with widget rendering and is serial. Do not block a pool of workers on it.
    private val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private val drawing = WindowDrawing()

    /** Only from the main thread. The picture is drawn beside it, and until then whoever asks draws the window itself. */
    fun of(context: Context, look: WindowLook, going: Going): Still = Key(look, going).let { key ->
        known[key] ?: Still().also { still ->
            known.put(key, still)
            scope.launch { still.picture = bitmap(context, look, going).asImageBitmap().also { it.prepareToDraw() } }
        }
    }

    /** As above, for whoever can wait. */
    fun bitmap(context: Context, look: WindowLook, going: Going): Bitmap {
        val bitmap = Bitmap.createBitmap(look.px, look.px, Bitmap.Config.ARGB_8888)
        synchronized(drawing) { drawing.draw(Canvas(bitmap), context, look, WindowPose().apply { stand(going) }, look.px / 2f, look.px / 2f) }
        return bitmap
    }

    /** What moves. Only on the main thread. */
    private val moving by lazy(LazyThreadSafetyMode.NONE) { WindowDrawing() }

    fun draw(canvas: Canvas, context: Context, look: WindowLook, pose: WindowPose, x: Float, y: Float) {
        if (Build.VERSION.SDK_INT >= 33 && canvas.isHardwareAccelerated && WindowShader.draw(canvas, context, look, pose, x, y)) return
        moving.draw(canvas, context, look, pose, x, y)
    }
}

/** An icon in the middle of a window [px] wide. */
internal fun Canvas.icon(path: String, px: Int, ink: Int) {
    val side = px * Core
    save()
    translate((px - side) / 2, (px - side) / 2)
    scale(side / 24f, side / 24f)
    drawPath(IconLines.of(path).path.asAndroidPath(), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.STROKE; strokeWidth = MarkLine; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND })
    restore()
}

/** How strong the lines of a sign are that stands in a window, on a field of 24 by 24. */
internal const val MarkLine = 2.3f

/** An emoji or letters in the middle of a window [px] wide. */
internal fun Canvas.glyph(text: String, px: Int, ink: Int) {
    val plain = text.firstOrNull()?.isLetterOrDigit() != false
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        textSize = px * Core * if (!plain) 0.74f else if (text.length > 1) 0.6f else 0.74f
    }
    drawText(text, px / 2f, px / 2f - (paint.ascent() + paint.descent()) / 2, paint)
}
