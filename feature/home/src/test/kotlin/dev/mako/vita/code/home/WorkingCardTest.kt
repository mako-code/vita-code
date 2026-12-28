package dev.mako.vita.code.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.BoardEntry
import dev.mako.vita.protocol.BoardRow
import dev.mako.vita.protocol.BoardSection
import dev.mako.vita.protocol.HomeThread
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ThreadSection
import dev.mako.vita.protocol.ThreadShell
import dev.mako.vita.protocol.ThreadStatus
import java.io.File
import java.time.Instant
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun View.picture() = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }

/** The parts of a line of pixels that are not of the color [ground], as their first and last pixel. */
private fun IntArray.blocks(ground: Int): List<IntRange> = buildList {
    var from = -1
    for (at in 0..this@blocks.size) {
        val filled = at < this@blocks.size && this@blocks[at] != ground
        if (filled && from < 0) from = at
        if (!filled && from >= 0) { add(from..<at); from = -1 }
    }
}

class SectionNameTest {
    private fun row(status: ThreadStatus) = BoardRow(BoardEntry(HomeThread("a", ThreadShell(id = status.name, projectId = "p", title = "t", modelSelection = ModelSelection("codex", "m"), createdAt = 1)), BoardSection.Now, status), BoardSection.Now)

    @Test
    fun `the heading stays available even when the headline is about the same work`() {
        val works = listOf(row(ThreadStatus.Working))
        val asks = listOf(row(ThreadStatus.Approval))
        assertEquals(R.string.home_board_working, sectionName(BoardSection.Now, works))
        assertEquals(R.string.home_board_working, sectionName(BoardSection.Now, works + asks))
        assertEquals(R.string.home_board_waiting, sectionName(BoardSection.Now, asks))
        assertEquals(R.string.home_board_finished, sectionName(BoardSection.Finished, works))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StepsBarTest {
    @Test
    fun `a few steps are segments, and many are one line with a share`() {
        var plan by mutableStateOf(PlanProgress(2, 5, null))
        HomeStage { Box(Modifier.padding(top = 100.dp, start = 80.dp, end = 32.dp)) { StepsBar(plan, works = true) } }.use { stage ->
            fun line(): Pair<List<IntRange>, IntArray> {
                stage.rest(600)
                val pixels = IntArray(stage.root.width).also { stage.root.picture().getPixels(it, 0, it.size, 0, (101.5f * stage.density).toInt(), it.size, 1) }
                return pixels.blocks(pixels[0]) to pixels
            }
            val (five, colors) = line()
            assertEquals(5, five.size)
            val shades = five.map { colors[(it.first + it.last) / 2] }
            assertEquals("done, done, the one it is at, and two to come", listOf(0, 0, 2, 3, 3), shades.map(shades::indexOf))
            plan = PlanProgress(5, 20, null)
            val (twenty, long) = line()
            val bar = twenty.single()
            val filled = (bar.first..bar.last).count { long[it] == long[bar.first + 9] } / (bar.last - bar.first + 1f)
            assertEquals("a quarter of it", 0.25f, filled, 0.02f)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class OnwardClockTest {
    @Test
    fun `a clock waits for a computer that is a little behind, and never goes back a second`() {
        var time = 100_000L
        var said = -1L
        HomeStage { said = elapsed(since = 90_000, clock = { time }, fine = true) }.use { stage ->
            fun at(now: Long): Long { time = now; stage.rest(1_100); return said }
            assertEquals(10, at(100_000))
            assertEquals("the computer has told its time, which is a second less", 10, at(99_200))
            assertEquals(11, at(101_300))
            assertEquals("a phone that was wrong by a lot is put right", 5, at(95_000))
        }
    }
}

/** The clock of a row counts on, and the row stays as it is. */
abstract class ClockRoomTest {
    private val times = listOf(9L, 10, 59, 60, 599, 600, 3_599, 3_600, 86_340)

    private fun row(title: String, since: Long) = ThreadRow(
        key = "a:1", environmentId = "a", threadId = "1", section = ThreadSection.Active, title = title, status = RowStatus("Working", ThreadStatus.Working, since), time = "", note = null, messageId = null,
        mark = ProjectMark("S"), project = "Shop", machine = null, branch = null, worktree = false, pull = null, issues = emptyList(), providers = emptyList(), subagents = 0,
        pinned = true, queued = false, pending = false, pressure = null, unread = false, stale = false, retitling = false, group = null, lastOfGroup = false, swipe = null, launching = false,
    )

    @Test
    fun `a name of any length has the same lines at every time`() {
        val words = "Move the payments of the shop to the new page"
        var title by mutableStateOf("")
        val high = IntArray(times.size)
        HomeStage { Column(Modifier.verticalScroll(rememberScrollState())) { times.forEachIndexed { index, seconds ->
            val since = remember(title) { System.currentTimeMillis() - seconds * 1_000 }
            Box(Modifier.onSizeChanged { high[index] = it.height }) { ThreadBeat(row(title, since), Word("Shop"), fine = true) }
        } } }.use { stage ->
            for (font in listOf(1f, 1.3f)) {
                stage.font = font
                val seen = HashSet<Int>()
                for (length in 8..words.length) {
                    title = words.take(length).trim()
                    stage.rest(32)
                    assertEquals("“$title” at $font: ${high.toList()}", 1, high.distinct().size)
                    seen += high[0]
                }
                assertTrue("some of them take one line and some two: $seen", seen.size > 1)
            }
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClockRoomEnglishTest : ClockRoomTest()

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClockRoomGermanTest : ClockRoomTest()

/** Follows threads from the card of those who work to the one below it, and back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingCardTest {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)
    private fun HomeStage.y(words: String): Float? = places(Regex("^" + Regex.escape(words) + "$")).values.firstOrNull()

    private class Card(val from: Int, val to: Int, /** It has the color of the wave. */ val lit: Boolean) {
        operator fun contains(y: Float?) = y != null && y > from && y < to
        val high get() = to - from
        override fun toString() = "$from to $to${if (lit) ", lit" else ""}"
    }

    /** The cards beside their words, in dp. The color of the page is the one at the very edge. */
    private fun HomeStage.cards(): List<Card> {
        val picture = root.picture()
        val pixels = IntArray(picture.height).also { picture.getPixels(it, 0, 1, (18 * density).toInt(), 0, 1, it.size) }
        return pixels.blocks(picture.getPixel(2, 2)).map { at -> Card((at.first / density).toInt(), (at.last / density).toInt(), at.any { y -> abs((pixels[y] shr 16 and 0xff) - (pixels[y] shr 8 and 0xff)) > 6 }) }.filter { it.high > 4 }
    }

    private fun HomeStage.lit() = cards().filter { it.lit }

    private fun StandInMac.works(id: String, title: String) = thread(id, """{"title":"$title","status":"running","activityRunStatus":"running","latestRunId":"r-$id","activeRunId":"r-$id","latestRunRequestedAt":"${Instant.now()}","activityRunStartedAt":"${Instant.now()}"}""")
    private fun StandInMac.asks(id: String, title: String) = thread(id, """{"title":"$title","status":"running","activityRunStatus":"running","latestRunId":"r-$id","activeRunId":"r-$id","activityRunStartedAt":"${Instant.now()}","pendingRuntimeRequest":{"id":"q","kind":"command","createdAt":"${Instant.now()}"}}""")
    private fun StandInMac.rests(id: String, title: String, ago: Long = 0) = Instant.now().minusSeconds(ago).let { at -> thread(id, """{"title":"$title","status":"completed","latestRunId":"r-$id","latestRunStartedAt":"$at","latestRunCompletedAt":"$at","latestUserMessageAt":"$at","updatedAt":"$at","lastVisitedAt":"${Instant.now().plusSeconds(60)}"}""") }

    private fun HomeStage.follow(title: String, frames: Int, strip: MutableList<Bitmap>? = null, stays: Boolean = false): List<Float> {
        val ys = List(frames) { frame(); if (strip != null) strip += root.picture(); y(title)!! }
        val leap = ys.zipWithNext { a, b -> abs(b - a) }.max()
        val way = abs(ys.last() - ys.first())
        println("$title: ${ys.first()} to ${ys.last()}, the longest step $leap dp")
        // Working and Finished recently now have the same height. A lone agent keeps its exact place.
        if (stays) assertTrue("$title moved: $ys", ys.max() - ys.min() < 1f)
        else assertTrue("$title leaps by $leap of $way dp", leap < way * 0.35f)
        return ys
    }

    @Test
    fun `the reflection follows the top card when pinned chats fold and reopen`() = Shop().use { shop ->
        val now = Instant.now()
        val pin = ""","pinnedAt":"$now""""
        shop.works("works", "Rounding of totals", "q", pin, now.minusSeconds(4_200))
        shop.works("asks", "Clean up the build folder", more = pin, since = now.minusSeconds(3_900))
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("both cards") { stage.sees("Receipt as PDF") }
            fun checkCard(name: String, pinned: Boolean) {
                stage.watch(600)
                stage.shot(name)
                val cards = stage.cards()
                val lit = cards.single { it.lit }
                assertEquals("$name: $cards", !pinned, stage.y("Receipt as PDF") in lit)
                if (pinned) {
                    assertTrue("$name: $cards", stage.y("Rounding of totals") in lit)
                    assertTrue("$name: $cards", stage.y("Clean up the build folder") in lit)
                }
            }
            checkCard("card-pinned", pinned = true)
            stage.fold("Pinned", open = false)
            checkCard("card-folded", pinned = false)
            // The first rows have no height at the start of the reveal. A missing row mustn't
            // let the background stretch behind the heading while the last one slides into view.
            val strip = Bitmap.createBitmap((20 * stage.density).toInt(), 1, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(strip).apply { translate(0f, -stage.heading("Pinned").boundsInRoot.center.y) }
            stage.press("Pinned")
            stage.until("opening") { SemanticsActions.Collapse in stage.heading("Pinned").config }
            repeat(32) {
                stage.frame(8_333_333L)
                stage.root.draw(canvas)
                assertEquals("light above the card at frame $it", strip.getPixel(0, 0), strip.getPixel(strip.width - 1, 0))
            }
            checkCard("card-reopened", pinned = true)

            stage.fold("Pinned", open = false)
            stage.fold("Finished recently", open = false)
            stage.watch(600)
            stage.shot("card-day")
            assertTrue("the first regular thread below search", stage.y("Colours of the footer") in stage.lit().single())
        }
    }

    @Test
    fun `a row moves between cards and the top card keeps the reflection`() = StandInMac("""{"threadSettlement":true}""").use { mac ->
        val (one, two, old) = listOf("Faster settings page", "New start page", "Receipt as PDF")
        mac.works("one", one); mac.works("two", two); mac.rests("old", old, 900)
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("all three") { listOf(one, two, old).all { stage.y(it) != null } }
            stage.watch(1_500)
            stage.shot("card-two")
            val card = stage.lit().single()
            assertTrue("both lie on it: $card", stage.y(one) in card && stage.y(two) in card && stage.y(old) !in card)
            assertTrue("a plain card for the other one: ${stage.cards()}", stage.cards().any { !it.lit && stage.y(old) in it })

            // One of them waits: it stays, and only opens.
            fun between() = stage.y(two)!! - stage.y(one)!!
            val before = between()
            mac.asks("two", two)
            stage.until("it asks") { stage.sees("Allow two") && stage.sees("For you") }
            stage.watch(600)
            assertEquals("below the other one, whatever the headline takes", before, between(), 0.5f)
            assertTrue("in the same card", stage.lit().single().let { stage.y(one) in it && stage.places(Regex("^Allow two")).values.first() in it })
            mac.works("two", two)
            stage.until("it goes on") { !stage.sees("Allow two") }
            stage.watch(1_000)
            assertEquals("the card is as it was", card.high.toFloat(), stage.lit().single().high.toFloat(), 1f)

            // The first ends and goes to the other card.
            // More than a hundred pictures of the whole screen, for whoever wants to look at them.
            val strip = ArrayList<Bitmap>().takeIf { folder != null }
            mac.rests("one", one)
            stage.until("it says so") { stage.sees("Done") }
            val down = stage.follow(one, 110, strip)
            assertTrue("${stage.cards()}", stage.lit().single().let { stage.y(two) in it && stage.y(one) !in it && it.high < card.high })
            assertTrue("one plain card: ${stage.cards()}", stage.cards().any { !it.lit && stage.y(one) in it && stage.y(old) in it })
            if (strip != null) way(strip, down)

            // The last one ends, and its card closes behind it.
            mac.rests("two", two)
            stage.until("it says so") { stage.sees("Done") }
            stage.follow(two, 110, stays = true)
            assertTrue("the finished card is now first: ${stage.cards()}", stage.lit().single().let { stage.y(two) in it && stage.y(old) in it })
            assertEquals("one card and the search", 2, stage.cards().size)
            stage.shot("card-none")

            // And one begins again.
            mac.works("two", two)
            stage.follow(two, 150, stays = true)
            assertTrue("it lies on the lit card again: ${stage.cards()}", stage.lit().single().let { stage.y(two) in it && stage.y(old) !in it })

            // The reflection is independent of whether the agent is waiting.
            mac.asks("two", two)
            stage.until("it asks") { stage.sees("Allow two") }
            stage.watch(1_000)
            stage.shot("card-waits-alone")
            assertTrue("the waiting card is now first: ${stage.cards()}", stage.lit().single().let { stage.y(two) in it && stage.y(old) !in it })
        }
    }

    /** Eight moments of the way, from the last one at rest to the first one there. */
    private fun way(strip: List<Bitmap>, ys: List<Float>) {
        val from = ys.indexOfFirst { abs(it - ys.first()) > 1f } - 1
        val picks = List(8) { (from + it * it * 0.75f + it * 1.5f).toInt().coerceIn(0, strip.lastIndex) }
        val scale = 0.5f
        val wide = (strip[0].width * scale).toInt()
        val high = (strip[0].height * 0.6f * scale).toInt()
        val sheet = Bitmap.createBitmap(wide * 4 + 36, high * 2 + 12, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        picks.forEachIndexed { index, at ->
            canvas.save()
            canvas.translate((index % 4 * (wide + 12)).toFloat(), (index / 4 * (high + 12)).toFloat())
            canvas.clipRect(0, 0, wide, high)
            canvas.scale(scale, scale)
            canvas.drawBitmap(strip[at], 0f, 0f, null)
            canvas.restore()
        }
        folder!!.mkdirs()
        File(folder, "way.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }
}
