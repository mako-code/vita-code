package dev.mako.vita.code.ui

import android.view.MotionEvent
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The menu of a row in every state, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MenuPictures {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    /** One test for all of them, since Compose keeps one dispatcher for the process. */
    @Test
    fun pictures() {
        menu()
        pages()
        bottom()
        whole()
    }

    private fun whole() = with(MenuScene(whole = true)) {
        hold("Smooth chats list"); slide("Pull request 27"); room.millis(300); room.shot("whole-bar")
        slide("Files"); room.millis(300); room.shot("whole-tile"); send(MotionEvent.ACTION_CANCEL); room.millis(200)
        click("More"); room.shot("whole-more"); click("Back"); click("Organize"); room.shot("whole-organize"); click("Back")
        click("Delete"); room.shot("whole-ask"); click("Cancel")
        dark = false; room.millis(200); room.shot("whole-light"); font = 2f; room.millis(400); room.shot("whole-large"); font = 1f; rtl = true; room.millis(300); room.shot("whole-rtl")
        room.end()
    }

    private fun menu() = with(MenuScene()) {
        room.shot("menu-0")
        press("Smooth chats list")
        room.millis(300)
        room.shot("menu-press")
        while (!menus.isOpen) room.frames()
        for (step in 1..6) { room.frames(4); room.shot("menu-grow-$step") }
        room.millis(700); room.shot("menu-open")
        slide("Move"); room.millis(300); room.shot("menu-slide")
        slide(x, y - 48f * 2.6f, 1); room.frames(3); room.shot("menu-slide-between")
        slide("Snooze"); room.millis(300); room.shot("menu-strip")
        slide(x, 20f); lift(); room.millis(300)
        click("Pin"); room.shot("menu-gone")
        room.end()
    }

    private fun pages() = with(MenuScene()) {
        hold("Terminal colors"); lift()
        press("Snooze"); lift()
        for (step in 1..4) { room.frames(5); room.shot("menu-deeper-$step") }
        room.millis(900); room.shot("menu-snooze")
        dark = false; room.millis(100); room.shot("menu-snooze-light"); dark = true
        click("Back"); click("Move"); room.shot("menu-page")
        click("Back"); click("Delete"); room.shot("menu-ask")
        dark = false; room.millis(100); room.shot("menu-ask-light")
        click("Cancel"); room.shot("menu-light")
        press("Rename"); room.millis(200); room.shot("menu-light-bar"); send(MotionEvent.ACTION_CANCEL)
        font = 2f; room.millis(500); room.shot("menu-large")
        font = 1f; rtl = true; dark = true; room.millis(500); room.shot("menu-rtl")
        room.end()
    }

    private fun bottom() = with(MenuScene(rows = 11)) {
        press("Terminal colors"); while (!menus.isOpen) room.frames()
        for (step in 1..3) { room.frames(5); room.shot("menu-up-$step") }
        room.millis(700); room.shot("menu-up"); lift()
        room.end()
    }
}
