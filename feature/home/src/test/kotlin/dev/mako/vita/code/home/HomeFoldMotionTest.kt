package dev.mako.vita.code.home

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.SemanticsActions
import dev.mako.vita.code.testing.StandInMac
import java.io.File
import java.time.Instant
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** At 120 Hz every picture counts, including the first after the tap and the last after disposal. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1050dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeFoldMotionTest {
    @Test
    fun `one edge carries what follows, reverses in flight and respects disabled animations`() = Shop().use { shop ->
        val now = Instant.now()
        shop.works("works", "Rounding of totals", "q", ""","pinnedAt":"$now"""", now.minusSeconds(4_200))
        shop.works("asks", "Clean up the build folder", since = now.minusSeconds(3_900))
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.until("both cards") { stage.sees("Receipt as PDF") }
            stage.watch(900)
            fun top(name: String) = stage.heading(name).positionInRoot.y
            val start = top("Working")
            val gap = top("Finished recently") - start
            val pin = top("Pinned")
            fun next(): Float {
                stage.frame(8_333_333L)
                val now = top("Working")
                assertEquals("the touched heading", pin, top("Pinned"), 1f)
                assertEquals("one motion", gap, top("Finished recently") - now, 1f)
                return now
            }
            fun toggle() = stage.heading("Pinned").config[SemanticsActions.OnClick].action!!()
            val out = System.getenv("VITA_PICTURES")?.let(::File)
            val strips = ArrayList<Bitmap>()
            fun take() {
                if (out != null) {
                    val picture = Bitmap.createBitmap(stage.root.width, (start + 90 * stage.density).toInt(), Bitmap.Config.ARGB_8888)
                    stage.root.draw(Canvas(picture))
                    strips += picture
                }
            }
            take()
            toggle()
            var moving = 0
            val way = List(95) {
                val y = next()
                if (y != start && moving++ in listOf(1, 4, 7, 11, 16, 24, 50)) take()
                y
            }
            val travel = start - way.last()
            assertTrue("rows closed: $way", travel > 100 * stage.density)
            assertTrue("smooth: $way", (listOf(start) + way).zipWithNext().all { (a, b) -> a - b in -1f..travel * 0.12f })
            assertTrue("enough steps: $way", way.distinct().size >= 20)
            assertFalse(stage.sees("Checkout plan"))
            if (out != null) {
                val width = strips.first().width / 2
                val height = strips.first().height / 2
                val frame = Bitmap.createBitmap(4 * width + 24, 2 * height + 8, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(frame)
                strips.forEachIndexed { index, image ->
                    canvas.save()
                    canvas.translate((index % 4) * (width + 8f), (index / 4) * (height + 8f))
                    canvas.scale(0.5f, 0.5f)
                    canvas.drawBitmap(image, 0f, 0f, null)
                    canvas.restore()
                }
                out.mkdirs()
                File(out, "closing.png").outputStream().use { frame.compress(Bitmap.CompressFormat.PNG, 90, it) }
            }
            toggle()
            stage.until("opened halfway") { top("Working") > start - travel / 2 }
            val middle = top("Working")
            toggle()
            val back = listOf(middle) + List(90) { next() }
            assertTrue("caught: $back", back.max() < start && back.zipWithNext().all { (a, b) -> abs(a - b) < travel * 0.15f })
            assertEquals(way.last(), back.last(), 1f)
            stage.speed = 0f
            toggle()
            val still = List(24) { next() }
            assertTrue("no intermediate positions: $still", still.all { it == start || it == way.last() })
            assertEquals(start, still.last(), 1f)
        }
    }

    @Test
    fun `a long section never composes hundreds of zero height rows`() = StandInMac().use { mac ->
        repeat(300) { mac.thread("t$it", """{"title":"Build number $it"}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("earlier") { stage.sees("Earlier") }
            stage.watch(600)
            val title = Regex("^Build number [0-9]+")
            repeat(2) {
                stage.press("Earlier")
                repeat(72) {
                    stage.frame(8_333_333L)
                    val rows = stage.words().mapNotNull { title.find(it)?.value }.toSet()
                    assertTrue("too many rows: ${rows.size}", rows.size <= 26)
                }
            }
            assertTrue(stage.sees("Build number"))
        }
    }
}
