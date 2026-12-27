package dev.mako.vita.code

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w640dp-h240dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PaletteChoiceBugsTest {
    @Test
    fun `the arrow keys keep the selected result in sight in a short window`() = StandInMac().use { mac ->
        ('A'..'J').forEach { mac.thread("alpha-$it", """{"title":"Alpha $it"}""") }
        with(Phone()) {
            join(mac)
            ctrl(KeyEvent.KEYCODE_K); until("the palette") { sees("Find anything") }
            type("alpha"); until("results") { hears("Alpha ") }; turn(500)
            repeat(3) {
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
                activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
                turn(500)
            }
            assertTrue("the fourth result is visible", stops().any { it.says().startsWith("Alpha ") && it.config.getOrNull(SemanticsProperties.Selected) == true && it.boundsInRoot.height >= it.size.height - 1 })
            end()
        }
    }
}
