package dev.mako.vita.code.ui.motion

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.node.requireDensity
import androidx.compose.ui.node.requireGraphicsContext
import androidx.compose.ui.node.requireLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.toIntSize
import dev.mako.vita.code.ui.HeadLeaves
import dev.mako.vita.code.ui.Hero
import dev.mako.vita.code.ui.LocalHero
import dev.mako.vita.code.ui.strand.Course
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.strand.bell
import dev.mako.vita.code.ui.strand.smooth
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveLook
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A matt surface under the wave of its page: it reflects the wave upside down, long and blurred, and its upper edge
 * catches the light. Without a wave it lies in a still, soft light from above. It lies on a card of its own
 * [shape] in the usual color, and is [whole] while nothing that it is in is see-through.
 */
@Composable
fun Modifier.mirrorsWave(shape: Shape, whole: () -> Boolean = { true }): Modifier {
    val solid = LocalSolid.current
    return this then MirrorElement(LocalBelow.current, LocalHero.current, Vita.wave, Vita.colors, shape) { whole() && solid() }
}

private data class MirrorElement(val below: Below?, val hero: Hero, val look: WaveLook, val colors: VitaColors, val shape: Shape, val whole: () -> Boolean) : ModifierNodeElement<MirrorNode>() {
    override fun create() = MirrorNode(below, hero, look, colors, shape, whole)
    override fun update(node: MirrorNode) = node.wear(hero, look, colors, shape, whole)
}

/** The reflection has a layer of its own, so that a frame of the wave draws only it again and never the words on it. */
private class MirrorNode(private val below: Below?, private var hero: Hero, private var look: WaveLook, private var colors: VitaColors, private var shape: Shape, private var whole: () -> Boolean) :
    Modifier.Node(), DrawModifierNode, GlobalPositionAwareModifierNode, ObserverModifierNode, Drifter {
    override val rank get() = Mirrors
    override val page get() = colors.ground
    override val ground get() = Color.Unspecified
    override val reach get() = 0
    override var held: Held? = null
    private val dark get() = colors.dark

    /** The frame of the wave that it last showed. */
    private var shows = -1
    private var came = true
    private var card: Outline? = null
    private val sheen = Reflection()
    private var layer: GraphicsLayer? = null
    private var size = Size.Zero
    private var left = 0f
    private var top = 0f
    private var seen = true

    fun wear(hero: Hero, look: WaveLook, colors: VitaColors, shape: Shape, whole: () -> Boolean) {
        if (shape != this.shape) sheen.forget()
        this.hero = hero; this.look = look; this.colors = colors; this.shape = shape; this.whole = whole
        held?.drawing?.discardDisplayList()
        size = Size.Zero
        invalidate()
    }

    private fun invalidate() = onObservedReadsChanged()

    override fun onAttach() { below?.add(this) }
    override fun mark() = hero.wave?.reflected ?: 0
    override fun runs() = seen && hero.wave?.mover?.moves == true
    override fun whole() = card != null && whole.invoke()
    override fun redraw() {
        invalidateDraw()
        if (held != null) return
        // It goes on from what was seen last, and not from a frame that nobody saw.
        came = false
        invalidate()
    }

    override fun DrawScope.drift() {
        val wave = hero.wave
        card?.let { drawOutline(it, colors.raised) }
        if (wave == null) return
        if (shows != wave.reflected) {
            shows = wave.reflected
            sheen.catch(wave, hero.there(HeadLeaves.toPx()), left, top, layoutDirection == LayoutDirection.Rtl)
        }
        drawIntoCanvas { sheen.draw(it.nativeCanvas, dark) }
    }

    override fun onDetach() {
        below?.remove(this)
        layer?.let { requireGraphicsContext().releaseGraphicsLayer(it) }
        layer = null
        size = Size.Zero
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        val at = coordinates.positionInRoot()
        val sees = !coordinates.boundsInWindow().isEmpty
        if (at.x == left && at.y == top && sees == seen) return
        left = at.x; top = at.y; seen = sees
        invalidate()
    }

    override fun onObservedReadsChanged() {
        if (layer != null && size != Size.Zero && held == null) reflect()
    }

    override fun ContentDrawScope.draw() {
        if (layer == null) layer = requireGraphicsContext().createGraphicsLayer()
        if (this@MirrorNode.size != size) {
            this@MirrorNode.size = size
            val outline = shape.createOutline(size, layoutDirection, this@draw)
            card = outline
            sheen.fit(Path().apply { addOutline(outline) }, size, density)
            if (held == null) reflect()
        }
        drawDrifter(this@MirrorNode) { drawLayer(layer!!) }
    }

    private fun reflect() {
        val density = requireDensity()
        val mirrored = requireLayoutDirection() == LayoutDirection.Rtl
        observeReads {
            // Out of sight nothing is read, so nothing calls for another frame either.
            val wave = hero.wave.takeIf { seen }
            wave?.reflected
            wave?.stands
            val there = if (seen) hero.there(with(density) { HeadLeaves.toPx() }) else 0f
            // With animations off the wave stands, and is reflected as it stands. Before it was drawn once there is nothing to reflect.
            if (wave != null && wave.cloth.look != null && wave.cloth.stage.height > 0f) {
                if (came || shows != wave.reflected) sheen.catch(wave, there, left, top, mirrored)
                shows = wave.reflected
            } else {
                shows = -1
                sheen.rest(look, dark, if (hero.wave == null) 1f else there)
            }
            came = true
        }
        layer!!.record(density, requireLayoutDirection(), size.toIntSize()) { if (seen) drawIntoCanvas { sheen.draw(it.nativeCanvas, dark) } }
    }
}

/** A coarse grid of light under the upper edge of a surface, and the light on that edge. */
internal class Reflection {
    private val course = Course(Lights)
    private var density = 1f
    private var width = 0f
    private var height = 0f
    private val paint = Paint().apply { isAntiAlias = false }

    /** The grid's columns, and where the surface begins there. */
    private var across = FloatArray(0)
    private var begins = FloatArray(0)

    /** Points along the upper edge with the direction into the surface. */
    private var edge = FloatArray(0)
    private var places = FloatArray(0)
    private var shades = IntArray(0)
    private var order = ShortArray(0)

    /** How much each light of the wave gives to a place, for every place, and where on the wave that place is. */
    private var shares = FloatArray(0)
    private var shared = FloatArray(4)
    private val lights = FloatArray(Lights * 3)
    private val crest = FloatArray(Lights)
    private var red = 0f
    private var green = 0f
    private var blue = 0f
    private var much = 0f

    /** Paper shows a tint sooner than a dark card shows light. */
    private var bears = 1f
    private var time = 0.0

    internal val size get() = shades.size
    internal val colors get() = shades

    /** Follows the [outline], once for every width. A surface that only grows longer keeps its upper edge. */
    fun fit(outline: Path, size: Size, density: Float) {
        val least = 2 * Edge * density
        if (size.width == width && this.density == density && min(size.height, height) > least) { height = size.height; return }
        this.density = density
        width = size.width
        height = size.height
        val measure = PathMeasure().apply { setPath(outline, true) }
        val round = List(Samples) { measure.getPosition(measure.length * it / Samples) }
        fun from(x: Float) = round.indices.minBy { hypot(round[it].x - x, round[it].y - height / 2) }
        val start = from(0f)
        val end = from(width)
        val step = if (round[(start + 2) % Samples].y < round[start].y) 1 else Samples - 1
        val upper = generateSequence(start) { (it + step) % Samples }.takeWhile { it != end }.map { round[it] }.toList()
        val margins = Margins.map { min(it * density, width / 2) }
        across = (margins + List(Inner) { Margins.last() * density + (width - 2 * Margins.last() * density) * (it + 1) / (Inner + 1) } + margins.reversed().map { width - it }).toFloatArray()
        val left = FloatArray(across.size) { i ->
            val x = across[i]
            val next = upper.indexOfFirst { it.x > x + 0.01f }.coerceAtLeast(1)
            val a = upper[next - 1]
            val b = upper[next]
            (a.y + (b.y - a.y) * if (b.x > a.x) ((x - a.x) / (b.x - a.x)).coerceIn(0f, 1f) else 0f).coerceAtLeast(0f)
        }
        // Both sides are alike.
        begins = FloatArray(across.size) { left[min(it, across.size - 1 - it)] }
        // On the long flat part a few points will do.
        val points = upper.filterIndexed { i, it -> it.y < Edge * density && (it.y > 0.05f * density || i % 6 == 0) }
        edge = FloatArray(points.size * 4)
        points.forEachIndexed { i, at ->
            val a = points[max(i - 1, 0)]
            val b = points[min(i + 1, points.size - 1)]
            val long = hypot(b.x - a.x, b.y - a.y).coerceAtLeast(0.001f)
            edge[i * 4] = at.x; edge[i * 4 + 1] = at.y
            edge[i * 4 + 2] = -(b.y - a.y) / long; edge[i * 4 + 3] = (b.x - a.x) / long
        }
        val grid = across.size * Rows
        places = FloatArray((grid + points.size * 3) * 2)
        shades = IntArray(places.size / 2)
        order = ShortArray(6 * ((across.size - 1) * (Rows - 1) + (points.size - 1) * 2))
        var i = 0
        fun join(first: Int, columns: Int, rows: Int) {
            for (column in 0 until columns - 1) for (row in 0 until rows - 1) {
                val a = first + column * rows + row
                for (corner in intArrayOf(a, a + 1, a + rows, a + 1, a + rows + 1, a + rows)) order[i++] = corner.toShort()
            }
        }
        join(0, across.size, Rows)
        join(grid, points.size, 3)
        shares = FloatArray(shades.size * Lights)
        shared = FloatArray(4)
    }

    fun forget() { width = 0f }

    /** The wave as it is now, seen from a surface at [left] and [top]. [there] is how much of it can still be seen. */
    fun catch(wave: WaveBody, there: Float, left: Float, top: Float, mirrored: Boolean) {
        val cloth = wave.cloth
        val pose = cloth.pose
        course.lay(pose, cloth.stage)
        time = pose.time
        bears = if (cloth.stage.dark) 1f else 0.55f
        for (i in 0 until Lights) {
            val u = i / (Lights - 1f)
            crest[i] = course.axis[i] / course.unit
            // A crest that comes closer sheds more.
            val q = (0.16f + 1.05f * min(course.sheen[i], 1.5f) + 0.95f * course.called[i] + 0.5f * course.touched[i]) * min(exp((crest[i] - 114f) / 44f), 1.25f)
            tone(pose, 0.1f + 0.9f * smooth((u - 0.16f) / 0.72f), max(min(course.called[i], 1f), course.touched[i] * pose.touchCalls), q, i)
        }
        // Where it lies further down than right under the headline, less of the wave reaches it.
        val far = (top - wave.top - cloth.stage.height) / density
        much = 1.12f * (0.45f + 0.55f * course.energy) * there * (1f - smooth((far - 40f) / 320f))
        lay(left - wave.left, wave.width, mirrored)
    }

    /** For where there is no wave: a light that stands still, in its colors. */
    fun rest(look: WaveLook, dark: Boolean, there: Float) {
        time = 0.0
        bears = if (dark) 1f else 0.55f
        for (i in 0 until Lights) {
            crest[i] = 118f
            val color = look.colors.at(0.25f + 0.5f * i / (Lights - 1f))
            put(color.red * 0.42f, color.green * 0.42f, color.blue * 0.42f, i)
        }
        much = there
        lay(0f, width, false)
    }

    private fun tone(pose: WavePose, along: Float, calls: Float, q: Float, i: Int) {
        val place = along * (WavePose.Steps - 1f)
        val step = place.toInt().coerceIn(0, WavePose.Steps - 2)
        fun of(channel: Int): Float {
            val from = pose.dyes[step * 3 + channel]
            val own = from + (pose.dyes[step * 3 + 3 + channel] - from) * (place - step)
            return (own + (pose.dyes[WavePose.Waiting + channel] - own) * calls) * q
        }
        put(of(0), of(1), of(2), i)
    }

    /** Purer than the wave itself, since it lies on gray. */
    private fun put(r: Float, g: Float, b: Float, i: Int) {
        val gray = 0.3f * min(r, min(g, b))
        lights[i * 3] = r - gray; lights[i * 3 + 1] = g - gray; lights[i * 3 + 2] = b - gray
    }

    private fun lay(from: Float, whole: Float, mirrored: Boolean) {
        if (whole <= 0f) return
        if (shared[0] != from || shared[1] != whole || shared[2] != (if (mirrored) 1f else 0f) || shared[3] == 0f) share(from, whole, mirrored)
        val t = time
        for (row in 0 until Rows) {
            val v = Down[row]
            val down = v * height / density
            // The wave upside down in a matt surface: pulled long, blurred, and a little uneasy.
            val slow = 0.012f * sin(down * 0.09 + t * 0.9).toFloat()
            val quick = 0.008f * sin(down * 0.21 - t * 0.7).toFloat()
            for (column in across.indices) {
                val u = place(across[column], from, whole, mirrored) + slow + quick
                val away = down - 26f - (134f - along(u)) * 0.55f
                val band = 0.78f * exp(-away * away / 882f) + 0.4f * exp(-abs(away) / 40f)
                val q = (Lit[row] + 0.27f * band * Carried[row]) * Left[row]
                place(column * Rows + row, across[column], begins[column] + (height - begins[column]) * v, q, if (down < 8f) Bright else Quiet)
            }
        }
        val grid = across.size * Rows
        for (point in 0 until edge.size / 4) {
            val at = point * 4
            val up = (1f - edge[at + 1] / density / Edge).coerceIn(0f, 1f)
            val q = 0.5f * (0.06f + 0.94f * up * up) * min(up * 4f, 1f)
            for (row in 0..2) {
                val i = grid + point * 3 + row
                val inside = row * 0.8f * density
                place(i, edge[at] + edge[at + 2] * inside, edge[at + 1] + edge[at + 3] * inside, if (row == 1) q else 0f, Bright)
            }
        }
    }

    private fun place(x: Float, from: Float, whole: Float, mirrored: Boolean) = ((x + from) / whole).let { if (mirrored) 1f - it else it }

    private fun along(u: Float): Float {
        val at = u.coerceIn(0f, 1f) * (Lights - 1f)
        val i = min(at.toInt(), Lights - 2)
        return crest[i] + (crest[i + 1] - crest[i]) * (at - i)
    }

    /** The further down a place lies, the wider the part of the wave that it sees. */
    private fun share(from: Float, whole: Float, mirrored: Boolean) {
        shared[0] = from; shared[1] = whole; shared[2] = if (mirrored) 1f else 0f; shared[3] = 1f
        fun of(i: Int, x: Float, reach: Float) {
            val u = place(x, from, whole, mirrored)
            var all = 0f
            for (k in 0 until Lights) all += bell((k / (Lights - 1f) - u) / reach).also { shares[i * Lights + k] = it }
            for (k in 0 until Lights) shares[i * Lights + k] /= max(all, 0.001f)
        }
        for (column in across.indices) for (row in 0 until Rows) of(column * Rows + row, across[column], 0.1f + 0.12f * Down[row])
        for (point in 0 until edge.size / 4) for (row in 0..2) of(across.size * Rows + point * 3 + row, edge[point * 4], 0.09f)
    }

    private fun gather(i: Int) {
        red = 0f; green = 0f; blue = 0f
        for (k in 0 until Lights) {
            val share = shares[i * Lights + k]
            red += lights[k * 3] * share; green += lights[k * 3 + 1] * share; blue += lights[k * 3 + 2] * share
        }
    }

    /** Gray words lie on it, so its light never goes beyond [most]. */
    private fun place(i: Int, x: Float, y: Float, q: Float, most: Float) {
        places[i * 2] = x
        places[i * 2 + 1] = y
        // The lower end and both sides of the edge are always dark.
        if (q == 0f) { shades[i] = 0; return }
        gather(i)
        var r = full(red * much) * q
        var g = full(green * much) * q
        var b = full(blue * much) * q
        val seen = (0.25f * r + 0.67f * g + 0.08f * b) / (most * bears)
        val held = 1f / sqrt(1f + seen * seen)
        r *= held; g *= held; b *= held
        val top = max(r, max(g, b))
        shades[i] = if (top < 0.0005f) 0 else ((top * 255f + 0.5f).toInt() shl 24) or ((r / top * 255f).toInt() shl 16) or ((g / top * 255f).toInt() shl 8) or (b / top * 255f).toInt()
    }

    private fun full(x: Float) = 1f - exp(-x * 1.25f)

    /** Light adds up. On paper it is a soft tint. */
    fun draw(canvas: Canvas, dark: Boolean) {
        if (much <= 0f || shades.isEmpty()) return
        if (paint.shader == null) paint.shader = Ribbon.Grain
        paint.blendMode = if (dark) BlendMode.PLUS else BlendMode.SRC_OVER
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, places.size, places, 0, places, 0, shades, 0, order, 0, order.size, paint)
    }

    private companion object {
        const val Lights = 13

        /** The most light behind words, and above them, where the edge is. */
        const val Quiet = 0.1f
        const val Bright = 0.24f
        const val Samples = 288
        const val Inner = 13

        /** So many dp down the sides the edge still catches light. */
        const val Edge = 60f

        /** Columns in the corners, in dp from the side. */
        val Margins = listOf(0f, 0.5f, 1.5f, 3f, 5.5f, 9f, 14f, 22f, 34f)
        val Down = floatArrayOf(0f, 0.07f, 0.15f, 0.24f, 0.34f, 0.45f, 0.57f, 0.7f, 0.84f, 1f)
        val Rows = Down.size

        /** What of the light is the same at any time, for every row: its own, how much of the wave it carries, and how much is left so far down. */
        val Lit = FloatArray(Rows) { 0.13f * exp(-Down[it] * 2f) }
        val Carried = FloatArray(Rows) { exp(-Down[it] * 1.1f) }
        val Left = FloatArray(Rows) { 1f - smooth((Down[it] - 0.55f) / 0.45f) }
    }
}
