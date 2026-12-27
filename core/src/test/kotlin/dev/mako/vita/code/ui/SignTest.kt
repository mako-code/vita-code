package dev.mako.vita.code.ui

import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.sign.Face
import dev.mako.vita.code.ui.sign.Going
import dev.mako.vita.code.ui.sign.Sign
import dev.mako.vita.code.ui.sign.SignChoice
import dev.mako.vita.code.ui.sign.SignEmoji
import dev.mako.vita.code.ui.sign.SignKind
import dev.mako.vita.code.ui.sign.SignSets
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.sign.Tiles
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.sign.blank
import dev.mako.vita.code.ui.sign.courseOf
import dev.mako.vita.code.ui.sign.phaseOf
import dev.mako.vita.code.ui.sign.signSeed
import dev.mako.vita.code.ui.sign.vanishes
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.protocol.ProjectIcon
import dev.mako.vita.protocol.ThreadStatus
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What stands for a project and why. */
class SignTest {
    private val file = File.createTempFile("signs", ".json").apply { delete() }
    private val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
    private val prefs = Prefs(file, scope)
    private fun tiles(names: () -> Set<String> = { emptySet() }) = Tiles(prefs, scope, names)
    private val tiles = tiles()

    @After fun end() { scope.cancel(); file.delete() }

    private fun project(title: String, own: ProjectIcon? = null, picture: Boolean = false, id: String = title) =
        TileProject("mac/$id", title, own, if (picture) AssetRef.projectIcon("mac", "/$id", null) else null)

    private fun Tiles.sign(title: String): Sign = (face(project(title)) as Face.Wave).sign
    private val thirty = List(30) { "project-$it" }

    @Test fun `a name has the same shape on every computer`() {
        // Worked out by hand with the function of the drawing, so another way to hash would be noticed.
        assertEquals(0x811C9DC5.toInt(), signSeed(""))
        assertEquals(0xE40C292C.toInt(), signSeed("a"))
        assertEquals(tiles.sign("Pocket"), tiles.sign("Pocket"))
        assertEquals("another computer has the same project", tiles.face(project("Pocket", id = "1")), tiles.face(project("Pocket", id = "2")))
    }

    @Test fun `a sign stays after the next start, whatever came in between`() {
        val before = thirty.take(9).associateWith { tiles.sign(it) }
        val later = tiles()
        thirty.reversed().forEach { later.sign(it) }
        assertEquals(before, before.keys.associateWith { later.sign(it) })
    }

    @Test fun `no two projects have the same colors while there are colors left`() {
        val sets = thirty.map { tiles.sign(it).set }
        assertEquals(SignSets.size, sets.take(SignSets.size).toSet().size)
        assertEquals("after that none is used a third time", 2, sets.groupingBy { it }.eachCount().values.max())
        assertEquals("and no two signs are the same", 30, thirty.map { tiles.sign(it) }.toSet().size)
    }

    @Test fun `a color somebody chose is not given to another project`() {
        val free = tiles.setOf("one")
        val other = Prefs(File(file.path + "2"), scope).let { fresh -> Tiles(fresh, scope) { emptySet() } }
        other.choose(listOf(project("two")), SignChoice(SignKind.Wave, set = free))
        assertNotEquals(free, other.setOf("one"))
    }

    @Test fun `names that are gone make room`() {
        var now = SignSets.indices.map { "old-$it" }.toSet()
        val tiles = tiles { now }
        now.forEach { tiles.sign(it) }
        now = setOf("old-0", "new")
        val kept = tiles.sign("old-0")
        assertNotEquals(kept.set, tiles.sign("new").set)
        assertEquals(kept, tiles.sign("old-0"))
    }

    @Test fun `what was set for a project comes before its sign`() {
        val emoji = ProjectIcon("emoji", emoji = "🛒")
        for (show in listOf(TileShow.SignProgress, TileShow.Sign)) {
            prefs[TilePrefs.show] = show
            assertEquals(Face.Glyph("🛒"), tiles.face(project("Shop", emoji, picture = true)))
            assertEquals(Face.Glyph("SH"), tiles.face(project("Shop", ProjectIcon("monogram", text = "SH"))))
            assertTrue(tiles.face(project("Shop", picture = true)) is Face.Picture)
            assertTrue("an icon this phone can't draw", tiles.face(project("Shop", ProjectIcon("lucide", name = "star"))) is Face.Wave)
        }
        prefs[TilePrefs.pictures] = false
        assertTrue("pictures are off", tiles.face(project("Shop", picture = true)) is Face.Wave)
        assertEquals("an emoji is no picture", Face.Glyph("🛒"), tiles.face(project("Shop", emoji, picture = true)))
    }

    @Test fun `letters and emoji for all of them`() {
        prefs[TilePrefs.show] = TileShow.Letter
        assertEquals(Face.Glyph("S"), tiles.face(project("shop", ProjectIcon("emoji", emoji = "🛒"), picture = true)))
        assertEquals(Face.Glyph("·"), tiles.face(project("---")))
        prefs[TilePrefs.show] = TileShow.Emoji
        assertEquals(Face.Glyph("🛒"), tiles.face(project("shop", ProjectIcon("emoji", emoji = "🛒"))))
        val given = thirty.take(SignSets.size).map { (tiles.face(project(it)) as Face.Glyph).text }
        assertEquals("each has its own", given.size, given.toSet().size)
        assertEquals(SignSets.size * 2, SignEmoji.toSet().size)
    }

    @Test fun `a choice for one project wins, and only for that one`() {
        val shop = project("Shop", ProjectIcon("emoji", emoji = "🛒"), picture = true)
        prefs[TilePrefs.show] = TileShow.Letter
        tiles.choose(listOf(shop), SignChoice(SignKind.Emoji, emoji = "🍋"))
        assertEquals(Face.Glyph("🍋"), tiles.face(shop))
        assertEquals(Face.Glyph("S"), tiles.face(project("Shop", id = "other")))
        tiles.choose(listOf(shop), SignChoice(SignKind.Wave, WaveSet.Coral, shape = 2))
        val wave = tiles.face(shop) as Face.Wave
        assertEquals(WaveSet.Coral, wave.sign.set)
        assertNotEquals(signSeed("Shop"), wave.sign.seed)
        prefs[TilePrefs.pictures] = false
        tiles.choose(listOf(shop), SignChoice(SignKind.Picture))
        assertTrue("also with pictures off", tiles.face(shop) is Face.Picture)
        assertEquals("kept for the next start", tiles.face(shop), tiles().face(shop))
        tiles.choose(listOf(shop), null)
        assertEquals(Face.Glyph("S"), tiles.face(shop))
    }

    @Test fun `the stream tells what goes on`() {
        for (works in listOf(ThreadStatus.Working, ThreadStatus.Preparing, ThreadStatus.Waiting)) assertEquals(Going.Works, Going.of(works))
        for (asks in listOf(ThreadStatus.Approval, ThreadStatus.Input, ThreadStatus.Action, ThreadStatus.Request)) assertEquals(Going.Waits, Going.of(asks))
        for (bad in listOf(ThreadStatus.Failed, ThreadStatus.Limited)) assertEquals(Going.Failed, Going.of(bad))
        for (still in listOf(ThreadStatus.Done, ThreadStatus.Ready, ThreadStatus.Offline, ThreadStatus.Connecting, null)) assertEquals(Going.Rests, Going.of(still))
    }

    @Test fun `each thread begins at a place of its own, the same after every start`() {
        val places = List(100) { phaseOf("mac:thread-$it") }
        assertEquals(places, List(100) { phaseOf("mac:thread-$it") })
        assertTrue(places.all { it >= 0f && it < 1f })
        assertTrue("they are spread over the whole way", (0 until 4).all { part -> places.count { (it * 4).toInt() == part } in 12..40 })
        assertTrue("neighbors are seldom alike", places.zipWithNext().count { (a, b) -> kotlin.math.abs(a - b) < 0.04f } < 15)
    }

    @Test fun `threads without a project do not all look the same, and there are only a few looks`() {
        val courses = List(350) { courseOf("mac:thread-$it") }
        assertEquals(courses, List(350) { courseOf("mac:thread-$it") })
        assertEquals("each of them is drawn once", 12, courses.toSet().size)
        assertTrue("neighbors are seldom alike", courses.zipWithNext().count { (a, b) -> a == b } < 60)
    }

    @Test fun `a picture that can't be seen on its card is found out`() {
        val graphite = Color(0xFF222428)
        val paper = Color(0xFFF5F5F6)
        fun picture(vararg parts: Pair<Long, Int>) = parts.flatMap { (color, count) -> List(count) { color.toInt() } }.toIntArray()
        val clear = 0x00000000L
        val black = 0xFF101010
        val white = 0xFFFFFFFF
        assertTrue("a black logo", vanishes(picture(clear to 60, black to 40), graphite))
        assertFalse(vanishes(picture(clear to 60, black to 40), paper))
        assertTrue("a white logo on paper", vanishes(picture(clear to 60, white to 40), paper))
        assertFalse(vanishes(picture(clear to 60, white to 40), graphite))
        assertFalse("a white letter on black", vanishes(picture(black to 80, white to 20), graphite))
        assertFalse("a white letter on a ground like the window's", vanishes(picture(0xFF0E8A7D to 88, white to 12), paper))
        assertFalse("a thin white letter on a tile that is near to the window", vanishes(picture(clear to 6, 0xFF007C70 to 91, white to 3), Color(0xFF363636)))
        assertTrue("the same tile without a letter", vanishes(picture(clear to 6, 0xFF007C70 to 94), Color(0xFF363636)))
        assertFalse("a yellow sign on black", vanishes(picture(black to 93, 0xFFFFD34E to 7), graphite))
        assertTrue("a speck of color", vanishes(picture(clear to 50, black to 48, 0xFFFF7040 to 2), graphite))
        assertTrue("dark blue", vanishes(picture(clear to 50, 0xFF141A40 to 50), graphite))
        assertTrue("half seen through", vanishes(picture(clear to 50, 0x60000000L to 50), graphite))
        assertFalse("nothing in it at all", vanishes(picture(clear to 100), graphite))
        assertTrue("so its wave stands there", blank(picture(clear to 99, 0x10FFFFFFL to 1)))
        assertFalse("a hairline", blank(picture(clear to 98, 0x50FFFFFFL to 2)))
    }
}
