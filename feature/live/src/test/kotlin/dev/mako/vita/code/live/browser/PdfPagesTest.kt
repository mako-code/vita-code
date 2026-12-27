package dev.mako.vita.code.live.browser

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.testing.StandInMac
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow

/** A document with a usual page and one that was exported as a single long sheet. The system's own reader does not run on this computer. */
@Implements(PdfRenderer::class)
class TwoSheets {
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
            val place = transform ?: Matrix().apply { setScale(target.width / 612f, target.height / getHeight().toFloat()) }
            drawn += Drawn(at, -FloatArray(9).also(place::getValues)[Matrix.MTRANS_Y].toInt(), target.width, target.height, target.byteCount)
            val canvas = Canvas(target).apply { concat(place) }
            for (y in 0 until getHeight() step 100) canvas.drawText("$y", 40f, y + 50f, Paint().apply { color = Color.BLACK; textSize = 40f })
        }
    }

    companion object {
        val drawn = CopyOnWriteArrayList<Drawn>()
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", shadows = [TwoSheets::class, TwoSheets.Sheet::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfPagesTest {
    private val mac = StandInMac()
    private lateinit var stage: LiveStage

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        mac.close()
    }

    @Test
    fun `another round fetches the document at the same address again`() {
        mac.pages["/report.pdf"] = { MockResponse.Builder().code(200).body("%PDF").build() }
        stage = LiveStage(mac)
        var round by mutableIntStateOf(0)
        stage.show { PdfPages("${mac.url.trimEnd('/')}/report.pdf", OkHttpClient(), PaddingValues(), round = round) }
        stage.until("the document") { stage.sees("Page 1 of 2") }
        assertEquals(1, mac.visits.size)
        round++
        stage.until("the document as it is now") { mac.visits.size == 2 && stage.sees("Page 1 of 2") }
    }

    @Test
    fun `a very long page is drawn in pieces the phone accepts, and all of it`() {
        mac.pages["/report.pdf"] = { MockResponse.Builder().code(200).body("%PDF").build() }
        stage = LiveStage(mac)
        stage.show { PdfPages("${mac.url.trimEnd('/')}/report.pdf", OkHttpClient(), PaddingValues()) }
        val drawn = TwoSheets.drawn
        stage.until("the first page") { drawn.isNotEmpty() }
        val width = drawn[0].width
        val tall = Math.round(width / (612f / 14_400))
        assertEquals("a usual page is one picture", listOf(0), drawn.filter { it.page == 0 }.map { it.top }.distinct())
        assertTrue(stage.sees("1") && stage.sees("2"))
        fun up() = stage.fingers(stage.root, listOf(500f to 2000f), listOf(500f to 1500f), listOf(500f to 1000f), listOf(500f to 400f))
        up()
        stage.until("the long page") { drawn.any { it.page == 1 } }
        stage.turn(300)
        stage.shot("pdf-between")
        // Android refuses to draw a picture of more than 100 MB, and that ends the app.
        assertTrue("${drawn.maxOf { it.bytes }} bytes", drawn.all { it.bytes <= 100 * 1024 * 1024 })
        var tries = 0
        while (drawn.none { it.page == 1 && it.top + it.height >= tall - 1 } && tries++ < 60) up()
        stage.shot("pdf-end")
        var end = 0
        for (piece in drawn.filter { it.page == 1 }.distinctBy { it.top }.sortedBy { it.top }) {
            assertEquals(end, piece.top)
            end += piece.height
        }
        assertEquals(tall, end)
    }
}
