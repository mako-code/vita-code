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
            assertEquals("$name width", then.width, now.width)
            assertEquals("$name height", then.height, now.height)
            val was = IntArray(now.width * now.height).also { then.getPixels(it, 0, now.width, 0, 0, now.width, now.height) }
            val pixels = IntArray(now.width * now.height).also { now.getPixels(it, 0, now.width, 0, 0, now.width, now.height) }
            val changed = mutableListOf<String>()
            for (pet in Pet.entries) for (feeling in Feeling.entries) {
                var area = 0
                var peak = 0
                for (y in 0 until tall) {
                    val start = (pet.ordinal * tall + y) * now.width + feeling.ordinal * wide
                    for (i in start until start + wide) {
                        val a = was[i]
                        val b = pixels[i]
                        if (a == b) continue
                        val alpha = maxOf(a ushr 24, b ushr 24)
                        val rgb = (0..16 step 8).maxOf { abs((a shr it and 255) - (b shr it and 255)) }
                        val delta = maxOf(abs((a ushr 24) - (b ushr 24)), rgb * alpha / 255)
                        if (delta <= 2) continue
                        peak = maxOf(peak, delta)
                        // Lume stacks nine faint glows. Skia can round each by one level.
                        // Count their visible coverage, keeping solid pixels and larger
                        // changes at full weight even if the glow disappears.
                        area += if (pet == Pet.Lume && alpha < 128 && delta <= 9) alpha else 255
                    }
                }
                if (area > 100 * 255 || peak > 42) changed += "${pet.title} $feeling (area ${area / 255f}, peak $peak)"
            }
            assertEquals(name, emptyList<String>(), changed)
        }
    }
}
