package dev.mako.vita.code.ui.play

import android.graphics.Bitmap
import android.graphics.Canvas
import dev.mako.vita.code.ui.play.care.posed

/**
 * Only queried on the initial down. Draw the same pose and its clothes into a fingertip-sized patch at
 * one pixel per dp. Ignore faint glows and water at the seam. No readback from the window or work per frame.
 */
class PetTarget {
    private val patch = Bitmap.createBitmap(Size, Size, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(patch)
    private val pen = Pen()
    private val pixels = IntArray(Size * Size)

    fun hits(life: PetLife, look: Look, shades: Shades, x: Float, y: Float, scale: Float = 1f, form: Float = look.stage.toFloat()): Boolean {
        val pet = life.pet ?: return false
        if (y >= 0f || life.mood.gone) return false
        patch.eraseColor(0)
        val seat = Margin - x
        val edge = Margin - y
        // Keep the clothes on its body. A rug, a dish and other things on the edge are scenery.
        val mood = life.mood
        canvas.posed(mood, seat, edge, scale) {
            pen.at(canvas, shades, seat, edge, scale, mood.side, look, form) {
                with(pet.drawing) { behind(mood); before(mood) }
            }
        }
        patch.getPixels(pixels, 0, Size, 0, 0, Size, Size)
        for (row in 0 until Size) {
            if (row >= edge - 1f) break
            for (column in 0 until Size) {
                val dx = column - Margin
                val dy = row - Margin
                if (dx * dx + dy * dy <= Margin * Margin && (pixels[row * Size + column] ushr 24) > 112) return true
            }
        }
        return false
    }

    companion object {
        const val Margin = 5
        private const val Size = 2 * Margin + 1
    }
}
