package dev.mako.vita.code

import android.view.KeyEvent
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryBackTest {
    @Test fun `Back returns home as the search sheet gives way to Gallery`() = StandInMac().use { mac ->
        val title = "A quiet chat"
        Talk(mac, "t", title).apply { turn("Plan the route", "The map is ready."); tell() }
        withTestPhone {
            join(mac)
            until("Home") { sees(title) }
            turn(500)
            ctrl(KeyEvent.KEYCODE_K)
            until("search") { sees("Find anything") }
            type("gallery")
            until("Gallery result") { "Gallery" in spoken() }
            tap("Gallery", wait = 0)
            animate(160)
            assertTrue(words().toString(), sees("No pictures yet"))
            back()
            animate(650)
            assertTrue("Back from the opening gallery should lead Home. ${words()}", sees(title) && !sees("No pictures yet") && !sees("Find anything"))
        }
    }
}
