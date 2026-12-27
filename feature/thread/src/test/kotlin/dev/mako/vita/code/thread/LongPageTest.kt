package dev.mako.vita.code.thread

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.shadows.ShadowDialog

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

    private val window: View get() = ShadowDialog.getShownDialogs().last { it.isShowing }.window!!.decorView

    /** Two fingers go apart across the middle, until each is [far] away from it. */
    private fun ThreadStage.pinch(far: Float) {
        val began = SystemClock.uptimeMillis()
        val x = window.width / 2f
        val y = window.height / 2f
        val fingers = Array(2) { at -> MotionEvent.PointerProperties().apply { id = at; toolType = MotionEvent.TOOL_TYPE_FINGER } }
        fun send(what: Int, count: Int, apart: Float) {
            val places = Array(2) { at -> MotionEvent.PointerCoords().apply { this.x = if (at == 0) x - apart else x + apart; this.y = y; pressure = 1f; size = 1f } }
            MotionEvent.obtain(began, SystemClock.uptimeMillis(), what, count, fingers, places, 0, 0, 1f, 1f, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0).let { window.dispatchTouchEvent(it); it.recycle() }
            frame()
        }
        val second = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, 40f)
        send(MotionEvent.ACTION_POINTER_DOWN or second, 2, 40f)
        for (step in 1..20) send(MotionEvent.ACTION_MOVE, 2, 40f + (far - 40f) * step / 20)
        send(MotionEvent.ACTION_POINTER_UP or second, 2, far)
        send(MotionEvent.ACTION_UP, 1, far)
    }

    /** The middle of the red spot on the page. */
    private fun spot(): Pair<Float, Float> {
        val picture = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888).also { window.draw(Canvas(it)) }
        val red = (0 until picture.height).flatMap { y -> (0 until picture.width).filter { x -> picture.getPixel(x, y).let { Color.red(it) > 200 && Color.green(it) < 60 } }.map { it to y } }
        return red.map { it.first }.average().toFloat() to red.map { it.second }.average().toFloat()
    }

    /** How often black and white take turns on the way across the screen, a third from its upper edge. */
    private fun turns(): Int {
        val picture = Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888).also { window.draw(Canvas(it)) }
        var before: Boolean? = null
        var count = 0
        for (x in 0 until picture.width) {
            val light = Color.red(picture.getPixel(x, picture.height / 3))
            val white = if (light > 200) true else if (light < 55) false else continue
            if (before != null && before != white) count++
            before = white
        }
        return count
    }

    @Test
    fun `it can be read once it is zoomed in`() = with(stage()) {
        show(shells(), Script().apply { turn("Hello"); say("Hi."); done() }.state())
        val file = page()
        host.openGallery(listOf(GalleryImage("page.png", file = file)), 0, null)
        until { "page.png" in it }; turn(2_500); shot("long-page")
        pinch(480f)
        val before = spot()
        val end = System.currentTimeMillis() + 8_000
        while (turns() < 300 && System.currentTimeMillis() < end) turn(100)
        shot("long-page-near")
        assertTrue("every line of it stands by itself: ${turns()}", turns() >= 300)
        val after = spot()
        assertEquals("nothing moves, across", before.first, after.first, 3f)
        assertEquals("nor down", before.second, after.second, 3f)
        file.delete()
        Unit
    }
}
