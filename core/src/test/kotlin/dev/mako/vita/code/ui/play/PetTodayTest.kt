package dev.mako.vita.code.ui.play

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Approved young silhouettes in every feeling. New forms and clothing are checked separately. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetTodayTest {
    private val wide = 124
    private val tall = 76

    private fun drawn(dark: Boolean): Bitmap {
        val context = RuntimeEnvironment.getApplication()
        val shades = Shades(vitaColors(context, Tint.Anthracite, dark), waveLook(context, WaveChoice(WaveSet.Mako), dark = true).colors)
        val picture = Bitmap.createBitmap(wide * Feeling.entries.size, tall * Pet.entries.size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        val pen = Pen()
        Pet.entries.forEachIndexed { row, pet ->
            Feeling.entries.forEachIndexed { column, feeling ->
                val mood = Mood().apply { repeat(72) { step(1f / 60f) }; feel(feeling, 0.8f); repeat(24 + 11 * column) { step(1f / 60f) } }
                val x = wide * column + 62f
                val y = tall * row + 58f
                canvas.save()
                canvas.clipRect(x - 62f, y - 58f, x + 62f, y + 18f)
                pen.at(canvas, shades, x, y, 1f) { with(pet.drawing) { behind(mood) } }
                pen.at(canvas, shades, x, y, 1f) { with(pet.drawing) { before(mood) } }
                canvas.restore()
            }
        }
        return picture
    }

    @Test
    fun `the youngest form in each feeling matches the reviewed drawing`() {
        val pictures = mapOf("pets-today.png" to drawn(true), "pets-today-light.png" to drawn(false))
        for ((name, now) in pictures) {
            System.getenv("VITA_PICTURES")?.let { File(it).mkdirs(); File(it, name).outputStream().use { out -> now.compress(Bitmap.CompressFormat.PNG, 100, out) } }
        }
        for ((name, now) in pictures) {
            val then = checkNotNull(javaClass.getResourceAsStream("/$name")) { "$name is missing" }.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inPremultiplied = true })!! }
            val was = IntArray(now.width * now.height).also { then.getPixels(it, 0, now.width, 0, 0, now.width, now.height) }
            val pixels = IntArray(now.width * now.height).also { now.getPixels(it, 0, now.width, 0, 0, now.width, now.height) }
            // Another processor may round the last bit of a color in another way.
            fun apart(a: Int, b: Int) = (0..24 step 8).maxOf { abs((a shr it and 255) - (b shr it and 255)) * (if (it == 24) 255 else maxOf(a ushr 24, b ushr 24)) / 255 }
            // So may the outline of a surface with a gradient, since it is worked out from another place: by a sixth, in a few points.
            val changed = pixels.indices.filter { apart(was[it], pixels[it]) > 2 }.groupBy({ "${Pet.entries[it / now.width / tall].title} ${Feeling.entries[it % now.width / wide]}" }) { apart(was[it], pixels[it]) }
                .filterValues { it.size > 100 || it.max() > 42 }.mapValues { it.value.size }
            assertEquals(emptyMap<String, Int>(), changed)
        }
    }
}
