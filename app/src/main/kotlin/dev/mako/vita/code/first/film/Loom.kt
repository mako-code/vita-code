package dev.mako.vita.code.first.film

import android.graphics.Canvas
import dev.mako.vita.code.ui.light.Dye
import dev.mako.vita.code.ui.light.FlyingWave
import dev.mako.vita.code.ui.light.Strips
import dev.mako.vita.code.ui.light.WaveThreads
import dev.mako.vita.code.ui.light.ease
import dev.mako.vita.code.ui.light.mix
import dev.mako.vita.code.ui.light.soft
import dev.mako.vita.code.ui.theme.VitaColors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Draws the lines of code, and draws each of them out into the thread of the wave that it becomes. */
internal class Loom {
    private val strips = Strips(Computers.lines.size, Columns, Across.size)
    private val threads = WaveThreads()
    private val weaves = Computers.lines.map(::Weave)
    private val xs = FloatArray(Columns)
    private val ys = FloatArray(Columns)
    private val sizes = FloatArray(Columns)
    private val shares = FloatArray(Columns)
    private val fronts = FloatArray(Columns)
    private val seen = FloatArray(Columns)
    private val ink = Dye()

    /** Where the corners of one line lie along it. Between two words there are two that only fill once the line is a thread. */
    private class Weave(val line: CodeLine) {
        val x = FloatArray(Columns)
        val cap = FloatArray(Columns)
        val gap = BooleanArray(Columns)
        val tone = FloatArray(Columns)

        init {
            val words = line.words
            val inner = Columns - words.size * Caps.size * 2 - (words.size - 1) * 2
            var left = inner
            var at = 0
            words.forEachIndexed { n, word ->
                val long = word.to - word.from
                val many = if (n == words.lastIndex) left else (inner * long / words.sumOf { (it.to - it.from).toDouble() }.toFloat()).toInt().also { left -= it }
                fun put(place: Float, high: Float, between: Boolean = false) { x[at] = place; cap[at] = high; gap[at] = between; tone[at] = word.tone; at++ }
                if (n > 0) put(word.from, Caps[0].second, true)
                for ((from, high) in Caps) put(word.from + from, high)
                for (i in 1..many) put(word.from + Round + (long - 2 * Round) * i / (many + 1), 1f)
                for ((from, high) in Caps.reversed()) put(word.to - from, high)
                if (n < words.lastIndex) put(word.to, Caps[0].second, true)
            }
        }
    }

    fun draw(canvas: Canvas, moment: FilmMoment, room: Room, colors: VitaColors, wave: FlyingWave, dyes: FloatArray, flight: Flight) {
        threads.lay(wave.pose, wave.stage)
        strips.begin()
        for (n in weaves.indices) lay(n, moment, room, colors, dyes, flight)
        strips.draw(canvas, colors.dark)
    }

    private fun lay(n: Int, moment: FilmMoment, room: Room, colors: VitaColors, dyes: FloatArray, flight: Flight) {
        val weave = weaves[n]
        val line = weave.line
        val written = line.written(moment.written)
        val computer = Computers.all[line.computer]
        val size = room.size(computer, moment)
        val left = room.x(computer, line.left, moment)
        val y = room.y(computer, line.top, moment)
        // The upper ones come loose first.
        val late = (n * 7 % 22) / 21f * Later
        val pull = ((moment.pulled - late) / (1f - Later)).coerceIn(0f, 1f)
        val thread = n * 5 % WaveThreads.Many
        threads.take(thread)
        for (i in 0 until Columns) {
            val x = weave.x[i].coerceAtMost(max(written, 0f))
            val u = weave.x[i] / line.long
            // The end that is nearest to the eye goes ahead and takes the rest along.
            val share = ease(pull * (1f + Trail) - (1f - u) * Trail)
            xs[i] = left + x * size
            ys[i] = y
            shares[i] = share
            sizes[i] = size
            seen[i] = 1f
            fronts[i] = 1f
            if (share > 0f) {
                threads.find(u)
                flight.find(u, threads.y)
                xs[i] = mix(xs[i], flight.x, share)
                ys[i] = mix(ys[i], flight.y, share)
                sizes[i] = flight.size
                fronts[i] = threads.front
                val low = threads.y / flight.tall
                seen[i] = 1f - soft((low - 0.52f) / 0.15f)
            }
        }
        val hue = WaveThreads.hue(thread)
        var nx = 0f
        var ny = 1f
        for (i in 0 until Columns) {
            val from = max(i - 2, 0)
            val to = minOf(i + 2, Columns - 1)
            val dx = xs[to] - xs[from]
            val dy = ys[to] - ys[from]
            val length = sqrt(dx * dx + dy * dy)
            if (length > 0.5f) { nx = -dy / length; ny = dx / length }
            val share = shares[i]
            val along = weave.x[i] / line.long
            val front = fronts[i]
            val tone = weave.tone[i]
            if (tone < 0f) ink.set(colors.muted) else { ink.set(colors.ink); ink.toward(dyes, tone, 1f) }
            ink.toward(dyes, 0.1f + 0.55f * along + hue + 0.1f * (2f * front - 1f), share)
            val block = High * size * mix(weave.cap[i], 1f, share)
            val fine = max((1.8f - 1.2f * front) * room.dp * sizes[i], 1.1f) * 3.3f
            val strong = mix(if (tone < 0f) 0.75f else 0.95f, (0.1f + 0.62f * front * front) * seen[i], share) * (1f - 2.6f * share * (1f - share) * (1f - along)) *
                mix(1f, soft((1f - along) / 0.14f), min(share * 4f, 1f)) * moment.code * (if (written < 0f) 0f else 1f) * if (weave.gap[i]) share else 1f
            // A bar with crisp edges becomes a fine line with a breath of light around it.
            for (row in Across.indices) {
                val crisp = Across[row].let { if (it <= -1f) -block - 1f else if (it >= 1f) block + 1f else it / 0.5f * block }
                val reach = mix(crisp.coerceIn(-block - 1f, block + 1f), Across[row] * fine, share)
                val light = if (row == 0 || row == Across.lastIndex) 0f else mix(1f, Lights[row], share)
                strips.put(xs[i] + nx * reach, ys[i] + ny * reach, ink.red, ink.green, ink.blue, strong * light)
            }
        }
    }

    private companion object {
        const val Columns = 100
        const val High = 3.1f
        const val Round = 2.6f
        const val Later = 0.36f
        const val Trail = 1.1f

        /** How high a word is so far from its end. */
        val Caps = listOf(0f to 0.36f, 0.5f to 0.7f, 1.3f to 0.92f, Round to 1f)
        val Across = floatArrayOf(-1f, -0.5f, -0.24f, 0f, 0.24f, 0.5f, 1f)
        val Lights = floatArrayOf(0f, 0.09f, 0.54f, 1f, 0.54f, 0.09f, 0f)
    }
}
