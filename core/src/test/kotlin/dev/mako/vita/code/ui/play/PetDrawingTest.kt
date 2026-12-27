package dev.mako.vita.code.ui.play

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Every pet in every feeling, as the phone draws it. With VITA_PICTURES the sheets are written too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetDrawingTest {
    private val until = mapOf(Feeling.Idle to 1.2f, Feeling.Listen to 1.9f, Feeling.Work to 2.1f, Feeling.Ask to 1.5f, Feeling.Glad to 0.52f, Feeling.Worry to 2.2f, Feeling.Sleep to 3.4f, Feeling.Touched to 0.3f)

    private fun shades(dark: Boolean, set: WaveSet): Shades = Shades(vitaColors(RuntimeEnvironment.getApplication(), Tint.Anthracite, dark), waveLook(RuntimeEnvironment.getApplication(), WaveChoice(set), dark = true).colors)

    private fun mood(feeling: Feeling) = Mood().apply { repeat(72) { step(1f / 60f) }; feel(feeling, 0.8f); repeat((until.getValue(feeling) * 60).toInt()) { step(1f / 60f) } }

    /** One pet with its seat in the middle, 62 dp above the lower part of the bar. */
    private fun draw(canvas: Canvas, pet: Pet, mood: Mood, shades: Shades, x: Float, y: Float, scale: Float, face: Float = 1f) {
        val pen = Pen()
        canvas.save()
        canvas.clipRect(x - 56 * scale, y - 62 * scale, x + 60 * scale, y + 20 * scale)
        pen.at(canvas, shades, x, y, scale, face) { with(pet.drawing) { behind(mood) } }
        val bar = android.graphics.Paint().apply { color = shades.sheet or (0xFF shl 24) }
        canvas.drawRect(x - 56 * scale, y, x + 60 * scale, y + 20 * scale, bar)
        pen.at(canvas, shades, x, y, scale, face) { with(pet.drawing) { before(mood) } }
        canvas.restore()
    }

    /** How far the solid parts of [pet] reach in [feeling] over some seconds: to the left, to the right and up, in dp. What only shines may go a little beyond. */
    private fun reach(pet: Pet, feeling: Feeling, shades: Shades): FloatArray {
        val most = FloatArray(3)
        val picture = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        val pixels = IntArray(240 * 120)
        val pen = Pen()
        val mood = Mood().apply { repeat(72) { step(1f / 60f) }; feel(feeling, 1f) }
        repeat(50) {
            repeat(6) { mood.step(1f / 60f) }
            picture.eraseColor(0)
            pen.at(canvas, shades, 120f, 110f, 1f) { with(pet.drawing) { behind(mood) } }
            pen.at(canvas, shades, 120f, 110f, 1f) { with(pet.drawing) { before(mood) } }
            picture.getPixels(pixels, 0, 240, 0, 0, 240, 120)
            // The edge itself is the bar's, and what lies on it covers nothing.
            for (y in 0 until 107) for (x in 0 until 240) if (Color.alpha(pixels[y * 240 + x]) > 150) {
                most[0] = maxOf(most[0], 120f - x)
                most[1] = maxOf(most[1], x - 119f)
                most[2] = maxOf(most[2], 110f - y)
            }
        }
        return most
    }

    @Test
    fun `no pet reaches beyond the place it asks for`() {
        val shades = shades(true, WaveSet.Mako)
        val wrong = Pet.entries.mapNotNull { pet ->
            val all = Feeling.entries.map { reach(pet, it, shades) }
            val (left, right, high) = List(3) { side -> all.maxOf { it[side] } }
            "${pet.title} needs $left $right $high and has ${pet.left} ${pet.right} ${pet.high}".takeIf { left > pet.left + 1f || right > pet.right + 1f || high > pet.high + 6f }
        }
        assertEquals("", wrong.joinToString("\n"))
    }

    @Test
    fun `every feeling of every pet looks different`() {
        val shades = shades(true, WaveSet.Mako)
        for (pet in Pet.entries) {
            val seen = Feeling.entries.map { feeling ->
                val picture = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888)
                draw(Canvas(picture), pet, mood(feeling), shades, 120f, 110f, 1f)
                IntArray(240 * 160).also { picture.getPixels(it, 0, 240, 0, 0, 240, 160) }.contentHashCode()
            }
            assertEquals(pet.title, Feeling.entries.size, seen.toSet().size)
        }
    }

    @Test
    fun `sheets to look at`() {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        folder.mkdirs()
        for ((name, dark, set) in listOf(Triple("all-pets", true, WaveSet.Mako), Triple("all-pets-light", false, WaveSet.Mako), Triple("all-pets-ember", true, WaveSet.Ember))) {
            val s = 2.2f
            val shades = shades(dark, set)
            val picture = Bitmap.createBitmap((112 * 8 * s).toInt(), ((80 * Pet.entries.size + 22) * s).toInt(), Bitmap.Config.ARGB_8888)
            val canvas = Canvas(picture)
            canvas.drawColor(shades.ground or (0xFF shl 24))
            val words = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = shades.faint or (0xFF shl 24); textSize = 9 * s }
            val names = listOf("Idle", "You type", "Works", "Needs you", "Done", "Failed", "Asleep", "Touched")
            names.forEachIndexed { column, one -> canvas.drawText(one, (112 * column + 36) * s, 15 * s, words) }
            canvas.translate(0f, 22 * s)
            Pet.entries.forEachIndexed { row, pet ->
                Feeling.entries.forEachIndexed { column, feeling -> draw(canvas, pet, mood(feeling), shades, (112 * column + 52) * s, (80 * row + 60) * s, s) }
                canvas.drawText(pet.title, 4 * s, (80 * row + 76) * s, words)
            }
            File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    @Test
    fun `celebrations stay in the free place above the box and are over in time`() {
        val shades = shades(true, WaveSet.Mako)
        val times = listOf(0.1f, 0.3f, 0.6f, 0.9f, 1.3f)
        val folder = System.getenv("VITA_PICTURES")?.let(::File)
        val s = 1.5f
        val sheet = Bitmap.createBitmap((400 * times.size * s).toInt(), (190 * 8 * s).toInt(), Bitmap.Config.ARGB_8888)
        val all = Canvas(sheet).apply { drawColor(shades.ground or (0xFF shl 24)) }
        val bar = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = shades.sheet or (0xFF shl 24) }
        Moment.entries.forEachIndexed { row, moment ->
            for (full in listOf(false, true)) {
                val party = PartyPen(moment, full)
                times.forEachIndexed { column, t ->
                    all.save()
                    all.translate((400 * column + 6) * s, (190 * (row * 2 + if (full) 1 else 0) + 116) * s)
                    all.clipRect(-6 * s, -114 * s, 394 * s, 74 * s)
                    party.behind(all, shades, s, t, 388f, 110f)
                    all.drawRoundRect(0f, 0f, 388 * s, 98 * s, 30 * s, 30 * s, bar)
                    party.before(all, shades, s, t, 388f, 98f, 110f)
                    all.restore()
                }
            }
        }
        if (folder != null) File(folder, "celebrations.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        for (moment in Moment.entries) for (full in listOf(false, true)) {
            val party = PartyPen(moment, full)
            // With only the strip that is always free, nothing solid may rise above it.
            for (step in 0..17) {
                val picture = Bitmap.createBitmap(400, 220, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(picture).apply { translate(6f, 120f) }
                party.behind(canvas, shades, 1f, step / 10f, 388f, 24f)
                party.before(canvas, shades, 1f, step / 10f, 388f, 98f, 24f)
                val pixels = IntArray(400 * 220).also { picture.getPixels(it, 0, 400, 0, 0, 400, 220) }
                val high = (0 until 119).firstOrNull { y -> (0 until 400).any { x -> Color.alpha(pixels[y * 400 + x]) > 90 } }?.let { 120 - it } ?: 0
                org.junit.Assert.assertTrue("$moment, full $full, at ${step / 10f}: $high dp", high <= 26)
                if (step == 17) assertEquals("$moment is over", 0, pixels.count { Color.alpha(it) > 60 })
            }
        }
    }
}
