package dev.mako.vita.code.first.film

import android.graphics.Canvas
import androidx.compose.ui.geometry.Size
import dev.mako.vita.code.ui.light.Dye
import dev.mako.vita.code.ui.light.Strips
import dev.mako.vita.code.ui.light.hill
import dev.mako.vita.code.ui.light.mix
import dev.mako.vita.code.ui.light.soft
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.theme.VitaColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Light that leaves both ends of the wave and runs round the edge of the screen: down to the thumb, and faintly over the top. */
internal class EdgeLight {
    private val strips = Strips(4, Columns, Across.size)
    private val ink = Dye()

    fun draw(canvas: Canvas, moment: FilmMoment, places: FilmPlaces, screen: Size, dp: Float, colors: VitaColors, dyes: FloatArray) {
        val from = places.wave.top + places.wave.height * Flight.Middle
        strips.begin()
        for (side in 0..1) for (down in 0..1) {
            val long = if (down == 1) screen.height - from else from
            val corner = places.corner.coerceIn(24 * dp, minOf(long, screen.width / 2).coerceAtLeast(24 * dp))
            val straight = long - corner
            val round = corner * PI.toFloat() / 2f
            val flat = screen.width / 2 - corner
            val whole = straight + round + flat
            for (i in 0 until Columns) {
                val s = i / (Columns - 1f)
                val way = s * whole
                // Along the side, round the corner, along the end. x and y count from the corner of the screen, nx and ny point inwards.
                val x: Float; val y: Float; val nx: Float; val ny: Float
                if (way <= straight) { x = 0f; y = long - way; nx = 1f; ny = 0f }
                else if (way < straight + round) {
                    val angle = (way - straight) / corner
                    nx = cos(angle); ny = sin(angle)
                    x = corner - nx * corner; y = corner - ny * corner
                } else { x = way - straight - round + corner; y = 0f; nx = 0f; ny = 1f }
                for (row in Across.indices) {
                    // The farther from the edge, the later and softer it comes, so that its head is round.
                    val deep = Across[row] * dp / whole
                    val before = moment.edge * 1.16f - s - deep * 1.6f
                    val head = if (before < 0f) hill(before / (0.012f + deep * 1.3f)) else hill(before / 0.13f)
                    val rest = 1f - soft((moment.edge - 0.93f) / 0.07f) * 0.45f
                    val lit = 0.32f * soft(before / 0.1f + 0.1f) + 0.85f * head * rest
                    val strong = lit * soft(s / 0.06f) * moment.edgeLight * if (down == 1) 1f else 0.45f
                    ink.toward(dyes, mix(if (side == 0) 0.05f else 0.95f, 0.5f, s * 0.8f), 1f)
                    val table = WavePose.Light
                    ink.red = mix(ink.red, dyes[table], head * 0.75f)
                    ink.green = mix(ink.green, dyes[table + 1], head * 0.75f)
                    ink.blue = mix(ink.blue, dyes[table + 2], head * 0.75f)
                    val inwards = minOf(Across[row] * dp, corner)
                    val px = x + nx * inwards
                    val py = y + ny * inwards
                    strips.put(if (side == 0) px else screen.width - px, if (down == 1) screen.height - py else py, ink.red, ink.green, ink.blue, strong * Lights[row])
                }
            }
        }
        strips.draw(canvas, colors.dark)
    }

    private companion object {
        const val Columns = 160

        /** Lines of light in dp from the edge, and how bright each is. */
        val Across = floatArrayOf(0f, 1.6f, 3.4f, 8f, 18f, 44f)
        val Lights = floatArrayOf(1f, 1f, 0.4f, 0.2f, 0.09f, 0f)
    }
}
