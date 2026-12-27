package dev.mako.vita.code.live.terminal

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.ActionMode
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import dev.mako.vita.code.ui.theme.CodeFont
import dev.mako.vita.protocol.TerminalFeed
import dev.mako.vita.protocol.TerminalGrid
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** Fingers and a screen reader on the terminal, over an emulator that knows only plain lines. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", shadows = [PlainTerminal::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalTouchTest {
    private val activity = run {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Robolectric.buildActivity(Activity::class.java).setup().get()
    }
    private val copied = ArrayList<String>()
    private val font = terminalFont(activity.resources, CodeFont.System)
    private val emulator = TerminalEmulator()
    private val view = TerminalView(activity, CoroutineScope(Dispatchers.Main)).also {
        it.host = object : TerminalHost {
            override fun input(data: String) = Unit
            override fun mouse(data: String) = Unit
            override fun paste() = Unit
            override fun copied(text: String) { copied += text }
            override fun measured(grid: TerminalGrid) = Unit
            override fun openLink(url: String) = Unit
            override fun stepTextSize(steps: Int) = Unit
        }
    }
    private val main get() = shadowOf(Looper.getMainLooper())
    private val picture = Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))

    private fun open(text: String) {
        activity.setContentView(view)
        size(30f)
        view.show(emulator)
        print(text)
        settle()
    }

    @After fun end() {
        view.hide()
        emulator.close()
    }

    private fun print(text: String) = runBlocking { emulator.feed(listOf(TerminalFeed.Text(text))) }

    /** The emulator has done what it was asked, and the screen has drawn it. */
    private fun settle() = repeat(6) {
        runBlocking { emulator.selectedText() }
        main.idleFor(Duration.ofMillis(20))
        view.draw(picture)
    }

    private lateinit var cells: GlyphCache
    private fun size(pixels: Float) {
        cells = GlyphCache(font, pixels)
        view.setFont(font, pixels)
    }

    private val began get() = SystemClock.uptimeMillis()
    private fun finger(action: Int, column: Int, row: Int) {
        val margin = (8 * activity.resources.displayMetrics.density).toInt()
        val event = MotionEvent.obtain(began, began, action, margin + (column + 0.5f) * cells.cellWidth, margin / 2 + (row + 0.5f) * cells.cellHeight, 0)
        view.dispatchTouchEvent(event)
        event.recycle()
    }

    /** Holds a finger on a cell. Output that comes just [before] the word is taken has a frame on its way that knows nothing of it. */
    private fun hold(column: Int, row: Int, before: () -> Unit = {}) {
        val last = bar
        finger(MotionEvent.ACTION_DOWN, column, row)
        main.idleFor(Duration.ofMillis(ViewConfiguration.getLongPressTimeout() - 2L))
        before()
        main.idleFor(Duration.ofMillis(2))
        val end = System.currentTimeMillis() + 5_000
        while (bar === last && System.currentTimeMillis() < end) { main.idle(); Thread.sleep(2) }
        finger(MotionEvent.ACTION_UP, column, row)
    }

    private val bar get() = TerminalView::class.java.getDeclaredField("bar").apply { isAccessible = true }.get(view) as ActionMode?
    private fun choose(name: Int) {
        val menu = bar!!.menu
        val item = (0 until menu.size()).map(menu::getItem).first { it.title == activity.getString(name) }
        menu.performIdentifierAction(item.itemId, 0)
    }

    @Test
    fun `a long press on another word selects that one`() {
        open("first\r\n\r\n\r\n\r\n\r\n\r\n\r\n\r\nsecond")
        hold(2, 0)
        settle()
        hold(2, 8)
        settle()
        choose(android.R.string.copy)
        settle()
        assertEquals(listOf("second"), copied)
    }

    @Test
    fun `a long press on nothing lets go of the word before`() {
        open("first\r\n\r\n\r\n\r\n\r\n\r\n\r\n\r\nsecond")
        hold(2, 0)
        settle()
        hold(20, 8)
        settle()
        assertNull(runBlocking { emulator.selectedText() })
    }

    @Test
    fun `a word stays selected while a program prints`() {
        open("word\r\n")
        hold(2, 0) { print("more\r\n") }
        settle()
        choose(android.R.string.copy)
        settle()
        assertEquals(listOf("word"), copied)
    }

    @Test
    fun `everything stays selected while a program prints`() {
        open("word\r\n")
        hold(20, 5)
        settle()
        print("more\r\n")
        choose(android.R.string.selectAll)
        settle()
        choose(android.R.string.copy)
        settle()
        assertEquals(listOf("word\nmore\n"), copied)
    }

    @Test
    fun `the bar goes when the computer takes the selected text away`() {
        open("word\r\n")
        hold(2, 0)
        settle()
        runBlocking { emulator.feed(listOf(TerminalFeed.Reset, TerminalFeed.Text("other"))) }
        settle()
        assertNull("its Copy would copy nothing", bar)
    }

    @Test
    fun `a word left selected is not selected on coming back`() {
        open("word\r\n")
        hold(2, 0)
        settle()
        view.hide()
        view.show(emulator)
        settle()
        assertNull(runBlocking { emulator.selectedText() })
    }

    @Test
    fun `another text size leaves the reader at their lines`() {
        open((1..400).joinToString("\r\n") { "line $it" })
        repeat(6) { view.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null); settle() }
        for (pixels in listOf(31f, 34f, 28f)) {
            size(pixels)
            hold(1, 5)
            assertEquals("at $pixels", 1 to 5, PlainTerminal.asked.last())
            settle()
            view.clearSelection()
            settle()
        }
    }

    @Test
    fun `a screen reader reads what stands in the terminal`() {
        open("")
        assertEquals("Terminal", view.createAccessibilityNodeInfo().contentDescription)
        print("npm test\r\n4 passed")
        settle()
        val node = view.createAccessibilityNodeInfo()
        assertNull("a name would be read in place of the text", node.contentDescription)
        assertEquals("npm test\n4 passed", node.text)
        assertEquals("Terminal", node.hintText)
        assertEquals("going by words goes through this", "npm test\n4 passed", view.contentDescription)
        assertTrue(node.movementGranularities and AccessibilityNodeInfo.MOVEMENT_GRANULARITY_WORD != 0)
    }
}
