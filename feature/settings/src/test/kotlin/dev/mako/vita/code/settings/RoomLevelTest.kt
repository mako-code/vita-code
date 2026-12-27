package dev.mako.vita.code.settings

import android.graphics.Bitmap
import android.graphics.Canvas
import android.provider.Settings.Global
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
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
        page = StrandPage(dark = dark, rtl = rtl, prepare = {
            File(context.filesDir, "growth.json").writeText(WireJson.encodeToString(Growth.serializer(), Growth(pets = mapOf("soot" to Kept(total, today - 9, 9)), earned = mapOf(BadgeId("firstwords") to listOf(today - 1)), today = wishes, from = 1L)))
            if (seen != null) prefs[SeenTotals] = mapOf("soot" to seen)
            prefs[SeenForms] = mapOf("soot" to stageOf(levelOf(seen ?: total)))
            if (told != null) { prefs[CarePrefs.told] = mapOf("soot" to told, "soot/stage" to stageOf(told)); prefs[CarePrefs.forms] = mapOf("soot" to stageOf(told)) }
            prefs[PlayPrefs.pet] = Pet.Soot
            val end = System.currentTimeMillis() + 10_000
            while (growth.growth.value.of(Pet.Soot).total != total && System.currentTimeMillis() < end) Thread.sleep(5)
        }) { Settings(route) }
        if (rests) { page.ready(); page.turn(60) }
    }

    private fun nodes(): List<SemanticsNode> = page.semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
    private fun words() = nodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text.replace('\u00a0', ' ') } }
    private fun says(words: String) = nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { words in it.text.replace('\u00a0', ' ') } }.boundsInRoot
    private val total get() = page.graph.growth.growth.value.of(Pet.Soot).total
    private val kept get() = page.graph.prefs[SeenTotals]["soot"]

    private fun stroke() {
        val before = total
        page.graph.growth.did(Deed.Care, "${System.nanoTime()}", How.Stroke)
        val end = System.currentTimeMillis() + 10_000
        while (total == before && System.currentTimeMillis() < end) Thread.sleep(2)
    }

    /** How bright each strip of 4 dp of the line is, left and right of the pet. */
    private fun line(picture: Bitmap, pet: Rect): FloatArray {
        val wide = (4 * density).toInt()
        val foot = pet.bottom - 10f * density
        return FloatArray(picture.width / wide) { strip ->
            val x = strip * wide
            if (x + wide > pet.left - 14f * density && x < pet.right + 14f * density) return@FloatArray 0f
            light(picture, x, (foot - 14f * density).toInt(), wide, (40 * density).toInt())
        }
    }

    private fun light(picture: Bitmap, x: Int, y: Int, wide: Int, high: Int): Float {
        val all = IntArray(wide * high).also { picture.getPixels(it, 0, wide, x, y, wide, high) }
        return all.sumOf { (it shr 8 and 255) } / all.size.toFloat()
    }

    /** How much of the ink in [place] is somewhere else in [b] than in [a]: 0 nothing, about 1.5 when all figures are others. */
    private fun changed(a: Bitmap, b: Bitmap, place: Rect): Float {
        var moved = 0L; var ink = 0L
        val ground = a.getPixel(2, place.top.toInt()) shr 8 and 255
        for (y in place.top.toInt() until place.bottom.toInt() step 2) for (x in place.left.toInt() until place.right.toInt() step 2) {
            val one = a.getPixel(x, y) shr 8 and 255; val other = b.getPixel(x, y) shr 8 and 255
            moved += abs(one - other); ink += abs(one - ground)
        }
        return moved.toFloat() / ink
    }

    private class Way(val pictures: List<Bitmap>, val line: List<Float>, val figures: List<Float>)

    /** The next [frames] pictures, and how much of the line and of the figures changes from each to the next. */
    private fun way(frames: Int): Way {
        val pictures = arrayListOf(page.picture())
        repeat(frames) { page.turn(1); pictures += page.picture() }
        val all = pictures.zipWithNext(::change)
        return Way(pictures, all.map { it.first }, all.map { it.second })
    }

    /** What is another in [b] than in [a]: how much brighter or darker the whole line is, and how much of the figures. */
    private fun change(a: Bitmap, b: Bitmap): Pair<Float, Float> {
        val pet = nodes().first { "Soot" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.boundsInRoot
        val head = says("Soot · Level")
        val places = listOf(head, Rect(head.left, head.bottom + 4f * density, page.root.width.toFloat(), says("Today").bottom))
        val before = line(a, pet); val now = line(b, pet)
        return before.indices.sumOf { abs(before[it] - now[it]).toDouble() }.toFloat() / before.count { it > 0f } to places.maxOf { changed(a, b, it) }
    }

    private fun save(name: String, way: Way, from: Int, each: Int) {
        val folder = File(System.getenv("VITA_PICTURES") ?: return).apply { mkdirs() }
        val some = way.pictures.drop(from).filterIndexed { index, _ -> index % each == 0 }.take(20)
        val high = (says("Today").bottom + 8 * density).toInt()
        val sheet = Bitmap.createBitmap(some[0].width / 2 * 5, high / 2 * ((some.size + 4) / 5), Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        some.forEachIndexed { i, one -> canvas.save(); canvas.translate((i % 5 * (one.width / 2)).toFloat(), (i / 5 * (high / 2)).toFloat()); canvas.clipRect(0, 0, one.width / 2, high / 2); canvas.scale(0.5f, 0.5f); canvas.drawBitmap(one, 0f, 0f, null); canvas.restore() }
        File(folder, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /**
     * The light goes no further from one picture to the next than a part of all that changes, which at once would be the
     * whole of it. The figures are on their way for a while, neither what they were nor what they will be.
     */
    private fun smooth(way: Way, figures: Boolean = true) {
        val first = way.pictures.first(); val last = way.pictures.last()
        val whole = change(first, last).first
        assertTrue("the light goes ${way.line.max()} of $whole in one picture, ${way.line}", whole > 2 * Most && way.line.max() < Most)
        assertTrue("nobody could follow it, ${way.line}", way.line.count { it > 0.2f } > 20)
        val between = way.pictures.count { change(first, it).second > 0.05f && change(last, it).second > 0.05f }
        if (figures) assertTrue("$between pictures of figures on their way, ${way.figures}", between in 8..40)
    }

    @Test
    fun `a level is one movement, and no picture of it jumps`() {
        room(experienceOf(12) - 1)
        assertTrue("${words()}", "Soot · Level 11" in words())
        stroke()
        val way = way(150)
        save("room-level", way, 0, 6)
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
        val way = way(110)
        save("room-gain", way, 0, 5)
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
        val way = way(210)
        save("room-since", way, 10, 8)
        assertTrue("${words()}", "Soot · Level 12" in words() && "300 XP" in words())
        assertTrue("never by way of the levels between ${way.line}", way.line.max() < Most)
        assertEquals(total, kept)
        assertEquals("it has grown in it", 1, page.graph.prefs[SeenForms]["soot"])
        assertEquals("the message box says none of it again", listOf(12, 1), listOf("soot", "soot/stage").map { page.graph.prefs[CarePrefs.told][it] })
        assertEquals("and does not let it grow again", 1, page.graph.prefs[CarePrefs.forms]["soot"])
        assertTrue("and then the page rests", way.line.takeLast(30).all { it < 0.02f })
        page.end()

        room(experienceOf(12) + 90, rests = false)
        page.turn(20)
        assertTrue("${words()}", "Soot · Level 12" in words())
        assertTrue("the next time it simply is so", way(80).run { line.all { it < 0.02f } && figures.all { it < 0.01f } })
    }

    @Test
    fun `a level that was told on the message box has had its moment, and only the light goes on`() {
        room(experienceOf(12) + 200, seen = experienceOf(9) + 200, told = 12, rests = false)
        page.turn(20)
        assertTrue("it says at once how it is: ${words()}", "Soot · Level 12" in words() && "190 XP" in words())
        val way = way(140)
        save("room-told", way, 10, 6)
        assertTrue("${way.figures}", way.figures.all { it < 0.01f })
        assertTrue("the light sets out in its new level: ${way.line}", way.line.count { it > 0.1f } > 8)
        val pet = nodes().first { "Soot" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.boundsInRoot
        val far = way.pictures.map { line(it, pet).takeLast(10).max() }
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
        val way = way(150)
        save("room-level-rtl", way, 0, 6)
        smooth(way)
    }

    private companion object {
        /** So much of its brightness, of 255, the line may win or lose from one picture to the next. */
        const val Most = 7f
    }
}
