package dev.mako.vita.code.first.film

import android.graphics.Matrix
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import dev.mako.vita.code.ui.light.ease
import dev.mako.vita.code.ui.light.mix
import kotlin.math.exp
import kotlin.math.sqrt

/** What the film has to know of the screen it runs on: where the wave and the button of the first page are, and how round its corners. */
data class FilmPlaces(val wave: Rect = Rect.Zero, val button: Rect = Rect.Zero, val corner: Float = 0f, val foot: Float = 0f)

/** The dark room with the three computers in it, as large as the screen allows. */
internal class Room {
    var dp = 1f
        private set
    private var scale = 1f
    private var middle = Offset.Zero
    private val first = Computers.lines[0]

    fun lay(places: FilmPlaces, density: Float) {
        dp = density
        // Drawn for a screen of 411 by 891 dp.
        scale = density * minOf(places.wave.width / (411f * density), places.wave.height / (440f * density)).coerceIn(0.5f, 2f)
        middle = Offset(places.wave.center.x, places.wave.top + places.wave.height * 0.66f)
    }

    fun size(computer: Computer, moment: FilmMoment) = computer.size(exp(moment.near)) * scale

    /** The look begins at the first letter, goes along with the first line, and then takes in all of it. */
    private fun eyeX(moment: FilmMoment) = (first.left + 4f + 50f * ease((moment.written - 0.4f) / 1.3f)) * (1f - moment.whole)
    private fun eyeY(moment: FilmMoment) = (Computers.all[0].y + first.top + 6f) * (1f - moment.whole)

    fun x(computer: Computer, x: Float, moment: FilmMoment) = middle.x + (computer.x + x - eyeX(moment)) * size(computer, moment)
    fun y(computer: Computer, y: Float, moment: FilmMoment) = middle.y + (computer.y + y - eyeY(moment)) * size(computer, moment)
}

/**
 * How the wave lies in the room. It is flat, and given by its two ends: where each is on the screen and how near.
 * While it flies the far one is at the computers and the near one beside the eye. Settled, it lies in its place.
 */
internal class Flight {
    val matrix = Matrix()
    private val values = FloatArray(9)
    var wide = 1f
        private set
    var tall = 1f
        private set

    var x = 0f
        private set
    var y = 0f
        private set
    var size = 1f
        private set

    fun lay(moment: FilmMoment, places: FilmPlaces, screen: Size, from: Offset? = null) {
        val settled = moment.settled
        val wave = places.wave
        wide = wave.width
        tall = wave.height
        val level = wave.top + tall * Middle
        // It drifts while it flies, as if the eye went along.
        val drift = moment.pulled
        val farX = mix(from?.x ?: (wave.left + wave.width * (0.26f - 0.14f * drift)), wave.left, settled)
        val farY = mix(from?.y ?: (wave.top + tall * (0.72f - 0.06f * drift)), level, settled)
        val nearX = mix(wave.right + wave.width * (0.62f - 0.34f * drift), wave.right, settled)
        val nearY = mix(minOf(screen.height * 1.08f, wave.top + tall * 2.05f), level, settled)
        val far = 1f / mix(0.3f, 1f, settled)
        val near = 1f / mix(3.4f, 1f, settled)
        val dx = nearX - farX
        val dy = nearY - farY
        val length = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
        val nx = -dy / length
        val ny = dx / length
        values[0] = (nearX * near - farX * far) / wide
        values[1] = nx
        values[2] = farX * far - nx * tall * Middle
        values[3] = (nearY * near - farY * far) / wide
        values[4] = ny
        values[5] = farY * far - ny * tall * Middle
        values[6] = (near - far) / wide
        values[7] = 0f
        values[8] = far
        matrix.setValues(values)
    }

    /** Finds the place on the screen [u] of the way along the wave, at the height [at] in it, and how near that is. */
    fun find(u: Float, at: Float) {
        val along = u * wide
        size = 1f / (values[6] * along + values[8])
        x = (values[0] * along + values[1] * at + values[2]) * size
        y = (values[3] * along + values[4] * at + values[5]) * size
    }

    companion object { const val Middle = 0.485f }
}
