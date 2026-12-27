package dev.mako.vita.code

import android.view.KeyEvent
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaletteBugsTest {
    @Test
    fun `thread results reserve a tile beside commands with smaller icons`() = StandInMac().use { mac ->
        mac.thread("draft", """{"title":"New draft"}""")
        mac.thread("notes", """{"title":"New notes","status":"running"}""")
        with(Phone()) {
            join(mac)
            ctrl(KeyEvent.KEYCODE_K)
            until("the palette") { sees("Find anything") }
            type("new")
            until("threads and a command") { hears("New draft") && hears("New notes") && hears("New thread") }
            turn(500)
            shot("palette-tiles")
            assertEquals(32f - 20f, leftOf("New draft") - leftOf("New thread"), 1f)
            end()
        }
    }
}
