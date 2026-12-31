package dev.mako.vita.code.ui

import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A menu that is taller than the window: the finger scrolls it from anywhere, also from its rows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h480dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuScrollTest {
    private val MenuScene.level get() = menus.shown!!.levels.last()

    private fun long(block: MenuScene.() -> Unit) = with(MenuScene()) {
        font = 1.5f
        room.frames(3)
        hold("Smooth chats list"); lift(); room.millis(300)
        assertTrue("it does not fit: ${level.scroll.maxValue}", level.scroll.maxValue > 100)
        block()
        room.end()
    }

    /** Up by 300 pixels from [part] of the height of a row, and back down. */
    private fun scrolls(part: Float, steps: Int, rests: Int = 0) = long {
        fun down(words: String) { find(words)!!.boundsInRoot.let { send(MotionEvent.ACTION_DOWN, it.center.x, it.top + it.height * part) }; room.millis(rests) }
        val before = level.scroll.value
        down("Rename"); slide(x, y - 300f, steps)
        assertNull("no row is lit on the way", level.glide.under)
        lift(); room.millis(900)
        val low = level.scroll.value
        assertTrue("it follows the finger: $before, $low", low > before + 100)
        down("Copy link"); slide(x, y + 300f, steps); lift(); room.millis(900)
        assertTrue("and back: $low, ${level.scroll.value}", level.scroll.value < low)
        assertTrue(menus.isOpen); assertEquals("nothing was chosen", emptyList<String>(), done)
    }

    @Test fun `a slow finger on a row scrolls the menu`() = scrolls(0.5f, steps = 60)
    @Test fun `a quick one does too`() = scrolls(0.5f, steps = 3)
    @Test fun `and one that comes down at the edge of a row`() { scrolls(0.05f, steps = 60); scrolls(0.95f, steps = 60) }
    @Test fun `and one that rested on it first`() = scrolls(0.5f, steps = 12, rests = 200)

    @Test
    fun `a tap still chooses`() = long {
        press("Rename"); lift(); room.millis(700)
        assertEquals(listOf("rename"), done)
        assertTrue(!menus.isOpen)
    }

    @Test
    fun `the finger that opened it still slides to a choice`() = with(MenuScene()) {
        font = 1.5f
        room.frames(3)
        hold("Smooth chats list")
        assertTrue(level.scroll.maxValue > 100)
        slide("Rename"); lift(); room.millis(700)
        assertEquals(listOf("rename"), done)
        room.end()
    }
}
