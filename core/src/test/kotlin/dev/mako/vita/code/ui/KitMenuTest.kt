package dev.mako.vita.code.ui

import android.view.MotionEvent
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitMenuTest {
    private fun MenuScene.closed(why: String) {
        room.millis(700)
        assertFalse(why, menus.isOpen)
    }

    private fun MenuScene.took(what: String) = assertEquals(listOf(what), done).also { done.clear() }

    /** Whatever the long press of the last step left behind in the row is over by now. */
    private fun MenuScene.again() {
        send(MotionEvent.ACTION_UP)
        room.millis(300)
        done.clear()
    }

    @Test
    fun `a menu grows with a question that needs more lines`() = with(MenuScene()) {
        font = 2f
        room.frames(3)
        hold("Terminal colors"); lift(); room.millis(700)
        val level = menus.shown!!.levels.first()
        val before = level.high
        assertEquals(before.toFloat(), level.tall.at, 1f)
        click("Delete"); room.millis(900)
        assertTrue("the question is taller than the row it stands in: $before, ${level.high}", level.high > before)
        assertEquals("and the menu shows all of it", level.high.toFloat(), level.tall.at, 1f)
    }

    @Test
    fun `a held row grows into its menu, and a finger or a screen reader chooses there`() = with(MenuScene()) {
        press("Terminal colors"); lift(); room.millis(200)
        assertEquals("a tap opens the row and no menu", listOf("opened 4"), done)
        done.clear()

        // Holding and letting go on the spot leaves the menu open.
        hold("Terminal colors"); lift(); room.millis(200)
        assertTrue(menus.isOpen)
        assertEquals("Terminal colors", page)
        assertFalse("nothing behind it can be reached", sees("Two agents working"))
        assertEquals(emptyList<String>(), done)

        // What each row is for a screen reader.
        val move = find("Move")!!.config
        assertEquals(Role.Button, move[SemanticsProperties.Role])
        assertEquals("the value is its state", "Pocket", move[SemanticsProperties.StateDescription])
        assertEquals("+182 −40", find("Pull request 27")!!.config[SemanticsProperties.StateDescription])
        assertTrue(SemanticsProperties.Disabled in find("Continue on")!!.config)
        assertNull("a row that is off does nothing", find("Continue on")!!.config.getOrNull(SemanticsActions.OnClick))

        // A finger that comes down again may slide too.
        press("Rename"); slide("Copy link"); lift()
        took("copy"); closed("a choice closes the menu")
        assertTrue("and the row is back", sees("Two agents working"))

        // The first finger goes on without lifting.
        hold("Terminal colors"); slide("Pull request 27"); slide("Rename"); lift()
        took("rename"); closed("the slide chose"); again()

        // Android takes the finger over in the middle of the slide.
        hold("Terminal colors"); slide("Rename"); send(MotionEvent.ACTION_CANCEL); room.millis(300)
        assertEquals("nobody chose anything", emptyList<String>(), done)
        assertTrue(menus.isOpen)
        send(MotionEvent.ACTION_DOWN, 500f, 30f); lift(); closed("a touch beside it"); again()

        // Leaving the surface lets go of the choice, and the menu stays.
        hold("Terminal colors"); slide("Rename"); slide(x, 30f); lift(); room.millis(300)
        assertEquals("let go beside it", emptyList<String>(), done)
        assertTrue(menus.isOpen)
        press("Rename"); slide(x, 30f); lift(); room.millis(300)
        assertEquals(emptyList<String>(), done)
        assertTrue(menus.isOpen)

        // A gesture that Android takes over chooses nothing either, and neither does one over a row that is off.
        press("Rename"); send(MotionEvent.ACTION_CANCEL); room.millis(300)
        press("Continue on"); lift(); room.millis(300)
        assertEquals(emptyList<String>(), done)
        assertTrue(menus.isOpen)

        // Touching beside it closes it.
        send(MotionEvent.ACTION_DOWN, 500f, 30f); lift()
        closed("a touch beside it"); assertEquals(emptyList<String>(), done)
        again()

        // Pages: into one and back, by its arrow and by Back.
        hold("Terminal colors"); slide("Move"); lift(); room.millis(700)
        assertEquals("a slide opens a page too", "Move", page)
        assertEquals(true, find("Pocket")!!.config[SemanticsProperties.Selected])
        click("Back"); assertEquals("Terminal colors", page)
        click("Move"); back(); assertEquals("Terminal colors", page)
        assertTrue(menus.isOpen)
        click("Move"); press("Ember"); lift(); took("ember"); closed("chosen on a page"); again()
        hold("Terminal colors"); lift(); back(); closed("Back closes the first page"); assertEquals(emptyList<String>(), done)
        again()

        // Deleting asks in its own row.
        hold("Terminal colors"); lift(); click("Delete")
        assertTrue(sees("Delete this thread?")); assertEquals(emptyList<String>(), done)
        click("Cancel"); assertFalse(sees("Delete this thread?")); assertTrue(menus.isOpen)
        click("Delete"); back(); assertFalse("Back takes the question away first", sees("Delete this thread?")); assertTrue(menus.isOpen)
        click("Delete"); click("Rename"); took("rename"); closed("another choice wins over the question"); again()
        hold("Terminal colors"); lift(); click("Delete"); click("Delete"); took("delete"); closed("yes"); again()

        // A choice that shows its new state does so before the menu goes.
        hold("Terminal colors"); lift(); find("Pin")!!.config[SemanticsActions.OnClick].action!!(); room.frames(3)
        assertTrue("the word changes in its place", sees("Pinned") && !sees("Pin")); assertTrue(menus.isOpen)
        took("pin"); Thread.sleep(450) // Delays run on the real clock.
        closed("after it was seen"); again()

        // Right to left the strip runs the other way.
        rtl = true; room.millis(200)
        hold("Terminal colors"); lift()
        assertTrue(place("Settle").x > place("Snooze").x)
        press("Settle"); slide("Reply"); lift(); took("reply"); closed("right to left"); again()
        rtl = false

        // Large text: everything can be reached, the strip in two lines, and sliding to the edge pulls the rest up.
        font = 2f; room.millis(200)
        hold("Terminal colors"); lift()
        assertTrue(place("Pin").y > place("Settle").y)
        press("Pull request 27"); val view = room.root as android.view.View
        slide(x, view.height - 60f); repeat(150) { send(MotionEvent.ACTION_MOVE) }
        room.millis(200)
        send(MotionEvent.ACTION_CANCEL)
        click("Copy link"); took("copy"); closed("large text")
        room.end()
    }

    private fun MenuScene.back() { room.back(); room.millis(900) }
}

/** With animations turned off everything stands at its end at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KitMenuStillTest {
    @Test
    fun `without animations a menu is simply there and gone`() = with(MenuScene(still = true)) {
        hold("Terminal colors", settle = 34); lift()
        val open = place("Delete")
        room.millis(500)
        assertEquals("nothing moves any more", open, place("Delete"))
        find("Copy link")!!.config[SemanticsActions.OnClick].action!!()
        room.frames(4)
        assertFalse(menus.isOpen)
        assertEquals(listOf("copy"), done)
        room.end()
    }
}
