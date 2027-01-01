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
import java.io.FileDescriptor
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.MockResponse
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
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

    @Implementation fun __constructor__(input: ParcelFileDescriptor) {
        inputs += input.fileDescriptor
        opening?.await(10, TimeUnit.SECONDS)
        damage?.let { throw it }
    }
    @Implementation fun getPageCount() = 2
    @Implementation fun openPage(index: Int): PdfRenderer.Page {
        pageDamage?.let { throw it }
        return Shadow.newInstanceOf(PdfRenderer.Page::class.java).also { Shadow.extract<Sheet>(it).at = index }
    }
    @Implementation fun close() { closes.incrementAndGet() }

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
            drawing?.await(10, TimeUnit.SECONDS)
            for (y in 0 until getHeight() step 100) canvas.drawText("$y", 40f, y + 50f, Paint().apply { color = Color.BLACK; textSize = 40f })
        }
    }

    companion object {
        val drawn = CopyOnWriteArrayList<Drawn>()

        /** The files handed to a reader, and how many readers were closed. */
        val inputs = CopyOnWriteArrayList<FileDescriptor>()
        val closes = AtomicInteger()

        /** What is wrong with the document or its pages, and what opening or drawing waits for. */
        @Volatile var damage: Exception? = null
        @Volatile var pageDamage: Exception? = null
        @Volatile var opening: CountDownLatch? = null
        @Volatile var drawing: CountDownLatch? = null

        fun reset() {
            drawn.clear()
            inputs.clear()
            closes.set(0)
            damage = null
            pageDamage = null
            opening = null
            drawing = null
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", shadows = [TwoSheets::class, TwoSheets.Sheet::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PdfPagesTest {
    private val mac = StandInMac()
    private lateinit var stage: LiveStage

    @Before fun begin() = TwoSheets.reset()

    @After fun end() {
        TwoSheets.opening?.countDown()
        TwoSheets.drawing?.countDown()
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
        // The visible pieces render on IO. The long page can acquire the renderer first.
        stage.until("the first page") { drawn.any { it.page == 0 } }
        val width = drawn.first { it.page == 0 }.width
        val tall = Math.round(width / (612f / 14_400))
        assertEquals("a usual page is one picture", listOf(0), drawn.filter { it.page == 0 }.map { it.top }.distinct())
        assertTrue(stage.sees("1") && stage.sees("2"))
        fun up() = stage.fingers(stage.root, listOf(500f to 2000f), listOf(500f to 1500f), listOf(500f to 1000f), listOf(500f to 400f))
        up()
        stage.until("the long page") { drawn.any { it.page == 1 } }
        stage.pass(600)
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

    private fun open(answer: MockResponse = MockResponse.Builder().code(200).body("%PDF").build()) {
        mac.pages["/report.pdf"] = { answer }
        stage = LiveStage(mac)
        stage.show { PdfPages("${mac.url.trimEnd('/')}/report.pdf", OkHttpClient(), PaddingValues()) }
    }

    private fun files() = stage.activity.cacheDir.listFiles { file -> file.name.startsWith("document") }.orEmpty().toList()
    private fun failed() = stage.until("that it did not open") { stage.sees("Couldn’t open this document") }

    @Test
    fun `a computer that refuses the document leaves no file behind`() {
        open(MockResponse.Builder().code(500).body("no").build())
        failed()
        assertEquals(emptyList<Any>(), files())
        assertTrue(TwoSheets.inputs.isEmpty())
    }

    @Test
    fun `a damaged document leaves neither its file nor a descriptor behind`() {
        TwoSheets.damage = IOException("not a PDF")
        open()
        failed()
        assertEquals(emptyList<Any>(), files())
        assertFalse(TwoSheets.inputs.single().valid())
    }

    @Test
    fun `a document with a damaged page says so and closes its reader`() {
        TwoSheets.pageDamage = IllegalStateException("cannot load page")
        open()
        failed()
        assertEquals(1, TwoSheets.closes.get())
        assertFalse(TwoSheets.inputs.single().valid())
        assertEquals(emptyList<Any>(), files())
    }

    @Test
    fun `leaving halfway through the transfer ends it and removes the file`() {
        open(MockResponse.Builder().code(200).body("%PDF".repeat(50)).throttleBody(1, 1, TimeUnit.SECONDS).build())
        stage.until("the transfer") { files().isNotEmpty() && mac.visits.isNotEmpty() }
        stage.show(null)
        stage.until("the file is gone") { files().isEmpty() }
        assertTrue("nothing opens it any more", TwoSheets.inputs.isEmpty())
    }

    @Test
    fun `a document that opens only after the page was left is closed again`() {
        TwoSheets.opening = CountDownLatch(1)
        open()
        stage.until("the reader starts") { TwoSheets.inputs.size == 1 }
        stage.show(null)
        assertEquals(0, TwoSheets.closes.get())
        TwoSheets.opening!!.countDown()
        stage.until("the reader closes") { TwoSheets.closes.get() == 1 && !TwoSheets.inputs.single().valid() }
        assertEquals(emptyList<Any>(), files())
    }

    @Test
    fun `a page being drawn is finished before the document closes`() {
        TwoSheets.drawing = CountDownLatch(1)
        open()
        stage.until("a page is being drawn") { TwoSheets.drawn.isNotEmpty() }
        assertTrue(TwoSheets.inputs.single().valid())
        stage.show(null)
        stage.turn(100)
        assertEquals("still drawing", 0, TwoSheets.closes.get())
        assertTrue(TwoSheets.inputs.single().valid())
        TwoSheets.drawing!!.countDown()
        stage.until("the reader closes") { TwoSheets.closes.get() == 1 && !TwoSheets.inputs.single().valid() }
        assertEquals(emptyList<Any>(), files())
    }
}
