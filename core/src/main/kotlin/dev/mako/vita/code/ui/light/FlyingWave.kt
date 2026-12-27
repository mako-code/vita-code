package dev.mako.vita.code.ui.light

import android.graphics.Canvas
import android.graphics.Matrix
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.ui.WavePull
import dev.mako.vita.code.ui.motion.WaveBody
import dev.mako.vita.code.ui.opening.Lands
import dev.mako.vita.code.ui.opening.Opening
import dev.mako.vita.code.ui.strand.Flow
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.theme.VitaColors
import dev.mako.vita.code.ui.theme.WaveLook

/**
 * A wave that is drawn wherever it flies, by whoever leads it there. Come to rest above a page, its [body] can go on as
 * the wave of that page, see [LocalWaveBody], and nobody sees where the one ends and the other begins.
 */
@Stable
class FlyingWave(moment: Float) {
    val body = WaveBody(moment)
    val pose: WavePose get() = body.cloth.pose
    val stage: StrandStage get() = body.cloth.stage
    private val pull = WavePull()
    private val kept = FloatArray(WavePose.Dyes)

    fun wear(look: WaveLook, colors: VitaColors) {
        val fresh = body.cloth.look == null
        body.cloth.wear(look, colors)
        if (fresh) body.cloth.land(null)
    }

    /** What it measures: how much goes on, whether something waits for the user, and whether an answer is on its way, which sends a light along it. */
    fun aim(energy: Float, waits: Boolean, asks: Boolean) {
        body.cloth.energy = energy
        body.cloth.waits = waits
        body.cloth.waitsAt = 0.68f
        pull.busy = asks
    }

    fun go(seconds: Float) = body.cloth.go(seconds, 0f, null, pull)

    fun land() = body.cloth.land(null, pull)

    /** Says what moves it. */
    fun led(flow: Flow) { body.mover = flow }

    /** The mark of the app can become it, at [place]. Answers how much of it is to be drawn here until then. */
    fun lands(opening: Opening, place: Rect): Float {
        if (opening.past) return 1f
        opening.lies(body, OnPage, place) { 1f }
        return opening.share(body)
    }

    fun leaves(opening: Opening) = opening.leaves(body)

    /** Read while drawing, it draws again with every step of whoever has taken [body] over. */
    fun follow() { body.frames }

    fun place(wide: Float, tall: Float, dp: Float) {
        stage.width = wide
        stage.height = tall
        stage.dp = dp
        stage.mirrored = false
    }

    /** Draws it where [matrix] puts it, [seen] from 0 to 1. */
    fun draw(canvas: Canvas, matrix: Matrix, seen: Float) {
        val dyes = pose.dyes
        dyes.copyInto(kept)
        // Less light is a darker color where light adds up. Ink has to be let through instead.
        if (stage.dark && seen < 1f) for (i in dyes.indices) dyes[i] *= seen
        if (!stage.dark && seen < 1f) canvas.saveLayerAlpha(null, (seen * 255).toInt()) else canvas.save()
        canvas.concat(matrix)
        body.ribbon.draw(canvas, pose, stage)
        canvas.restore()
        kept.copyInto(dyes)
    }
}

private val OnPage = Lands()

/** The wave a page takes over instead of beginning one of its own. */
val LocalWaveBody = staticCompositionLocalOf<WaveBody?> { null }
