package dev.mako.vita.code.review

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.node.RootForTest
import dev.mako.vita.code.review.file.PdfPlace
import dev.mako.vita.code.review.file.PdfView
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow

/** A document with a usual page and one that was exported as a single long sheet. The system's own reader does not run on this computer. */
@Implements(PdfRenderer::class)
class LongDocument {
    class Drawn(val page: Int, val top: Int, val width: Int, val height: Int, val bytes: Int)

    @Implementation fun __constructor__(input: ParcelFileDescriptor) = input.close()
    @Implementation fun getPageCount() = 2
    @Implementation fun openPage(index: Int): PdfRenderer.Page = Shadow.newInstanceOf(PdfRenderer.Page::class.java).also { Shadow.extract<Sheet>(it).at = index }
    @Implementation fun close() = Unit

    @Implements(PdfRenderer.Page::class)
    class Sheet {
        var at = 0

        @Implementation fun getWidth() = 612
        @Implementation fun getHeight() = if (at == 0) 792 else 14_400
        @Implementation fun close() = Unit

        @Implementation fun render(target: Bitmap, clip: Rect?, transform: Matrix?, mode: Int) {
            val top = transform?.let { -FloatArray(9).also(it::getValues)[Matrix.MTRANS_Y].toInt() } ?: 0
            drawn += Drawn(at, top, target.width, target.height, target.byteCount)
        }
    }

    companion object {
        val drawn = CopyOnWriteArrayList<Drawn>()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", shadows = [LongDocument::class, LongDocument.Sheet::class])
class LongSheetTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val drawn = LongDocument.drawn

    private fun OnePage.finger(vararg way: Pair<Float, Float>) {
        val view = views().first { it is RootForTest }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, point: Pair<Float, Float>) {
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, point.first, point.second, 0)
            try {
                view.dispatchTouchEvent(event)
            } finally {
                event.recycle()
            }
        }
        way.forEachIndexed { at, point ->
            send(if (at == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE, point)
            turn(1)
        }
        // A fling may legitimately cancel rendering of strips that went off screen.
        send(if (way.size == 1) MotionEvent.ACTION_UP else MotionEvent.ACTION_CANCEL, way.last())
        turn(2)
    }

    private fun OnePage.awaitDraw(message: String, ready: () -> Boolean) {
        until(ready)
        assertTrue(message, ready())
    }

    private fun OnePage.up() = finger(500f to 2000f, 500f to 1500f, 500f to 1000f, 500f to 400f)

    @Test
    fun `a very long page is drawn in pieces the phone accepts, all of it, also when it is large`() {
        val file = folder.newFile("report.pdf")
        val place = PdfPlace(0)
        drawn.clear()
        OnePage().use { page ->
            page.show { PdfView(file, place = place) }
            page.awaitDraw("the first page renders") { drawn.any { it.page == 0 } }
            assertEquals("a usual page is one picture", listOf(0), drawn.filter { it.page == 0 }.map { it.top }.distinct())
            // The interval between taps must exceed the double-tap minimum.
            page.finger(500f to 700f)
            page.turn(4)
            page.finger(500f to 700f)
            assertTrue("the double tap zoomed in", place.zoom > 1f)
            page.awaitDraw("the zoomed first page renders") { drawn.any { it.page == 0 && it.width > 2000 } }
            val wide = drawn.maxOf { it.width }
            val tall = Math.round(wide * 14_400 / 612f)
            fun last() = drawn.any { it.page == 1 && it.width == wide && it.top + it.height >= tall - 1 }
            var tries = 0
            while (!last() && tries++ < 60) {
                page.up()
                if (place.page == 1) {
                    // Wait for the strip under the top of the viewport, even on a busy decoder.
                    val y = (place.part * tall).toInt()
                    page.awaitDraw("missing zoomed strip at $y of $tall") {
                        drawn.any { it.page == 1 && it.width == wide && y in it.top until it.top + it.height }
                    }
                }
            }
            assertTrue("the last zoomed strip rendered", last())
            // Android refuses to draw a picture of more than 100 MB, and that ends the app.
            assertTrue("${drawn.maxOf { it.bytes }} bytes", drawn.all { it.bytes <= 100 * 1024 * 1024 })
            var end = 0
            for (piece in drawn.filter { it.page == 1 && it.width == wide }.distinctBy { it.top }.sortedBy { it.top }) {
                assertEquals(end, piece.top)
                end += piece.height
            }
            assertEquals(tall, end)
        }
    }
}
