package dev.mako.vita.code.first.film

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.light.FlyingWave
import dev.mako.vita.code.ui.light.drawComputer
import dev.mako.vita.code.ui.light.mix
import dev.mako.vita.code.ui.strand.StrandLight
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveLook

/** The one computer that is there once it is connected: where its screen is, how much of a laptop it is, and how much of it can be seen. */
internal class MetComputer(var screen: Rect = Rect.Zero, var laptop: Float = 1f, var seen: Float = 0f)

/** Draws one moment of the film, or of the time when the first computer is there, with the [wave] that goes on through all of the first start. It keeps nothing from one frame to the next but the room it draws in. */
internal class FilmPicture(private val wave: FlyingWave) {
    private val room = Room()
    private val flight = Flight()
    private val loom = Loom()
    private val edge = EdgeLight()
    private val glows = List(Computers.all.size) { StrandLight() }
    private val dyes = FloatArray(WavePose.Dyes)

    fun DrawScope.film(moment: FilmMoment, on: FilmPlaces, colors: VitaColors, look: WaveLook, met: MetComputer? = null) {
        if (on.wave.width <= 0f) return
        // From right to left the whole film is seen in a mirror, as the wave is.
        val mirrored = layoutDirection == LayoutDirection.Rtl
        val places = if (mirrored) on.copy(wave = Rect(size.width - on.wave.right, on.wave.top, size.width - on.wave.left, on.wave.bottom)) else on
        WavePose.dye(look.colors, dyes)
        room.lay(places, density)
        flight.lay(moment, places, size, met?.screen?.center?.let { if (mirrored) Offset(size.width - it.x, it.y) else it })
        wave.place(flight.wide, flight.tall, density)
        if (met != null) {
            with(glows[0]) { draw(look.colors.at(0.3f), met.screen.center.x / size.width, met.screen.center.y / size.height, met.screen.width * 0.95f / size.width, met.screen.height * 1.1f / size.height, met.seen * if (colors.dark) 0.13f else 0.1f) }
            drawComputer(met.screen, met.laptop, met.seen, colors)
        }
        scale(if (mirrored) -1f else 1f, 1f) {
            if (moment.computers > 0f) computers(moment, colors, look)
            if (moment.code > 0f) drawIntoCanvas { loom.draw(it.nativeCanvas, moment, room, colors, wave, dyes, flight) }
            if (moment.caret > 0f && moment.code > 0f) carets(moment, colors)
            if (moment.wave > 0f) drawIntoCanvas { wave.draw(it.nativeCanvas, flight.matrix, moment.wave) }
            if (moment.edgeLight > 0f) drawIntoCanvas { edge.draw(it.nativeCanvas, moment, places, size, density, colors, dyes) }
        }
        if (moment.pill > 0f && moment.button < 1f) pill(moment, places, colors)
    }

    private fun DrawScope.computers(moment: FilmMoment, colors: VitaColors, look: WaveLook) {
        val all = Computers.all
        for (i in all.indices.reversed()) {
            val computer = all[i]
            val s = room.size(computer, moment)
            val wide = computer.wide * s
            val high = computer.high * s
            val left = room.x(computer, -computer.wide / 2, moment)
            val top = room.y(computer, -computer.high / 2, moment)
            val seen = moment.computers
            with(glows[i]) { draw(look.colors.at(0.2f + 0.3f * i), (left + wide / 2) / size.width, (top + high / 2) / size.height, wide * 0.95f / size.width, high * 1.1f / size.height, seen * if (colors.dark) 0.13f else 0.1f) }
            drawComputer(Rect(left, top, left + wide, top + high), if (computer.laptop) 1f else 0f, seen, colors)
        }
    }

    /** One on each computer, at the end of what it has written. */
    private fun DrawScope.carets(moment: FilmMoment, colors: VitaColors) {
        for (i in Computers.all.indices) {
            val line = Computers.lines.lastOrNull { it.computer == i && it.begins <= moment.written } ?: if (i == 0) Computers.lines[0] else continue
            val computer = Computers.all[i]
            val s = room.size(computer, moment)
            val x = room.x(computer, line.left + maxOf(line.written(moment.written), 0f) + if (moment.written < line.begins) 0f else 3.5f, moment)
            val y = room.y(computer, line.top, moment)
            drawRoundRect(colors.accent, Offset(x, y - 6.8f * s), Size(maxOf(2.6f * s, 1.dp.toPx()), 13.6f * s), CornerRadius(1f * s), alpha = moment.caret)
        }
    }

    /** Where the caret stands before anything is written, on a screen [across] pixels wide. */
    fun caret(on: FilmPlaces, density: Float, across: Float, mirrored: Boolean): Rect? {
        if (on.wave.width <= 0f) return null
        room.lay(if (mirrored) on.copy(wave = Rect(across - on.wave.right, on.wave.top, across - on.wave.left, on.wave.bottom)) else on, density)
        Film.at(Film.CaretThere, first)
        val computer = Computers.all[0]
        val s = room.size(computer, first)
        val left = room.x(computer, Computers.lines[0].left, first)
        val top = room.y(computer, Computers.lines[0].top, first) - 6.8f * s
        val wide = maxOf(2.6f * s, density)
        return if (mirrored) Rect(across - left - wide, top, across - left, top + 13.6f * s) else Rect(left, top, left + wide, top + 13.6f * s)
    }

    private val first = FilmMoment()

    private fun DrawScope.pill(moment: FilmMoment, places: FilmPlaces, colors: VitaColors) {
        val share = moment.grown
        val button = places.button
        val wide = 108.dp.toPx() * moment.pill
        val high = 4.dp.toPx()
        val top = size.height - places.foot.coerceAtLeast(20.dp.toPx()) / 2 - high / 2
        val left = mix(size.width / 2 - wide / 2, button.left, share)
        val right = mix(size.width / 2 + wide / 2, button.right, share)
        // It rises first and spreads on the way.
        val from = mix(top, button.top, share)
        val to = mix(top + high, button.bottom, share)
        drawRoundRect(colors.accent, Offset(left, from), Size(right - left, to - from), CornerRadius(minOf(mix(high / 2, 18.dp.toPx(), share), (to - from) / 2)), alpha = moment.pill)
    }
}
