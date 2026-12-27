package dev.mako.vita.code.ui.play.care

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetLife
import dev.mako.vita.code.ui.play.Shades
import dev.mako.vita.code.ui.play.fit
import dev.mako.vita.code.ui.play.room
import dev.mako.vita.code.ui.play.suits
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.WearId
import java.io.File
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Strips of everything that moves, to look at. They are only drawn with VITA_PICTURES. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CareStrips {
    private fun shades(dark: Boolean = true): Shades = Shades(vitaColors(RuntimeEnvironment.getApplication(), Tint.Anthracite, dark), waveLook(RuntimeEnvironment.getApplication(), WaveChoice(WaveSet.Mako), dark = true).colors)
    private val pen = EdgePen()

    /** Frames of a bar [wide] dp wide, [columns] beside each other. [each] moves on and draws nothing. */
    private fun strip(name: String, wide: Float, high: Float, frames: Int, columns: Int, shades: Shades = shades(), s: Float = 1.6f, low: Float = 20f, draw: Canvas.(Int, Float) -> Unit) {
        val folder = File(System.getenv("VITA_PICTURES") ?: return).apply { mkdirs() }
        val w = wide + 12f
        val h = high + low + 6f
        val sheet = Bitmap.createBitmap((w * columns * s).toInt(), (h * ((frames + columns - 1) / columns) * s).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet).apply { drawColor(shades.ground or (0xFF shl 24)) }
        for (i in 0 until frames) {
            canvas.save()
            canvas.translate((i % columns * w + 6f) * s, (i / columns * h + high) * s)
            canvas.clipRect(-4f * s, -high * s, (wide + 4f) * s, low * s)
            canvas.draw(i, s)
            canvas.restore()
        }
        File(folder, "$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun Canvas.scene(pet: Pet, life: PetLife, x: Float, wide: Float, s: Float, shades: Shades, errand: Errand? = null, look: Look = Look.Young, form: () -> Float = { look.stage.toFloat() }) {
        pen.behind(this, shades, pet, life, look, form(), x * s, 0f, s, 1f)
        if (errand != null) pen.errandBehind(this, shades, errand, x * s, 0f, s)
        val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shades.sheet or (0xFF shl 24) }
        drawRoundRect(0f, 0f, wide * s, 90f * s, 30f * s, 30f * s, bar)
        pen.before(this, shades, pet, life, look, form(), x * s, s, 1f)
        pet.room(look).let { pen.prop(this, shades, life, x * s, s, -1f, it.left, it.calm, 90f) }
        if (errand != null) pen.errand(this, shades, errand, x * s, s)
    }

    private fun life(pet: Pet) = PetLife(false, pet).apply { mood.rise = 1f; repeat(80) { mood.step(1f / 60f) } }

    @Test
    fun `every pet under a hand`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val lives = Pet.entries.map(::life)
        val shades = shades()
        strip("stroke", 110f, 54f, Pet.entries.size * 8, 8, shades, s = 1.9f, low = 14f) { i, s ->
            val life = lives[i / 8]
            val frame = i % 8
            // The hand goes from one side to the other and back.
            if (frame in 1..6) repeat(16) { step -> life.mood.stroke(kotlin.math.sin((frame * 16 + step) * 0.055f)); life.mood.step(1f / 60f) }
            if (frame == 7) { life.mood.leave(); repeat(40) { life.mood.step(1f / 60f) } }
            scene(Pet.entries[i / 8], life, 55f, 110f, s, shades)
        }
    }

    @Test
    fun `walking under the last line of a message`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val shades = shades()
        val low = Pet.entries.map { pet -> life(pet).apply { mood.rise = dev.mako.vita.code.ui.play.peeking(pet.running(pet.room(Look.Young))); repeat(60) { mood.step(1f / 60f) } } }
        strip("care/low-all", 110f, 26f, Pet.entries.size * 6, 12, shades, s = 1.7f, low = 8f) { i, s ->
            val life = low[i / 6]
            if (i % 6 > 0) repeat(if (i % 6 == 1) 14 else 4) { life.mood.heads(-9999f, 380f, 1f / 60f); life.mood.step(1f / 60f) }
            save(); translate((52f - 301f - life.mood.x) * s, 0f); scene(Pet.entries[i / 6], life, 301f, 387f, s, shades); restore()
        }
    }

    private fun errand(name: String, pet: Pet, each: Int, make: (PetLife) -> Errand) {
        val shades = shades()
        val life = life(pet)
        val errand = make(life)
        strip(name, 387f, 56f, 16, 2, shades, s = 1.4f) { _, s ->
            repeat(each) { life.mood.step(1f / 60f); errand.step(1f / 60f) }
            scene(pet, life, 301f, 387f, s, shades, errand = errand)
        }
    }

    @Test
    fun `walks and treats`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        errand("walk", Pet.Tod, 14) { Homecoming(it, -255f, FindId("mapleseed"), 66f, -32f) { } }
        errand("walk-crab", Pet.Husk, 14) { Homecoming(it, -255f, FindId("whelk"), 42f, -42f) { } }
        errand("treat", Pet.Soot, 6) { Toss(it, Prop.Fish, -255f, 56f, 34f) { } }
    }

    @Test
    fun `every pet glad in its room`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val lives = Pet.entries.map { life(it).apply { mood.sits = true } }
        val shades = shades()
        strip("joy", 110f, 58f, Pet.entries.size * 4, 12, shades, s = 1.5f, low = 14f) { i, s ->
            val life = lives[i / 4]
            if (i % 4 == 1) { life.mood.feel(Feeling.Glad); life.mood.land() }
            if (i % 4 > 0) repeat(if (i % 4 == 1) 6 else 18) { life.mood.step(1f / 60f) }
            scene(Pet.entries[i / 4], life, 55f, 110f, s, shades)
        }
    }

    @Test
    fun `every habit of every pet`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val all = Pet.entries.flatMap { pet -> pet.nature.habits.map { pet to it } }
        val lives = all.map { (pet, _) -> life(pet) }
        val shades = shades()
        strip("habits", 120f, 54f, all.size * 6, 12, shades, s = 1.4f, low = 14f) { i, s ->
            val (pet, habit) = all[i / 6]
            val life = lives[i / 6]
            if (i % 6 == 0) life.mood.begin(habit)
            repeat((habit.act.lasts * 60 / 6.5f).toInt()) { life.mood.step(1f / 60f) }
            scene(pet, life, 60f, 120f, s, shades)
        }
    }

    /** The last form, and one thing at each place where it can wear one. */
    private fun dressed(pet: Pet): Look = Look(3, listOf(setOf("scarf", "bell", "bowtie"), setOf("beanie", "strawhat", "headphones"), setOf("glasses"), setOf("cape", "satchel", "lantern"), setOf("rug", "cushion", "driftwood")).mapNotNull { place -> pet.fit.things.find { it.name in place } }.map { WearId(it.name) }.toSet())

    private val shown = listOf(Pet.Lume, Pet.Tod, Pet.Burr, Pet.Glim, Pet.Skerry, Pet.Wick, Pet.Soot, Pet.Dunlin, Pet.Cog, Pet.Crease)

    @Test
    fun `grown and dressed on walks and catching treats`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val shades = shades()
        for (pet in shown) {
            val look = dressed(pet)
            fun play(name: String, frames: Int, begin: (PetLife) -> Errand) {
                val life = life(pet)
                val goes = begin(life)
                var on = true
                strip("grown/$name-${pet.name.lowercase()}", 387f, 56f, 18, 2, shades, s = 1.4f) { _, s ->
                    repeat(frames) { life.mood.step(1f / 60f); if (on) on = goes.step(1f / 60f) }
                    scene(pet, life, 301f, 387f, s, shades, goes.takeIf { on }, look)
                }
            }
            val room = pet.room(look)
            play("walk", 14, { Homecoming(it, -200f, FindId("compass"), room.right + 12f, -room.left - 12f) { } })
            play("treat", 6, { Toss(it, pet.nature.treat, -261f, 56f, 34f) { } })
        }
    }

    @Test
    fun `every frame of turning round`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val shades = shades()
        for (pet in Pet.entries.filter { it.turns }) {
            val life = life(pet)
            repeat(40) { life.mood.heads(-9999f, 360f, 1f / 60f); life.mood.step(1f / 60f) }
            life.mood.stand(0f)
            strip("grown/turn-${pet.name.lowercase()}", 150f, 56f, 24, 6, shades, s = 2f) { i, s ->
                if (i > 0) { life.mood.heads(9999f, 120f, 1f / 60f); life.mood.step(1f / 60f) }
                scene(pet, life, 60f, 150f, s, shades, look = dressed(pet))
            }
        }
    }

    @Test
    fun `growing into the next form`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val shades = shades()
        for (pet in shown) strip("grown/grows-${pet.name.lowercase()}", 124f, 56f, 24, 8, shades, s = 1.6f) { i, s ->
            val stage = i / 8
            val life = life(pet)
            val grows = Grows(life, stage.toFloat(), stage + 1f)
            var on = true
            repeat(i % 8 * 19) { life.mood.step(1f / 60f); if (on) on = grows.step(1f / 60f) }
            scene(pet, life, 58f, 124f, s, shades, look = Look(stage + 1), form = { grows.form })
        }
    }

    @Test
    fun `closed eyes behind glasses`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val shades = shades()
        val pets = Pet.entries.filter { it.suits(WearId("glasses")) }
        strip("grown/glasses", 100f, 54f, pets.size * 4, 8, shades, s = 2.4f, low = 10f) { i, s ->
            val life = life(pets[i / 4])
            repeat(100) { if (i % 2 == 1) life.mood.stroke(0f); life.mood.step(1f / 60f) }
            scene(pets[i / 4], life, 50f, 100f, s, shades, look = Look(if (i % 4 < 2) 0 else 3, setOf(WearId("glasses"))))
        }
    }

    @Test
    fun `finds on the edge`() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        val shades = shades()
        val finds = dev.mako.vita.protocol.play.Finds.all
        strip("grown/finds", 44f, 24f, finds.size, 10, shades, s = 4f, low = 8f) { i, s ->
            drawRect(0f, 0f, 44f * s, 8f * s, Paint().apply { color = shades.sheet or (0xFF shl 24) })
            pen.laid(this, shades, Laid(finds[i].id, 22f), s)
        }
    }
}
