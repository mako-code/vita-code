package dev.mako.vita.code.thread

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A picture of a whole page, which is many times longer than the screen. */
class LongPageTest : GalleryScene() {
    /** Lines of two pixels with two between them, as fine as small text. */
    private fun page(): File = File.createTempFile("page", ".png").also { file ->
        val picture = Bitmap.createBitmap(1290, 12_000, Bitmap.Config.ARGB_8888)
        Canvas(picture).run {
            drawColor(Color.WHITE)
            val ink = Paint().apply { color = Color.BLACK }
            for (x in 0 until 1290 step 4) drawRect(x.toFloat(), 0f, x + 2f, 12_000f, ink)
            drawRect(700f, 6_300f, 800f, 6_400f, ink.apply { color = Color.RED })
        }
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        picture.recycle()
    }

    /** Two fingers go apart across the middle, until each is [far] away from it. */
    private fun ThreadStage.pinch(far: Float) {
        val began = SystemClock.uptimeMillis()
        val x = root.width / 2f
        val y = root.height / 2f
        val fingers = Array(2) { at -> MotionEvent.PointerProperties().apply { id = at; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(what: Int, count: Int, apart: Float) {
            val places = Array(2) { at -> MotionEvent.PointerCoords().apply { this.x = if (at == 0) x - apart else x + apart; this.y = y; pressure = 1f; size = 1f } }
            MotionEvent.obtain(began, SystemClock.uptimeMillis(), what, count, fingers, places, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0).let { root.dispatchTouchEvent(it); it.recycle() }
            frame()
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, 40f)
        send(MotionEvent.ACTION_POINTER_DOWN or second, 2, 40f)
        for (step in 1..20) send(MotionEvent.ACTION_MOVE, 2, 40f + (far - 40f) * step / 20)
        send(MotionEvent.ACTION_POINTER_UP or second, 2, far)
        send(MotionEvent.ACTION_UP, 1, far)
    }

    /** Reuse one frame and read whole rows. Millions of individual getPixel calls used to
     * exhaust the gallery test's time limit on a busy machine. */
    private class Frame(private val stage: ThreadStage) {
        private val width = stage.root.width
        private val height = stage.root.height
        private val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        private val canvas = Canvas(bitmap)
        private val row = IntArray(width)

        private fun draw() {
            bitmap.eraseColor(Color.TRANSPARENT)
            stage.root.draw(canvas)
        }

        /** The middle of the red spot on the page. */
        fun spot(): Pair<Float, Float> {
            draw()
            var count = 0
            var across = 0L
            var down = 0L
            for (y in 0 until height) {
                bitmap.getPixels(row, 0, width, 0, y, width, 1)
                for (x in row.indices) {
                    val pixel = row[x]
                    if ((pixel ushr 16 and 255) > 200 && (pixel ushr 8 and 255) < 60) {
                        count++
                        across += x
                        down += y
                    }
                }
            }
            assertTrue("the red landmark is visible", count > 0)
            return across.toFloat() / count to down.toFloat() / count
        }

        /** How often black and white take turns a third of the way down. */
        fun turns(): Int {
            draw()
            bitmap.getPixels(row, 0, width, 0, height / 3, width, 1)
            var before: Boolean? = null
            var count = 0
            for (pixel in row) {
                val light = pixel ushr 16 and 255
                val white = if (light > 200) true else if (light < 55) false else continue
                if (before != null && before != white) count++
                before = white
            }
            return count
        }
    }

    @Test
    fun `it can be read once it is zoomed in`() = with(stage()) {
        show(shells(), Script().apply { turn("Hello"); say("Hi."); done() }.state())
        val file = page()
        try {
            host.openGallery(listOf(GalleryImage("page.png", file = file)), 0, null)
            until { "page.png" in it }; turn(2_500); shot("long-page")
            pinch(480f)
            val frame = Frame(this)
            val before = frame.spot()
            val end = System.nanoTime() + 8_000_000_000L
            var count = frame.turns()
            while (count < 300 && System.nanoTime() < end) {
                turn(100)
                count = frame.turns()
            }
            shot("long-page-near")
            assertTrue("every line of it stands by itself: $count", count >= 300)
            val after = frame.spot()
            assertEquals("nothing moves, across", before.first, after.first, 3f)
            assertEquals("nor down", before.second, after.second, 3f)
        } finally { file.delete() }
    }
}
