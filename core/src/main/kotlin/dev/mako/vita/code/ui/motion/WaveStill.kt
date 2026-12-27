package dev.mako.vita.code.ui.motion

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.mako.vita.code.ui.strand.Ribbon
import dev.mako.vita.code.ui.strand.StrandStage
import dev.mako.vita.code.ui.strand.WavePose
import dev.mako.vita.code.ui.theme.WaveLook

/**
 * One moment of the wave as a picture on nothing, for a place where nothing can move, such as a widget. It is the wave of
 * the screen, drawn the way phones draw it whose renderer cannot help. [energy] and [waits] are what [Wave] takes. [density]
 * is how many pixels of the picture make a dp. On any thread, one at a time, and never on the main one: it takes a while.
 */
fun waveStill(look: WaveLook, dark: Boolean, energy: Float, waits: Boolean, width: Int, height: Int, density: Float, mirrored: Boolean = false): Bitmap = synchronized(Easel) {
    val pose = WavePose().apply {
        begin(Moment)
        WavePose.dye(look.colors, dyes)
        lift = energy
        high = look.height
        dust = look.particles
        wide = look.ribbon
        if (waits) call = 1f
        // Whoever works has just taken some steps, whose light is on its way.
        if (energy > 0f) for (gap in Steps) { surge(0.75f); flow(gap) }
    }
    val stage = StrandStage().apply { this.width = width.toFloat(); this.height = height.toFloat(); dp = density; this.dark = dark; this.mirrored = mirrored }
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { Easel.ribbon.draw(Canvas(it), pose, stage) }
}

private object Easel { val ribbon = Ribbon(Ribbon.Corners()) }

/** Seconds into its way, where a wave stands well when it does not move on. */
private const val Moment = 28.7
private val Steps = floatArrayOf(1.4f, 0.7f, 1.1f)
