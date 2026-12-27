package dev.mako.vita.code.ui.strand

import android.graphics.BlendMode
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.ui.theme.VitaColors
import kotlin.math.exp
import kotlin.math.sqrt

/** The room strands run in and the moment they are drawn. Kept and changed, so that no frame makes a new one. */
class StrandStage {
    var width = 0f
    var height = 0f

    /** Pixels to a dp. */
    var dp = 1f

    /** Seconds that have flowed. It stands still while the strands sleep. */
    var time = 0f
    var dark = true

    /** What strands brighten towards where they catch the light. */
    var crest = Color.White

    fun paint(colors: VitaColors) {
        dark = colors.dark
        crest = if (colors.dark) Color.White else InkCrest
    }

    /** Right-to-left. Forms never ask: they run from the start, and the mesh turns them round. */
    var mirrored = false
}

/** On a light ground strands darken where they catch the light, like ink. */
private val InkCrest = Color(0xFF123A6B)

/** One strand as a form lays it: where it runs, point by point, and how strongly it shines. */
class StrandLine internal constructor(val points: Int) {
    val x = FloatArray(points)
    val y = FloatArray(points)

    /** From -1, turned away, to 1, turned to the light. */
    val near = FloatArray(points)

    /** A spark that passes through, from 0 to 1. */
    val flash = FloatArray(points)

    /** How much of it is seen here, from 0 to 1. Every end that does not leave the picture goes to 0. */
    val veil = FloatArray(points)
    val red = FloatArray(points)
    val green = FloatArray(points)
    val blue = FloatArray(points)

    /** The line itself: half its width in pixels, its strength, and how far it goes to the crest color. */
    var reach = 0f
    var alpha = 0f
    var white = 0f

    /** Soft light around it, and a bright thread in it. Only leading strands have them. */
    var glowReach = 0f
    var glow = 0f
    var coreReach = 0f
    var core = 0f
    var coreWhite = 0f

    fun rest() {
        near.fill(1f)
        flash.fill(0f)
        veil.fill(1f)
        reach = 0f; alpha = 0f; white = 0f
        glowReach = 0f; glow = 0f
        coreReach = 0f; core = 0f; coreWhite = 0f
    }

    fun paint(i: Int, color: Color) {
        red[i] = color.red
        green[i] = color.green
        blue[i] = color.blue
    }

    /** Becomes what lies [share] of the way from [from] to this line. */
    internal fun comeFrom(from: StrandLine, share: Float) {
        fun between(a: FloatArray, b: FloatArray) { for (i in 0 until points) b[i] = a[i] + (b[i] - a[i]) * share }
        fun of(a: Float, b: Float) = a + (b - a) * share
        between(from.x, x); between(from.y, y); between(from.near, near); between(from.flash, flash); between(from.veil, veil)
        between(from.red, red); between(from.green, green); between(from.blue, blue)
        reach = of(from.reach, reach); alpha = of(from.alpha, alpha); white = of(from.white, white)
        glowReach = of(from.glowReach, glowReach); glow = of(from.glow, glow)
        coreReach = of(from.coreReach, coreReach); core = of(from.core, core); coreWhite = of(from.coreWhite, coreWhite)
    }
}

/**
 * Where strands run: a pure function of place, strand and time. The same stage gives the same lines, and
 * whatever a form measures is given to it before it is drawn.
 */
abstract class StrandForm {
    /** Bundles that lie behind each other, the last one farthest away. */
    open val families: Int get() = 1

    abstract fun strands(family: Int): Int

    /** Works out once what all strands of a family share. Called before their [lay]. */
    open fun gather(family: Int, points: Int, stage: StrandStage) = Unit

    /** Lays one strand. The line comes at rest: unseen, facing the light, without a color. */
    abstract fun lay(line: StrandLine, family: Int, strand: Int, stage: StrandStage)
}

/** One form on its way into another. Both have to have the same strands. */
class Between(points: Int) : StrandForm() {
    lateinit var from: StrandForm
    lateinit var to: StrandForm

    /** How far it is on the way, from 0 to 1. */
    var share = 0f
    private val before = StrandLine(points)

    override val families get() = to.families
    override fun strands(family: Int) = to.strands(family)

    override fun gather(family: Int, points: Int, stage: StrandStage) {
        if (share < 1f) from.gather(family, points, stage)
        if (share > 0f) to.gather(family, points, stage)
    }

    override fun lay(line: StrandLine, family: Int, strand: Int, stage: StrandStage) {
        if (share <= 0f) return from.lay(line, family, strand, stage)
        to.lay(line, family, strand, stage)
        if (share >= 1f) return
        before.rest()
        from.lay(before, family, strand, stage)
        line.comeFrom(before, share)
    }
}

/**
 * Fine strands as one mesh of triangles.
 *
 * A strand is a strip that is brightest along its middle and clear at both edges, which gives soft light and
 * smooth lines without a stroke, a blur or a path. All of them go to the renderer in a single call.
 */
class Strands(val points: Int = Points) {
    private var room = 0
    private var vertices = FloatArray(0)
    private var shades = IntArray(0)
    private var order = ShortArray(0)
    private val paint = Paint().apply { isAntiAlias = false }
    private val line = StrandLine(points)
    private var at = 0

    /** Vertices the last form took. */
    internal val size get() = at
    internal val places get() = vertices
    internal val colors get() = shades

    fun draw(canvas: Canvas, form: StrandForm, stage: StrandStage) {
        build(form, stage)
        if (at == 0) return
        // Crossing strands add up like light. On white they lie over each other like ink.
        paint.blendMode = if (stage.dark) BlendMode.PLUS else BlendMode.SRC_OVER
        canvas.drawVertices(Canvas.VertexMode.TRIANGLES, at * 2, vertices, 0, null, 0, shades, 0, order, 0, at / (points * 3) * (points - 1) * 12, paint)
    }

    internal fun build(form: StrandForm, stage: StrandStage) {
        at = 0
        for (family in form.families - 1 downTo 0) {
            form.gather(family, points, stage)
            for (strand in form.strands(family) - 1 downTo 0) {
                line.rest()
                form.lay(line, family, strand, stage)
                if (stage.mirrored) for (i in 0 until points) line.x[i] = stage.width - line.x[i]
                if (line.glow > 0f) strip(line.glowReach, line.glow, 0f, stage)
                if (line.alpha > 0f) strip(line.reach, line.alpha, line.white, stage)
                if (line.core > 0f) strip(line.coreReach, line.core, line.coreWhite, stage)
            }
        }
    }

    private fun makeRoom() {
        val rows = at / (points * 3) + 1
        if (rows <= room) return
        room = maxOf(rows, room * 2, 32)
        check(room * points * 3 <= 65_536) { "Too many strands for one mesh" }
        vertices = vertices.copyOf(room * points * 6)
        shades = shades.copyOf(room * points * 3)
        order = ShortArray(room * (points - 1) * 12)
        var i = 0
        for (row in 0 until room) for (point in 0 until points - 1) {
            val a = (row * points + point) * 3
            val b = a + 3
            for (side in 0..1) {
                order[i++] = (a + side).toShort(); order[i++] = (a + side + 1).toShort(); order[i++] = (b + side).toShort()
                order[i++] = (a + side + 1).toShort(); order[i++] = (b + side + 1).toShort(); order[i++] = (b + side).toShort()
            }
        }
    }

    /** Lays one strip along the points: [reach] to each side, [alpha] in the middle, [white] towards the crest color. */
    private fun strip(reach: Float, alpha: Float, white: Float, stage: StrandStage) {
        makeRoom()
        val xs = line.x
        val ys = line.y
        val red = stage.crest.red
        val green = stage.crest.green
        val blue = stage.crest.blue
        for (i in 0 until points) {
            val before = if (i == 0) 0 else i - 1
            val after = if (i == points - 1) i else i + 1
            val dx = xs[after] - xs[before]
            val dy = ys[after] - ys[before]
            val length = sqrt(dx * dx + dy * dy).coerceAtLeast(0.001f)
            val nx = -dy / length * reach
            val ny = dx / length * reach
            val v = at * 2
            vertices[v] = xs[i] + nx; vertices[v + 1] = ys[i] + ny
            vertices[v + 2] = xs[i]; vertices[v + 3] = ys[i]
            vertices[v + 4] = xs[i] - nx; vertices[v + 5] = ys[i] - ny
            val lit = (0.5f + 0.5f * line.near[i]).coerceIn(0f, 1f)
            val spark = line.flash[i]
            val shine = (white * (0.25f + 0.75f * lit * lit) + spark * 0.8f).coerceIn(0f, 1f)
            val rgb = pack(
                line.red[i] + (red - line.red[i]) * shine,
                line.green[i] + (green - line.green[i]) * shine,
                line.blue[i] + (blue - line.blue[i]) * shine,
            )
            val a = (alpha * (0.5f + 0.5f * lit) * (1f + spark) * line.veil[i]).coerceIn(0f, 1f)
            shades[at] = rgb
            shades[at + 1] = rgb or ((a * 255f).toInt() shl 24)
            shades[at + 2] = rgb
            at += 3
        }
    }

    private fun pack(red: Float, green: Float, blue: Float) = ((red * 255f).toInt() shl 16) or ((green * 255f).toInt() shl 8) or (blue * 255f).toInt()

    companion object {
        const val Points = 84
    }
}

/** A soft hill around 0. */
internal fun bell(x: Float) = exp(-x * x)

/** From 0 to 1 without a corner at either end. */
internal fun smooth(value: Float): Float {
    val t = value.coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}
