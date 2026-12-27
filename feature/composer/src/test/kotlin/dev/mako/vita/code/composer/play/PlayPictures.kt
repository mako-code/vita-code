package dev.mako.vita.code.composer.play

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Sheets of the real message box with [pets] on it, to look at. A class for each look, because that is chosen before the stage is built. */
internal abstract class PlaySheet(look: String, private val name: String, private val pets: List<Pet>, private val columns: Int = 3) : PlayStage(look.takeIf { System.getenv("VITA_PICTURES") != null }) {
    override fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    @Test
    fun `on the box`() = with(stage) {
        val folder = File(System.getenv("VITA_PICTURES")!!)
        val pictures = pets.mapIndexed { index, pet ->
            graph.prefs[PlayPrefs.pet] = pet
            mac.thread("t", parts = if (index % 3 == 1) "{${StandInMac.Running}}" else "{${StandInMac.Finished}}")
            box(gap = 60f, asks = if (index % 3 == 1) "Add something while it works" else "Reply")
            turn(700)
            val whole = window()
            val high = (whole.width * 0.56f).toInt()
            Bitmap.createBitmap(whole.width, whole.height, Bitmap.Config.ARGB_8888).also { whole.draw(Canvas(it)) }.let { Bitmap.createBitmap(it, 0, it.height - high, it.width, high) }
        }
        val (w, h) = pictures.first().let { it.width to it.height }
        val label = 60
        val sheet = Bitmap.createBitmap(w * columns + 40 * (columns + 1), (h + label + 20) * ((pictures.size + columns - 1) / columns) + 40, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(0xFF0E0E0E.toInt()) }
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFACACAC.toInt(); textSize = 38f }
        pictures.forEachIndexed { index, picture ->
            val x = 40f + (index % columns) * (w + 40f)
            val y = 40f + (index / columns) * (h + label + 20f)
            canvas.drawBitmap(picture, x, y, null)
            canvas.drawText(pets[index].title, x + 16f, y + h + 44f, ink)
        }
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        Unit
    }
}

internal class PlayDarkSheet : PlaySheet("", "built", Pet.entries)
internal class PlayLightSheet : PlaySheet("light", "built-light", listOf(Pet.Kelp, Pet.Tod, Pet.Husk, Pet.Skiff, Pet.Plume, Pet.Nook))
internal class PlayTurnedSheet : PlaySheet("rtl,2.0", "built-rtl-large", listOf(Pet.Kelp, Pet.Tod, Pet.Husk))
