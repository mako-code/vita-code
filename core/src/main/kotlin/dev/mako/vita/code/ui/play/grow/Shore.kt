package dev.mako.vita.code.ui.play.grow

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.ui.play.smooth
import dev.mako.vita.code.ui.strand.light
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveColors
import dev.mako.vita.code.ui.theme.ink
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The wave’s light made legible on a page. */
val growthInk: Color
    @Composable get() = if (Vita.colors.dark) lerp(Vita.light.body, Vita.light.crest, 0.4f) else Vita.light.body.ink(0.15f)

/** The threads under a pet. The light ends where this level has reached. */
class Shore(private val wave: WaveColors, quiet: Int) {
    private val resting = lerp(Color(quiet), wave.body, 0.55f).toArgb()
    private val threads = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var width = 0f
    private var height = 0f
    private lateinit var light: LinearGradient
    private lateinit var glow: LinearGradient
    private val move = Matrix()

    private fun crest(at: Float) = sin(at * 7.6f - 3.8f) * -0.18f

    private fun weave(wide: Float, high: Float) {
        width = wide
        height = high
        light = LinearGradient(0f, 0f, width, 0f, wave.stops.map { it.toArgb() }.toIntArray(), null, Shader.TileMode.CLAMP)
        val bright = wave.light.toArgb()
        glow = LinearGradient(-Glow * width, 0f, Glow * width, 0f, intArrayOf(bright and 0xFFFFFF, bright, bright and 0xFFFFFF), null, Shader.TileMode.CLAMP)
        threads.rewind()
        val steps = (width / 4f).toInt().coerceIn(24, 96)
        for (i in -5..5) {
            for (step in 0..steps) {
                val at = step.toFloat() / steps
                val y = height * (crest(at) + i * 0.046f * sin(at * 9f + i * 0.18f))
                if (step == 0) threads.moveTo(0f, y) else threads.lineTo(width * at, y)
            }
        }
    }

    /** Origin at the left end of the edge, with half the height above and half below. */
    fun draw(canvas: Canvas, wide: Float, high: Float, progress: Float, rtl: Boolean) {
        strands(canvas, wide, high, progress, rtl)
        if (progress > 0f) point(canvas)
    }

    private var radius = 0f

    /** Where the two points are, how large, and how much of them can be seen. */
    private val points = FloatArray(8)

    private fun x(part: Float) = radius + (width - 2f * radius) * part.coerceIn(0f, 1f)

    private fun point(which: Int, part: Float, size: Float, seen: Float, rtl: Boolean) {
        val x = x(part)
        points[which * 4] = if (rtl) width - x else x
        points[which * 4 + 1] = height * crest(part.coerceIn(0f, 1f))
        points[which * 4 + 2] = size
        points[which * 4 + 3] = seen
    }

    /** The threads, lit as far as [progress]. */
    fun strands(canvas: Canvas, wide: Float, high: Float, progress: Float, rtl: Boolean) {
        val part = progress.coerceIn(0f, 1f)
        on(canvas, wide, high, rtl) {
            rest(canvas, if (part > 0f) 1f else 0f)
            if (part > 0f) lit(canvas, 0f, x(part))
        }
        point(0, part, 1f, 1f, rtl)
        point(1, 0f, 0f, 0f, rtl)
    }

    /** The threads as [climb] has them now. */
    fun strands(canvas: Canvas, wide: Float, high: Float, climb: Climb, rtl: Boolean) {
        val shine = climb.shine
        on(canvas, wide, high, rtl) {
            rest(canvas, climb.awake)
            if (shine < 0f) { if (climb.at > 0f) lit(canvas, 0f, x(climb.at)) } else {
                val front = front(shine)
                lit(canvas, front.coerceAtLeast(0f), x(1f))
                if (climb.anew > 0f) lit(canvas, 0f, min(x(climb.anew), front))
                shines(canvas, front)
            }
        }
        // The shine takes the old point with it.
        val gone = if (shine < 0f) 0f else smooth(shine, 0.7f, 0.95f)
        point(0, climb.at, climb.point * (1f + 0.7f * gone), 1f - gone, rtl)
        if (shine < 0f) point(1, 0f, 0f, 0f, rtl) else point(1, climb.anew, climb.anewPoint, 1f, rtl)
    }

    /** It comes from beyond the one end and goes beyond the other. */
    private fun front(shine: Float) = (shine * (1f + 2f * Glow) - Glow) * width

    private inline fun on(canvas: Canvas, wide: Float, high: Float, rtl: Boolean, draw: () -> Unit) {
        if (wide <= 0f || high <= 0f) return
        if (width != wide || height != high) weave(wide, high)
        radius = minOf(height * 0.075f, width / 2f)
        canvas.save()
        if (rtl) canvas.scale(-1f, 1f, width / 2f, 0f)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (height * 0.017f).coerceAtLeast(1f)
        draw()
        canvas.restore()
    }

    private fun rest(canvas: Canvas, awake: Float) {
        paint.color = resting
        paint.alpha = 38 + (38 * awake).roundToInt()
        canvas.drawPath(threads, paint)
    }

    private fun lit(canvas: Canvas, from: Float, to: Float) {
        if (to <= from) return
        canvas.save()
        canvas.clipRect(from, -height, to, height)
        paint.shader = light
        paint.alpha = 192
        canvas.drawPath(threads, paint)
        canvas.restore()
        paint.shader = null
    }

    private fun shines(canvas: Canvas, front: Float) {
        val reach = Glow * width
        canvas.save()
        canvas.clipRect(front - reach, -height, front + reach, height)
        move.setTranslate(front, 0f)
        glow.setLocalMatrix(move)
        paint.shader = glow
        paint.alpha = 255
        paint.strokeWidth *= 1.8f
        canvas.drawPath(threads, paint)
        canvas.restore()
        paint.shader = null
    }

    /** At the very front, even when a tail crosses the wave. */
    fun point(canvas: Canvas) {
        paint.style = Paint.Style.FILL
        for (which in 0..1) {
            val size = points[which * 4 + 2] * radius
            val seen = points[which * 4 + 3]
            if (size <= 0f || seen <= 0f) continue
            paint.color = wave.body.toArgb()
            paint.alpha = (52 * seen).roundToInt()
            canvas.drawCircle(points[which * 4], points[which * 4 + 1], size * 2.4f, paint)
            paint.color = wave.light.toArgb()
            paint.alpha = (paint.alpha * seen).roundToInt()
            canvas.drawCircle(points[which * 4], points[which * 4 + 1], size, paint)
        }
    }

    private companion object {
        /** So far the shine reaches to each side, as a share of the line. */
        const val Glow = 0.16f
    }
}
