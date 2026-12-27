package dev.mako.vita.code.ui.play.care

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.play.fit
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import dev.mako.vita.protocol.play.WearId
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Every pet on its way: it sets off, runs, turns in the middle, stops and walks home, sixty pictures a second. They are
 * only drawn with VITA_MOVES, which names the pets or says "all". Marks stand on the bar every ten dp, so that a foot that slides is seen.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MoveStrips {
    private val shades by lazy { RuntimeEnvironment.getApplication().let { Shades(vitaColors(it, Tint.Anthracite, true), waveLook(it, WaveChoice(WaveSet.Mako), dark = true).colors) } }
    private val pen = EdgePen()
    private val wanted = System.getenv("VITA_MOVES").orEmpty().lowercase()
    private val folder by lazy { File(System.getenv("VITA_PICTURES") ?: "build/pictures", "moves") }

    internal fun dressed(pet: Pet): Look = Look(3, listOf(setOf("scarf", "bell", "bowtie"), setOf("beanie", "strawhat", "headphones"), setOf("glasses"), setOf("cape", "satchel", "lantern")).mapNotNull { place -> pet.fit.things.find { it.name in place } }.map { WearId(it.name) }.toSet())

    private fun Canvas.scene(pet: Pet, life: PetLife, look: Look, s: Float) {
        pen.behind(this, shades, pet, life, look, look.stage.toFloat(), Home * s, 0f, s, 1f)
        drawRoundRect(0f, 0f, Wide * s, 90f * s, 30f * s, 30f * s, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shades.sheet or (0xFF shl 24) })
        val mark = Paint().apply { color = shades.faint or (0x90 shl 24) }
        for (i in 4..34) drawRect((i * 10 - 0.4f) * s, 8f * s, (i * 10 + 0.4f) * s, (if (i % 5 == 0) 14f else 11f) * s, mark)
        pen.before(this, shades, pet, life, look, look.stage.toFloat(), Home * s, s, 1f)
    }

    /** Where it is sent in which frame, and how fast. */
    private fun PetLife.goes(frame: Int) {
        when (frame) {
            in 8 until 62 -> mood.heads(-230f, 380f, Each)
            in 72 until 90 -> mood.heads(0f, 380f, Each)
            in 90 until 125 -> mood.heads(-230f, 380f, Each)
            in 150 until 290 -> mood.heads(-60f, 90f, Each)
        }
        mood.step(Each)
    }

    @Test
    fun `every pet on its way`() {
        assumeTrue(wanted.isNotEmpty())
        val films = System.getenv("VITA_FILMS") != null
        for (pet in Pet.entries) if (wanted == "all" || pet.name.lowercase() in wanted.split(',')) for (look in listOf(Look.Young, dressed(pet))) {
            val name = "${pet.name.lowercase()}-${if (look.stage == 0) "young" else "grown"}"
            val life = PetLife(false, pet).apply { mood.rise = 1f; repeat(80) { mood.step(Each) } }
            val s = 2f
            val (w, h) = 116f to 72f
            // What is looked at one by one: setting off, running, turning, stopping, walking.
            val seen = (8 until 36) + (68 until 110) + (150 until 170)
            val columns = 10
            val sheet = Bitmap.createBitmap((w * columns * s).toInt(), (h * ((seen.size + columns - 1) / columns) * s).toInt(), Bitmap.Config.ARGB_8888)
            val paper = Canvas(sheet).apply { drawColor(shades.ground or (0xFF shl 24)) }
            val film = Bitmap.createBitmap((Wide * 3).toInt() / 2 * 2, 80 * 3, Bitmap.Config.ARGB_8888)
            if (films) File(folder, name).mkdirs()
            repeat(300) { frame ->
                life.goes(frame)
                val i = seen.indexOf(frame)
                if (i >= 0) {
                    paper.save()
                    paper.translate(i % columns * w * s, i / columns * h * s)
                    paper.clipRect(1f, 1f, w * s - 1f, h * s - 1f)
                    paper.translate((w / 2 - Home - life.mood.x) * s, 54f * s)
                    paper.scene(pet, life, look, s)
                    paper.restore()
                }
                if (films) {
                    Canvas(film).apply { drawColor(shades.ground or (0xFF shl 24)); translate(0f, 58f * 3); scene(pet, life, look, 3f) }
                    File(folder, "$name/%03d.png".format(frame)).outputStream().use { film.compress(Bitmap.CompressFormat.PNG, 100, it) }
                }
            }
            File(folder, "$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private companion object {
        const val Each = 1f / 60f
        const val Wide = 387f
        const val Home = 301f
    }
}
