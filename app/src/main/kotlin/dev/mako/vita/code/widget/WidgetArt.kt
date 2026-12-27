package dev.mako.vita.code.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import androidx.core.graphics.createBitmap

/**
 * What is left of one limit, as on the usage page: [level] of the bar is full, and a notch marks where [even] use would be
 * now. A picture, because launchers can't draw a mark at a point in time.
 */
internal fun limitBar(level: Int, even: Int?, widthPx: Int, dp: Float, fill: Int, track: Int, ink: Int): Bitmap {
    val bitmap = createBitmap(widthPx.coerceAtLeast(8), (BarHigh * dp).toInt().coerceAtLeast(4))
    val canvas = Canvas(bitmap)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    val width = bitmap.width.toFloat()
    val thick = 5 * dp
    val top = (bitmap.height - thick) / 2
    val round = thick / 2
    paint.color = track
    canvas.drawRoundRect(0f, top, width, top + thick, round, round, paint)
    if (level > 0) {
        paint.color = fill
        canvas.drawRoundRect(0f, top, (width * level / 100f).coerceIn(minOf(thick, width / 2), width), top + thick, round, round, paint)
    }
    if (even != null && width >= 8 * dp) {
        val x = (width * even / 100f).coerceIn(4 * dp, width - 4 * dp)
        // Cut out of the bar first, so the notch reads on the full and on the empty part.
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        canvas.drawRect(x - 2.5f * dp, 0f, x + 2.5f * dp, bitmap.height.toFloat(), paint)
        paint.xfermode = null
        paint.color = ink
        canvas.drawRoundRect(x - 0.75f * dp, 0f, x + 0.75f * dp, bitmap.height.toFloat(), dp, dp, paint)
    }
    return bitmap
}

/** In dp, with the notch, which is taller than the bar. */
internal const val BarHigh = 9f
