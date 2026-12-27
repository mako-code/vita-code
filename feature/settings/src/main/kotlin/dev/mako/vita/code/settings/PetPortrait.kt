package dev.mako.vita.code.settings

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.compose.ui.graphics.toArgb
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.outsideIntent
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.theme.VitaColors
import java.io.IOException

/** Draw a new picture from the pet alone. No part of the window goes into the file. */
internal fun portrait(context: Context, room: RoomArt, colors: VitaColors, name: String, level: String): Bitmap {
    val bitmap = Bitmap.createBitmap(1080, 1080, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawColor(colors.ground.toArgb())
    canvas.translate(0f, 514f)
    room.draw(canvas, PetLife(true, room.pet).also(room::welcome), 1080f, 3.6f)
    canvas.translate(0f, 208f)
    val font = context.resources.getFont(CoreR.font.geist)
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    fun line(words: String, size: Float, color: Int, weight: Int) {
        paint.color = color
        paint.typeface = Typeface.create(font, weight, false)
        paint.textSize = size
        val width = paint.measureText(words)
        if (width > 952f) paint.textSize *= 952f / width
        val layout = StaticLayout.Builder.obtain(words, 0, words.length, paint, 1080).setAlignment(Layout.Alignment.ALIGN_CENTER).build()
        layout.draw(canvas)
        canvas.translate(0f, layout.height + 16f)
    }
    line(name, 86f, colors.ink.toArgb(), 600)
    line(level, 48f, colors.muted.toArgb(), 500)
    return bitmap
}

internal suspend fun portraitChooser(context: Context, draw: () -> Bitmap): Intent =
    context.outsideIntent("pet.png", "image/png", share = true) { file ->
        val bitmap = draw()
        try {
            file.outputStream().use { if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException() }
        } finally {
            bitmap.recycle()
        }
    } ?: throw IOException()
