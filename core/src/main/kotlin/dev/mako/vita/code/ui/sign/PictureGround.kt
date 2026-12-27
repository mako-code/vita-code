package dev.mako.vita.code.ui.sign

import android.graphics.Bitmap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import kotlin.math.pow
import kotlinx.serialization.Serializable

/** What this phone knows about a project's picture. It is looked at once for each [revision] of the file. */
@Serializable
data class PictureNote(val revision: String, /** Can't be seen in a dark window. */ val dark: Boolean = false, /** Can't be seen in a light one. */ val light: Boolean = false, /** There is nothing in it to see at all. */ val blank: Boolean = false) {
    fun vanishes(onDark: Boolean): Boolean = if (onDark) dark else light

    companion object {
        /** As [bitmap] tells. It needs its pixels at hand. */
        fun of(revision: String, bitmap: Bitmap): PictureNote {
            // A few hundred points say as much as all of them.
            val small = Bitmap.createScaledBitmap(bitmap, Points, Points, true)
            val pixels = IntArray(Points * Points).also { small.getPixels(it, 0, Points, 0, 0, Points, Points) }
            return PictureNote(revision, dark = vanishes(pixels, Lightest), light = vanishes(pixels, Darkest), blank = blank(pixels))
        }

        private const val Points = 24

        /** The middle of a window is never lighter than this in the dark, and never darker in the light, whatever its colors. */
        internal val Lightest = Color(0xFF363636)
        internal val Darkest = Color(0xFFD0D0D0)

        /** What a picture lies on that could not be seen in the window, in the dark and in the light. */
        internal const val LightGround = 0xFFE6E8EC
        internal const val DarkGround = 0xFF242424
    }
}

/** Below this contrast a small shape is not told at a glance from what it lies on. */
private const val LeastContrast = 3f

/** So much of a picture has to stand out, or it is lost. A white letter on black does, a speck of color on a black logo does not. */
private const val LeastShare = 0.1f

/** So much of it has to stand out from its own ground: less where that fills the picture, for then it is a tile already. */
private const val OwnShare = 0.05f
private const val OwnShareOnTile = 0.015f

/** A picture that fills so much of its field has a ground of its own. */
private const val Tile = 0.7f

/** Whether nothing in a picture can be seen, whatever it lies on. */
internal fun blank(pixels: IntArray): Boolean = pixels.all { it ushr 24 < 24 }

/**
 * Whether what can be seen of [pixels] is too near to what it lies [on]. A picture with nothing in it is not, and neither
 * is one that brings a ground of its own on which something stands out.
 */
internal fun vanishes(pixels: IntArray, on: Color): Boolean {
    val ground = on.toArgb()
    val light = lightOf(ground)
    val lights = pixels.filter { it ushr 24 >= 90 }.map { lightOf(mixed(it, ground, (it ushr 24) / 255f)) }.sorted()
    if (lights.isEmpty()) return false
    val few = (lights.size * if (lights.size >= pixels.size * Tile) OwnShareOnTile else OwnShare).toInt()
    return contrast(lights[few], lights[lights.lastIndex - few]) < LeastContrast && lights.count { contrast(it, light) >= LeastContrast } < lights.size * LeastShare
}

private fun contrast(a: Float, b: Float) = (maxOf(a, b) + 0.05f) / (minOf(a, b) + 0.05f)

private fun mixed(over: Int, under: Int, share: Float): Int {
    fun part(shift: Int) = ((over ushr shift and 0xFF) * share + (under ushr shift and 0xFF) * (1f - share)).toInt()
    return part(16) shl 16 or (part(8) shl 8) or part(0)
}

/** How light a color is to the eye, from 0 to 1. */
private fun lightOf(color: Int): Float {
    fun part(shift: Int): Float = (color ushr shift and 0xFF).let { it / 255f }.let { if (it <= 0.04045f) it / 12.92f else ((it + 0.055f) / 1.055f).pow(2.4f) }
    return 0.2126f * part(16) + 0.7152f * part(8) + 0.0722f * part(0)
}
