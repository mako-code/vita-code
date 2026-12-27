package dev.mako.vita.code.ui

import android.graphics.Bitmap
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What lights up under a finger is the part of the card the row has, no more and no less. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CardLightTest {
    private var room: Showroom? = null
    @After fun end() { room?.end() }

    /** Which points are lit while a finger is at [at], given in dp like all here. */
    private fun Showroom.lit(at: Offset): Lit {
        val dp = (root as View).resources.displayMetrics.density
        val before = picture()
        val down = SystemClock.uptimeMillis()
        fun send(action: Int) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.x * dp, at.y * dp, 0).let { (root as View).dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN)
        millis(250)
        val now = picture()
        send(MotionEvent.ACTION_CANCEL)
        millis(900)
        assertTrue("it goes out", before.sameAs(picture()))
        return Lit(before, now, dp)
    }

    private class Lit(private val before: Bitmap, private val now: Bitmap, private val dp: Float) {
        operator fun get(x: Float, y: Float): Boolean = before.getPixel((x * dp).toInt(), (y * dp).toInt()) != now.getPixel((x * dp).toInt(), (y * dp).toInt())

        /** All of it, in dp. */
        fun bounds(): Rect {
            var left = before.width; var right = 0; var top = before.height; var bottom = 0
            for (y in 0 until before.height) for (x in 0 until before.width step 2) if (before.getPixel(x, y) != now.getPixel(x, y)) { left = minOf(left, x); right = maxOf(right, x); top = minOf(top, y); bottom = maxOf(bottom, y) }
            return Rect(left / dp, top / dp, right / dp, (bottom + 1) / dp)
        }
    }

    private fun near(what: String, expected: Rect, now: Rect) = listOf(expected.left to now.left, expected.top to now.top, expected.right to now.right, expected.bottom to now.bottom).forEach { (a, b) -> assertTrue("$what: $expected is $now", abs(a - b) < 1f) }

    /** Three rows of 60 dp from 100 dp on in one card. The last one has something of its own that can be touched, and a button. */
    private fun cards(holds: Boolean) = Showroom {
        Stand(true) {
            Column(Modifier.padding(top = 100.dp)) {
                repeat(3) { index ->
                    Column(Modifier.listCard(CardPlace(index == 0, index == 2), 24.dp).fillMaxWidth().padding(top = if (index == 0) 4.dp else 0.dp, bottom = if (index == 2) 4.dp else 0.dp)) {
                        Box(Modifier.fillMaxWidth().touchRow(onLongPress = if (holds) ({ }) else null) { }.height(if (index == 1) 60.dp else if (index == 0) 56.dp else 40.dp))
                        if (index == 2) {
                            Box(Modifier.fillMaxWidth().touchRow { }.height(50.dp))
                            Box(Modifier.padding(horizontal = 40.dp).fillMaxWidth().touchRow(inset = 0.dp) { }.height(50.dp))
                        }
                    }
                }
            }
        }
    }.also { room = it }

    @Test fun `it goes from edge to edge of the card, round only where that is round`() {
        val room = cards(holds = false)
        val first = room.lit(Offset(200f, 130f))
        near("the first, with the room above it", Rect(12f, 100f, 399f, 160f), first.bounds())
        assertTrue("round above, straight below", !first[14f, 102f] && !first[397f, 102f] && first[13f, 158f] && first[398f, 158f])
        val middle = room.lit(Offset(200f, 190f))
        near("the middle one", Rect(12f, 160f, 399f, 220f), middle.bounds())
        assertTrue("straight everywhere", listOf(13f to 161f, 398f to 161f, 13f to 218f, 398f to 218f).all { (x, y) -> middle[x, y] })
        near("only itself, not what stands below it", Rect(12f, 220f, 399f, 260f), room.lit(Offset(200f, 240f)).bounds())
        near("a row in a row", Rect(12f, 260f, 399f, 310f), room.lit(Offset(200f, 280f)).bounds())
        near("what is no row keeps its box", Rect(40f, 311f, 371f, 359f), room.lit(Offset(200f, 335f)).bounds())
    }

    @Test fun `one that can be held lights up with all that belongs to it`() {
        val room = cards(holds = true)
        near("down to the lower end of the card", Rect(12f, 220f, 399f, 364f), room.lit(Offset(200f, 240f)).bounds())
        near("a row in it still only itself", Rect(12f, 260f, 399f, 310f), room.lit(Offset(200f, 280f)).bounds())
    }

    @Test fun `without a card it is the box it was`() {
        val room = Showroom { Stand(true) { Box(Modifier.padding(top = 100.dp).fillMaxWidth().touchRow { }.height(60.dp)) } }.also { room = it }
        val lit = room.lit(Offset(200f, 130f))
        near("12 dp from the sides", Rect(12f, 101f, 399f, 159f), lit.bounds())
        assertEquals(false, lit[13f, 102f])
    }

    @Test fun `a card whose rows can move cuts it out like all that is on it`() {
        val scene = WayScene(0, 3).also { room = it.room }
        scene.room.millis(1_500)
        val dp = scene.density
        fun row(key: String) = scene.places.getValue(key).let { Rect(it.left / dp, it.top / dp, it.right / dp, it.bottom / dp) }
        val alone = row("Plain 2")
        val lit = scene.room.lit(alone.center)
        near("the last one of the plain card", Rect(12f, alone.top, 399f, alone.bottom), lit.bounds())
        assertTrue("with the corners of the card", !lit[15f, alone.bottom - 2f] && lit[13f, alone.top + 2f])
    }
}
