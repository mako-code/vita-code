package dev.mako.vita.code.ui.play

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import dev.mako.vita.code.ui.theme.Tint
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.vitaColors
import dev.mako.vita.code.ui.theme.waveLook
import dev.mako.vita.protocol.play.Finds
import dev.mako.vita.protocol.play.WearId
import dev.mako.vita.protocol.play.Wears
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The four forms of every pet and what it wears. With VITA_PICTURES the sheets are written too. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LooksTest {
    private val until = mapOf(Feeling.Idle to 1.2f, Feeling.Listen to 1.9f, Feeling.Work to 2.1f, Feeling.Ask to 1.5f, Feeling.Glad to 0.52f, Feeling.Worry to 2.2f, Feeling.Sleep to 3.4f, Feeling.Touched to 0.3f)

    private fun shades(dark: Boolean, set: WaveSet = WaveSet.Mako): Shades = RuntimeEnvironment.getApplication().let { Shades(vitaColors(it, Tint.Anthracite, dark), waveLook(it, WaveChoice(set), dark = true).colors) }

    private fun mood(feeling: Feeling) = Mood().apply { repeat(72) { step(1f / 60f) }; feel(feeling, 0.8f); repeat((until.getValue(feeling) * 60).toInt()) { step(1f / 60f) } }

    private fun draw(canvas: Canvas, pet: Pet, look: Look, mood: Mood, shades: Shades, x: Float, y: Float, scale: Float, face: Float = 1f) {
        val pen = Pen()
        canvas.save()
        canvas.clipRect(x - 58 * scale, y - 62 * scale, x + 60 * scale, y + 20 * scale)
        pen.at(canvas, shades, x, y, scale, face, look) { behind(pet, mood) }
        canvas.drawRect(x - 58 * scale, y, x + 60 * scale, y + 20 * scale, Paint().apply { color = shades.sheet or (0xFF shl 24) })
        pen.at(canvas, shades, x, y, scale, face, look) { before(pet, mood) }
        canvas.restore()
    }

    private fun sheet(name: String, wide: Float, tall: Float, scale: Float, shades: Shades, draw: (Canvas, Paint) -> Unit) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        val picture = Bitmap.createBitmap((wide * scale).toInt(), (tall * scale).toInt(), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        canvas.drawColor(shades.ground or (0xFF shl 24))
        draw(canvas, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = shades.faint or (0xFF shl 24); textSize = 9 * scale })
        File(folder, "$name.png").apply { parentFile!!.mkdirs() }.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    fun `sheets of the forms`() {
        for (dark in listOf(true, false)) {
            val shades = shades(dark)
            val s = 2.2f
            for (pet in Pet.entries) sheet("forms${if (dark) "" else "-light"}/${pet.name.lowercase()}", 112f * 8, 80f * 4, s, shades) { canvas, _ ->
                for (stage in 0..3) Feeling.entries.forEachIndexed { column, feeling -> draw(canvas, pet, Look(stage), mood(feeling), shades, (112 * column + 52) * s, (80 * stage + 60) * s, s) }
            }
        }
    }

    @Test
    fun `a sheet of all in their real size`() {
        val s = 2.625f
        for (dark in listOf(true, false)) sheet(if (dark) "all-forms" else "all-forms-light", 104f * 12, 66f * 7, s, shades(dark)) { canvas, _ ->
            Pet.entries.forEachIndexed { i, pet -> for (stage in 0..3) {
                val x = 104 * (i % 3 * 4 + stage)
                val y = 66 * (i / 3)
                canvas.save(); canvas.clipRect(x * s, y * s, (x + 104) * s, (y + 66) * s)
                draw(canvas, pet, Look(stage), mood(Feeling.Idle), shades(dark), (x + 52 + (pet.left - pet.right) * 0.3f) * s, (y + 52) * s, s); canvas.restore()
            } }
        }
    }

    @Test
    fun `sheets to look closely`() {
        val s = 6f
        for (dark in listOf(true, false)) for (feeling in listOf(Feeling.Idle, Feeling.Ask)) Pet.entries.chunked(3).forEachIndexed { page, pets ->
            sheet("close${if (dark) "" else "-light"}/${feeling.name.lowercase()}$page", 84f * 4, 64f * pets.size, s, shades(dark)) { canvas, _ ->
                pets.forEachIndexed { row, pet -> for (stage in 0..3) {
                    canvas.save(); canvas.clipRect(84 * stage * s, 64 * row * s, 84 * (stage + 1) * s, 64 * (row + 1) * s)
                    draw(canvas, pet, Look(stage), mood(feeling), shades(dark), (84 * stage + 40) * s, (64 * row + 50) * s, s); canvas.restore()
                } }
            }
        }
    }

    @Test
    fun `sheets of what is worn`() {
        val s = 3.2f
        for (dark in listOf(true, false)) for (stage in listOf(0, 3)) Pet.entries.chunked(5).forEachIndexed { page, pets ->
            val rows = pets.flatMap { pet -> pet.fit.things.sorted().chunked(9).map { pet to it } }
            sheet("wear${if (dark) "" else "-light"}/stage$stage-$page", 70f * 9, 62f * rows.size, s, shades(dark)) { canvas, _ ->
                rows.forEachIndexed { row, (pet, things) -> things.forEachIndexed { column, thing ->
                    canvas.save(); canvas.clipRect(70 * column * s, 62 * row * s, 70 * (column + 1) * s, 62 * (row + 1) * s)
                    draw(canvas, pet, Look(stage, setOf(WearId(thing.name))), mood(Feeling.Idle), shades(dark), (70 * column + 35 + (pet.left - pet.right) * 0.3f) * s, (62 * row + 50) * s, s); canvas.restore()
                } }
            }
        }
    }

    @Test
    fun `sheets of the finds`() {
        for (dark in listOf(true, false)) {
            val shades = shades(dark)
            val ids = Finds.all.map { it.id.key }
            val wears = Thing.entries.map { it.name }
            for ((name, side, scale) in listOf(Triple("large", 96f, 2f), Triple("real", 32f, 2.625f))) sheet("finds/$name${if (dark) "" else "-light"}", (side + 12f) * 10, (side + if (name == "large") 24f else 12f) * 6, scale, shades) { canvas, words ->
                (ids + wears).forEachIndexed { i, key ->
                    val x = (side + 12f) * (i % 10 + 0.5f) * scale
                    val y = ((side + if (name == "large") 24f else 12f) * (i / 10) + 6f + side / 2f) * scale
                    pen.at(canvas, shades, x, y, side / 34f * scale) { if (i < ids.size) find(key) else alone(WearId(key)) }
                    if (name == "large") canvas.drawText(key, x - 40 * scale, y + 60 * scale, words)
                }
            }
        }
    }

    /**
     * How far the solid parts of each of [all] reach over some seconds in every feeling: to the left, to the right and up, in dp, and up while it is calm. What only shines may go a little beyond.
     * A mood without a nature moves alike for every pet and look, and drawing changes nothing about it, so all of them are drawn from the same one.
     */
    private fun reach(all: List<Pair<Pet, Look>>, frames: Int): List<FloatArray> {
        val reached = all.map { FloatArray(4) }
        // Each pet keeps its own shaders, as if it were drawn alone.
        val pens = Pet.entries.associateWith { Pen() }
        for (feeling in Feeling.entries) {
            val calm = feeling != Feeling.Ask && feeling != Feeling.Glad
            val mood = Mood().apply { repeat(72) { step(1f / 60f) }; feel(feeling, 1f) }
            repeat(frames) {
                repeat(if (it < 12) 5 else 11) { mood.step(1f / 60f) }
                all.forEachIndexed { i, (pet, look) -> measure(pens.getValue(pet), pet, look, mood, calm, reached[i]) }
            }
        }
        return reached
    }

    private fun measure(pen: Pen, pet: Pet, look: Look, mood: Mood, calm: Boolean, most: FloatArray) {
        room.eraseColor(0)
        pen.at(paper, dark, 120f, 110f, 1f, 1f, look) { behind(pet, mood) }
        pen.at(paper, dark, 120f, 110f, 1f, 1f, look) { before(pet, mood) }
        room.getPixels(pixels, 0, 240, 0, 0, 240, 120)
        for (y in 0 until 107) for (x in 0 until 240) if (pixels[y * 240 + x] ushr 24 > 150) {
            most[0] = maxOf(most[0], 120f - x)
            most[1] = maxOf(most[1], x - 119f)
            most[2] = maxOf(most[2], 110f - y)
            if (calm) most[3] = maxOf(most[3], 110f - y)
        }
    }

    private val room = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
    private val paper = Canvas(room)
    private val pixels = IntArray(240 * 120)
    private val pen = Pen()
    private val dark by lazy { shades(true) }

    private fun wears(thing: Thing) = setOf(WearId(thing.name))

    private fun wrong(looks: List<Pair<Pet, Look>>, frames: Int): List<String> =
        reach(looks, frames).mapIndexedNotNull { i, all -> wrong(looks[i].first, looks[i].second, all) }

    private fun wrong(pet: Pet, look: Look, all: FloatArray): String? {
        val room = pet.room(look)
        val calm = all[3]
        return "${pet.title} $look needs ${all.take(3)} $calm and has $room".takeIf { all[0] > room.left + 1f || all[1] > room.right + 1f || all[2] > minOf(room.high + 6f, Highest) || calm > room.calm + 4f }
    }

    @Test
    fun `no form leaves the room it asks for`() {
        assertEquals("", wrong(Pet.entries.flatMap { pet -> (0..3).map { pet to Look(it) } }, 40).joinToString("\n"))
    }

    @Test
    fun `nothing that is worn leaves the room it asks for`() {
        val looks = Pet.entries.flatMap { pet -> pet.fit.things.flatMap { thing -> listOf(0, 3).map { pet to Look(it, wears(thing)) } } }
        assertEquals("", wrong(looks, 9).joinToString("\n"))
    }

    @Test
    fun `there is a place for every look, on a small phone and beside words`() {
        for (pet in Pet.entries) for (stage in 0..3) for (wear in listOf(emptySet<WearId>()) + pet.fit.things.map(::wears)) {
            val room = pet.room(Look(stage, wear))
            for (high in listOf(room.high, room.calm)) {
                assertEquals("${pet.title} $stage $wear", 1f, seatOf(296f, 200f, 0f, 0f, 0f, room.left, room.right, high, false).rise)
                assertEquals("${pet.title} $stage $wear", 1f, seatOf(388f, 24f, 180f, 388f, 24f, room.left, room.right, high, false).rise)
            }
        }
        for (pet in Pet.entries) assertEquals(Room(pet.left, pet.right, pet.high, pet.calm), pet.room(Look.Young))
    }

    private fun seen(pet: Pet, look: Look, mood: Mood, form: Float = look.stage.toFloat()): Int {
        room.eraseColor(0)
        pen.at(paper, dark, 120f, 90f, 1f, 1f, look, form) { behind(pet, mood) }
        pen.at(paper, dark, 120f, 90f, 1f, 1f, look, form) { before(pet, mood) }
        return pixels.also { room.getPixels(it, 0, 240, 0, 0, 240, 120) }.contentHashCode()
    }

    @Test
    fun `each form looks different in every feeling, and so does one that is just growing`() {
        for (pet in Pet.entries) for (feeling in Feeling.entries) {
            val mood = mood(feeling)
            assertEquals("${pet.title} $feeling", 4, (0..3).map { seen(pet, Look(it), mood) }.toSet().size)
            if (feeling == Feeling.Idle) assertEquals(pet.title, 7, (0..6).map { seen(pet, Look(3), mood, it / 2f) }.toSet().size)
        }
    }

    @Test
    fun `what suits a pet is seen on it in every form, and nothing else`() {
        val mood = mood(Feeling.Idle)
        for (pet in Pet.entries) for (stage in 0..3) {
            val bare = seen(pet, Look(stage), mood)
            for (thing in Thing.entries) assertEquals("${pet.title} $stage $thing", pet.suits(WearId(thing.name)), seen(pet, Look(stage, wears(thing)), mood) != bare)
        }
    }

    @Test
    fun `a hat goes along with a jump, and a cushion stays where it lies`() {
        fun top(pet: Pet, thing: Thing, feeling: Feeling): Int {
            val mood = mood(feeling)
            seen(pet, Look(), mood)
            val bare = pixels.copyOf()
            seen(pet, Look(0, wears(thing)), mood)
            return pixels.indices.first { pixels[it] != bare[it] } / 240
        }
        for (pet in listOf(Pet.Hush, Pet.Soot)) {
            assertTrue(pet.title, top(pet, Thing.beanie, Feeling.Glad) < top(pet, Thing.beanie, Feeling.Idle))
            assertTrue(pet.title, top(pet, Thing.beanie, Feeling.Sleep) > top(pet, Thing.beanie, Feeling.Idle))
        }
        assertEquals(top(Pet.Hush, Thing.cushion, Feeling.Sleep), top(Pet.Hush, Thing.cushion, Feeling.Idle))
    }

    @Test
    fun `everything that can be found or worn has a picture of its own`() {
        val wide = StringBuilder()
        fun picture(name: String, draw: Pen.() -> Unit): Int {
            room.eraseColor(0)
            pen.at(paper, dark, 120f, 60f, 1f, draw = draw)
            room.getPixels(pixels, 0, 240, 0, 0, 240, 120)
            pixels.indices.filter { pixels[it] ushr 24 > 150 && (it % 240 !in 103..136 || it / 240 !in 43..76) }.takeIf { it.isNotEmpty() }?.let { out -> wide.append("$name x ${out.minOf { it % 240 } - 120}..${out.maxOf { it % 240 } - 120} y ${out.minOf { it / 240 } - 60}..${out.maxOf { it / 240 } - 60}\n") }
            assertTrue(name, pixels.count { it ushr 24 > 150 } > 60)
            return pixels.contentHashCode()
        }
        val finds = Finds.all.map { picture(it.id.key) { find(it.id.key) } }
        val wears = Wears.all.map { picture(it.id.key) { alone(it.id) } }
        assertEquals("", wide.toString())
        assertEquals(Finds.all.size + Wears.all.size, (finds + wears).toSet().size)
    }

    @Test
    fun `a frame of a grown and dressed pet makes nothing anew that one of a young one does not`() {
        val threads = java.lang.management.ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
        val id = Thread.currentThread().id
        val said = StringBuilder()
        // Only what the drawing makes on the heap counts here, and that is the same where no point of it has to be filled.
        val paper = Canvas(Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888))
        for (pet in Pet.entries) {
            /** The least of five samples. More of them can only lower it, so it ends with the first that is [enough]. */
            fun each(look: Look, enough: Long = -1L): Long {
                val mood = mood(Feeling.Work)
                repeat(400) { mood.step(1f / 60f); pen.at(paper, dark, 120f, 90f, 1f, 1f, look) { behind(pet, mood); before(pet, mood) } }
                var least = Long.MAX_VALUE
                for (sample in 0 until 5) {
                    val before = threads.getThreadAllocatedBytes(id)
                    repeat(60) { mood.step(1f / 60f); pen.at(paper, dark, 120f, 90f, 1f, 1f, look) { behind(pet, mood); before(pet, mood) } }
                    least = minOf(least, (threads.getThreadAllocatedBytes(id) - before) / 60)
                    if (least <= enough) break
                }
                return least
            }
            val young = each(Look())
            // One shader that is made anew takes more than 300.
            for (look in listOf(Look(3), Look(3, pet.fit.things.map { WearId(it.name) }.toSet()))) each(look, young + 150).let { if (it > young + 150) said.append("${pet.title} $look $it, and young $young\n") }
        }
        assertEquals("", said.toString())
    }
}
