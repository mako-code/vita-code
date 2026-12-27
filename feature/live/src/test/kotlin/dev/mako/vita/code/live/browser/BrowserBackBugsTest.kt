package dev.mako.vita.code.live.browser

import dev.mako.vita.protocol.PreviewInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserBackBugsTest {
    @Test
    fun `Back uses history while I control the page and leaves when control passes to someone else`() = with(BrowserPageTest()) {
        try {
            open()
            stage.turn(100)
            val activity = stage.activity
            activity.onBackPressedDispatcher.onBackPressed()
            assertFalse(activity.isFinishing)
            stage.until("one step back") { of("history").isNotEmpty() }
            assertEquals(PreviewInput.history(-1), of("history").single())
            control("agent")
            stage.until("control passes") { stage.sees("Take control") }
            activity.onBackPressedDispatcher.onBackPressed()
            assertTrue(activity.isFinishing)
        } finally {
            end()
        }
    }
}
