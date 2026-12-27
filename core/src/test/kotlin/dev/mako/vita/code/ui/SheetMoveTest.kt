package dev.mako.vita.code.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.ValueRow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How a sheet goes with a finger, a wheel and a list that is still on its way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class SheetMoveTest {
    private val sheets = SheetStack()
    private val room = Showroom { Stand(true) { SheetHost(sheets) { Box(Modifier.fillMaxSize()) } } }
    private var close: () -> Unit = {}
    private val view get() = room.root as View
    private val entry get() = sheets.entries.single()

    @After fun end() = room.end()

    /** One that is 300 dp high, or one with a list longer than the screen. */
    private fun open(list: Boolean) {
        sheets.show { close ->
            this.close = close
            if (list) LazyColumn { items(60) { ValueRow("File $it", "Changed") { } } } else Box(Modifier.fillMaxWidth().height(300.dp))
        }
        room.millis(1_200)
        assertEquals(1f, entry.rise.value, 0.001f)
    }

    private var down = 0L
    private var y = 0f
    private fun send(action: Int, to: Float) {
        y = to
        if (action == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis()
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, view.width / 2f, to, 0).let { view.dispatchTouchEvent(it); it.recycle() }
        room.frames()
    }
    private fun move(by: Float, frames: Int) { val from = y; repeat(frames) { send(MotionEvent.ACTION_MOVE, from + by * (it + 1) / frames) } }
    private fun release() = send(MotionEvent.ACTION_UP, y)

    @Test fun `one that is thrown back up stays, however low it is`() {
        open(list = false)
        send(MotionEvent.ACTION_DOWN, view.height - entry.height * 0.7f)
        move(entry.height * 0.55f, 40)
        repeat(20) { move(0f, 1) }
        move(entry.height * -0.09f, 4)
        assertTrue("it is low: ${entry.rise.value}", entry.rise.value < 0.6f)
        release()
        room.millis(1_200)
        assertTrue("it is still there", sheets.open)
        assertEquals("and back in its place", 1f, entry.rise.value, 0.001f)
    }

    @Test fun `one that is let go low closes`() {
        open(list = false)
        send(MotionEvent.ACTION_DOWN, view.height - entry.height * 0.7f)
        move(entry.height * 0.55f, 40)
        repeat(20) { move(0f, 1) }
        release()
        room.millis(1_200)
        assertFalse(sheets.open)
    }

    /** Throws the list upwards, so that it goes on by itself. */
    private fun fling() {
        open(list = true)
        send(MotionEvent.ACTION_DOWN, view.height * 0.8f)
        move(view.height * -0.3f, 8)
        release()
        room.frames(3)
    }

    private fun gone(what: String) {
        room.millis(3_000)
        assertFalse("$what closes it, and it stands at ${sheets.entries.firstOrNull()?.rise?.value}", sheets.open)
    }

    @Test fun `Back closes one whose list is still gliding`() { fling(); room.back(); gone("Back") }
    @Test fun `its own close does, too`() { fling(); close(); gone("Its own close") }
    @Test fun `it gives way to a page while its list is gliding`() { fling(); sheets.leave(); gone("A page") }

    @Test fun `it gives way to a page also under a finger`() {
        open(list = true)
        send(MotionEvent.ACTION_DOWN, view.height * 0.8f)
        move(view.height * -0.1f, 8)
        sheets.leave()
        move(view.height * -0.3f, 40)
        release()
        gone("A page")
    }

    @Test fun `a back gesture that is on its way does not bring back one that closes`() {
        open(list = false)
        room.holdBack(0.3f)
        close()
        for (step in 4..8) room.holdBack(step / 10f)
        room.letBack(goes = false)
        gone("Its own close")
    }

    @Test fun `a wheel leaves it in its place`() {
        open(list = true)
        send(MotionEvent.ACTION_DOWN, view.height * 0.6f)
        move(view.height * -0.06f, 12)
        repeat(20) { move(0f, 1) }
        release()
        room.millis(1_000)
        repeat(3) { room.wheel(view.width / 2f, view.height * 0.6f, up = true); room.millis(400) }
        assertEquals(1f, entry.rise.value, 0f)
    }

    @Test fun `a finger still pulls it down by its list`() {
        open(list = true)
        send(MotionEvent.ACTION_DOWN, view.height * 0.3f)
        move(entry.height * 0.5f, 40)
        assertTrue("${entry.rise.value}", entry.rise.value < 0.6f)
        repeat(20) { move(0f, 1) }
        release()
        gone("A finger")
    }
}
