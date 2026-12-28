package dev.mako.vita.code.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings.Global
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.care.untold
import dev.mako.vita.code.ui.play.grow.SeenForms
import dev.mako.vita.code.ui.play.grow.SeenTotals
import dev.mako.vita.code.ui.play.grow.of
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.play.BadgeId
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.News
import dev.mako.vita.protocol.play.Today
import dev.mako.vita.protocol.play.WishId
import dev.mako.vita.protocol.play.experienceOf
import dev.mako.vita.protocol.play.levelOf
import dev.mako.vita.protocol.play.stageOf
import java.io.File
import java.time.LocalDate
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A gain in the room of a pet, looked at in every picture: the light under it and the figures below. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h700dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RoomLevelTest {
    private lateinit var page: StrandPage
    private val density get() = page.root.resources.displayMetrics.density

    @After fun end() = page.end()

    /** The room of a pet with [total], as it is long after it was opened. [seen] is what it had when somebody was there last. */
    private fun room(total: Long, seen: Long? = total, told: Int? = null, dark: Boolean = true, rtl: Boolean = false, rests: Boolean = true, route: String = SettingsPages.Play) {
        val today = LocalDate.now().toEpochDay()
        // The wishes of a day bring something too, and each day has others. This one always has the same.
        val wishes = Today(today, System.currentTimeMillis(), wishes = listOf("stroke", "hello", "read").map(::WishId))
        val saved = Growth(pets = mapOf("soot" to Kept(total, today - 9, 9)),
            earned = mapOf(BadgeId("firstwords") to listOf(today - 1)), today = wishes, from = 1L)
        File(RuntimeEnvironment.getApplication().filesDir, "growth.json").writeText(WireJson.encodeToString(Growth.serializer(), saved))
        page = StrandPage(dark = dark, rtl = rtl, prepare = {
            if (seen != null) prefs[SeenTotals] = mapOf("soot" to seen)
            prefs[SeenForms] = mapOf("soot" to stageOf(levelOf(seen ?: total)))
            if (told != null) { prefs[CarePrefs.told] = mapOf("soot" to told, "soot/stage" to stageOf(told)); prefs[CarePrefs.forms] = mapOf("soot" to stageOf(told)) }
            prefs[PlayPrefs.pet] = Pet.Soot
            awaitGrowth { it == total }
        }) { Settings(route) }
        if (rests) { page.ready(); page.turn(60) }
    }

    private fun Graph.awaitGrowth(reached: (Long) -> Boolean) = runBlocking {
        withTimeout(10_000) { growth.growth.first { reached(it.of(Pet.Soot).total) } }
    }

    private fun nodes(): List<SemanticsNode> = page.semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
    private fun words() = nodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text.replace('\u00a0', ' ') } }
    private fun says(words: String) = nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { words in it.text.replace('\u00a0', ' ') } }.boundsInRoot
    private val total get() = page.graph.growth.growth.value.of(Pet.Soot).total
    private val kept get() = page.graph.prefs[SeenTotals]["soot"]

    private fun stroke() {
        val before = total
        page.graph.growth.did(Deed.Care, "${System.nanoTime()}", How.Stroke)
        page.graph.awaitGrowth { it > before }
    }

    /** What is compared of one picture: the light of its line, and of each place the ink on every second pixel and its ground. */
    private class Seen(val line: FloatArray, val ink: List<ByteArray>, val ground: List<Int>)

    /** Keep one drawing surface. Only the green channel of the text band is needed once
     * the line has been measured. A new level can change the width of the text, so apply
     * the final horizontal bounds to every frame, including the first one. */
    private inner class Way(frames: Int, sheet: Sheet?) {
        private val pet = petBounds()
        private val width = page.root.width
        private val top = says("Soot · Level").top.toInt()
        private val bottom = says("Today").bottom.toInt()

        private val seen: List<Seen> = run {
            val picture = page.picture()
            val canvas = Canvas(picture)
            val band = IntArray(width * (bottom - top))
            val strip = IntArray(width * (40 * density).toInt())
            val samples = List(frames + 1) { frame ->
                if (frame > 0) {
                    page.frame()
                    picture.eraseColor(0)
                    page.root.draw(canvas)
                }
                sheet?.draw(frame, picture)
                picture.getPixels(band, 0, width, 0, top, width, bottom - top)
                light(picture, strip) to ByteArray(band.size) { (band[it] shr 8).toByte() }
            }
            sheet?.save()
            val head = says("Soot · Level")
            assertEquals(pet, petBounds())
            assertEquals(top, head.top.toInt())
            assertEquals(bottom, says("Today").bottom.toInt())
            val places = listOf(head, Rect(head.left, head.bottom + 4f * density, width.toFloat(), bottom.toFloat()))
            samples.map { (line, green) ->
                Seen(line, places.map { ink(green, it) }, places.map { green[(it.top.toInt() - top) * width + 2].toInt() and 255 })
            }
        }

        private fun petBounds() = nodes().first { "Soot" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.boundsInRoot
        val indices get() = seen.indices
        /** How bright each strip of 4 dp of the line is, left and right of the pet. */
        val lights: List<FloatArray> get() = seen.map { it.line }
        val line = seen.indices.drop(1).map { lineChange(it - 1, it) }
        val figures = seen.indices.drop(1).map { figureChange(it - 1, it) }

        private fun light(picture: Bitmap, pixels: IntArray): FloatArray {
            val wide = (4 * density).toInt()
            val high = pixels.size / width
            val y = (pet.bottom - 24f * density).toInt()
            picture.getPixels(pixels, 0, width, 0, y, width, high)
            return FloatArray(width / wide) { strip ->
                val x = strip * wide
                if (x + wide > pet.left - 14f * density && x < pet.right + 14f * density) return@FloatArray 0f
                var light = 0
                for (row in 0 until high) {
                    val first = row * width + x
                    for (i in first until first + wide) light += pixels[i] shr 8 and 255
                }
                light.toFloat() / (wide * high)
            }
        }

        private fun ink(green: ByteArray, place: Rect): ByteArray {
            val start = place.top.toInt()
            val left = place.left.toInt()
            val across = (place.right.toInt() - left + 1) / 2
            val down = (place.bottom.toInt() - start + 1) / 2
            val first = (start - top) * width + left
            return ByteArray(across * down) { green[first + it / across * 2 * width + it % across * 2] }
        }

        /** How much brighter or darker the whole line is in picture [b] than in [a]. */
        fun lineChange(a: Int, b: Int): Float {
            val before = seen[a].line; val now = seen[b].line
            return before.indices.sumOf { abs(before[it] - now[it]).toDouble() }.toFloat() / before.count { it > 0f }
        }

        /** How much of the ink of the figures is somewhere else in picture [b] than in [a]: 0 nothing, about 1.5 when all figures are others. */
        fun figureChange(a: Int, b: Int): Float = seen[a].ink.indices.maxOf { place ->
            val ones = seen[a].ink[place]; val others = seen[b].ink[place]; val ground = seen[a].ground[place]
            var moved = 0L; var ink = 0L
            for (at in ones.indices) {
                val one = ones[at].toInt() and 255; val other = others[at].toInt() and 255
                moved += abs(one - other); ink += abs(one - ground)
            }
            moved.toFloat() / ink
        }
    }

    /** Optional contact sheet. Copy its thumbnails while the drawing is available. */
    private inner class Sheet(private val file: File, frames: Int, private val from: Int, private val each: Int) {
        private val width = page.root.width / 2
        private val height = (says("Today").bottom + 8 * density).toInt() / 2
        private val size = minOf(20, (frames - from) / each + 1)
        private val sheet = Bitmap.createBitmap(width * 5, height * ((size + 4) / 5), Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(sheet)

        fun draw(frame: Int, picture: Bitmap) {
            if (frame < from || (frame - from) % each != 0) return
            val index = (frame - from) / each
            if (index >= size) return
            canvas.save()
            canvas.translate((index % 5 * width).toFloat(), (index / 5 * height).toFloat())
            canvas.clipRect(0, 0, width, height)
            canvas.scale(0.5f, 0.5f)
            canvas.drawBitmap(picture, 0f, 0f, null)
            canvas.restore()
        }

        fun save() {
            file.parentFile?.mkdirs()
            file.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun way(frames: Int, name: String? = null, from: Int = 0, each: Int = 6): Way {
        val folder = System.getenv("VITA_PICTURES")
        val sheet = if (name != null && folder != null) Sheet(File(folder, "$name.png"), frames, from, each) else null
        return Way(frames, sheet)
    }

    /**
     * The light goes no further from one picture to the next than a part of all that changes, which at once would be the
     * whole of it. The figures are on their way for a while, neither what they were nor what they will be.
     */
    private fun smooth(way: Way, figures: Boolean = true) {
        val last = way.indices.last
        val whole = way.lineChange(0, last)
        assertTrue("the light goes ${way.line.max()} of $whole in one picture, ${way.line}", whole > 2 * Most && way.line.max() < Most)
        assertTrue("nobody could follow it, ${way.line}", way.line.count { it > 0.2f } > 20)
        val between = way.indices.count { way.figureChange(0, it) > 0.05f && way.figureChange(last, it) > 0.05f }
        if (figures) assertTrue("$between pictures of figures on their way, ${way.figures}", between in 8..40)
    }

    @Test
    fun `a level is one movement, and no picture of it jumps`() {
        room(experienceOf(12) - 1)
        assertTrue("${words()}", "Soot · Level 11" in words())
        stroke()
        val way = way(150, "room-level")
        assertTrue("${words()}", "Soot · Level 12" in words())
        assertEquals(total, kept)
        smooth(way)
        assertTrue("it is over after two seconds, and then the page rests: ${way.line}", way.line.drop(125).all { it < 0.02f } && way.figures.drop(60).all { it < 0.01f })
    }

    @Test
    fun `any gain moves the light and rolls the figures`() {
        room(experienceOf(12) + 60, dark = false)
        assertTrue("${words()}", "330 XP" in words() && "0 XP" in words())
        stroke()
        val way = way(110, "room-gain", each = 5)
        assertTrue("${words()}", "315 XP" in words() && "15 XP" in words() && "Soot · Level 12" in words())
        // It is a short way, so all of it is compared with what one picture may show.
        assertTrue("${way.line}", way.line.max() < 1f && way.line.count { it > 0.02f } > 20)
        assertTrue("${way.figures}", way.figures.count { it > 0.01f } > 8)
        assertEquals(total, kept)
    }

    @Test
    fun `what came since the last visit is shown once, several levels and a new form in one moment`() {
        room(experienceOf(12) + 90, seen = experienceOf(9) + 200, rests = false)
        page.turn(20)
        assertTrue("it opens as it was: ${words()}", "Soot · Level 9" in words())
        assertEquals("nobody has seen it yet", experienceOf(9) + 200, kept)
        val way = way(210, "room-since", from = 10, each = 8)
        assertTrue("${words()}", "Soot · Level 12" in words() && "300 XP" in words())
        assertTrue("never by way of the levels between ${way.line}", way.line.max() < Most)
        assertEquals(total, kept)
        assertEquals("it has grown in it", 1, page.graph.prefs[SeenForms]["soot"])
        assertEquals("the message box says none of it again", listOf(12, 1), listOf("soot", "soot/stage").map { page.graph.prefs[CarePrefs.told][it] })
        assertEquals("and does not let it grow again", 1, page.graph.prefs[CarePrefs.forms]["soot"])
        assertTrue("and then the page rests", way.line.takeLast(30).all { it < 0.02f })
        // A saved pet starts loading as soon as the graph exists. Reopen what the page
        // actually saved, without rewriting the growth file while that read is in flight.
        val expected = page.graph.prefs.only(PlayPrefs.pet, SeenTotals, SeenForms, CarePrefs.told, CarePrefs.forms)
        val file = File(page.graph.context.filesDir, "prefs.json")
        until("the previous visit was saved") {
            file.isFile && WireJson.parseToJsonElement(file.readText()).jsonObject.entries.containsAll(expected.entries)
        }
        page.end()

        page = StrandPage(prepare = { awaitGrowth { it == experienceOf(12) + 90 } }) { Settings(SettingsPages.Play) }
        page.turn(20)
        assertTrue("${words()}", "Soot · Level 12" in words())
        assertTrue("the next time it simply is so", way(80).run { line.all { it < 0.02f } && figures.all { it < 0.01f } })
    }

    @Test
    fun `a level that was told on the message box has had its moment, and only the light goes on`() {
        room(experienceOf(12) + 200, seen = experienceOf(9) + 200, told = 12, rests = false)
        page.turn(20)
        assertTrue("it says at once how it is: ${words()}", "Soot · Level 12" in words() && "190 XP" in words())
        val way = way(140, "room-told", from = 10)
        assertTrue("${way.figures}", way.figures.all { it < 0.01f })
        assertTrue("the light sets out in its new level: ${way.line}", way.line.count { it > 0.1f } > 8)
        val far = way.lights.map { it.takeLast(10).max() }
        assertTrue("it goes there, and nothing shines at the other end: $far", far.max() < far.last() + 1f)
        assertEquals(total, kept)
    }

    @Test
    fun `one more level than was told on the message box is the moment of that one`() {
        room(experienceOf(12) + 90, seen = experienceOf(9) + 200, told = 11, rests = false)
        page.turn(20)
        assertTrue("${words()}", "Soot · Level 11" in words())
        smooth(way(150))
        assertTrue("${words()}", "Soot · Level 12" in words())
    }

    @Test
    fun `points from elsewhere only let the light go on from where it stood`() {
        room(experienceOf(12) + 200, seen = experienceOf(12) + 40, rests = false)
        page.turn(20)
        assertTrue("${words()}", "190 XP" in words())
        val way = way(110)
        assertTrue("${way.figures}", way.figures.all { it < 0.01f })
        assertTrue("${way.line}", way.line.count { it > 0.1f } > 8 && way.line.max() < Most)
        assertEquals(total, kept)
    }

    @Test
    fun `achievements that were looked at are not told again`() {
        room(experienceOf(12), route = SettingsPages.Achievements)
        assertEquals(emptyList<Any>(), page.graph.growth.growth.value.untold(Pet.Kelp, page.graph.prefs[CarePrefs.told]).filterIsInstance<News.Earned>())
        assertTrue("${page.graph.prefs[CarePrefs.told]}", page.graph.prefs[CarePrefs.told].isNotEmpty())
    }

    @Test
    fun `whoever comes for the first time sees how it is`() {
        room(experienceOf(12) + 90, seen = null, rests = false)
        page.turn(20)
        assertTrue("${words()}", "Soot · Level 12" in words())
        assertTrue(way(80).figures.all { it < 0.01f })
        assertEquals(total, kept)
    }

    @Test
    fun `without animations a level is there at once`() {
        Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Global.ANIMATOR_DURATION_SCALE, 0f)
        room(experienceOf(12) - 1)
        stroke()
        val way = way(30)
        assertTrue("${words()}", "Soot · Level 12" in words())
        assertEquals("one picture and no more", 1, way.line.count { it > 0.2f })
        assertEquals(total, kept)
    }

    @Test
    fun `read from the right the light runs to the left`() {
        room(experienceOf(12) - 1, rtl = true)
        stroke()
        val way = way(150, "room-level-rtl")
        smooth(way)
    }

    private companion object {
        /** So much of its brightness, of 255, the line may win or lose from one picture to the next. */
        const val Most = 7f
    }
}
