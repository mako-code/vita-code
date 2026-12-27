package dev.mako.vita.code

import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeaderBackTest {
    @Test fun `returning from a busy chat can be reversed at each gesture position`() = StandInMac().use { mac ->
        val title = "Review the navigation changes"
        Talk(mac, "t", title).apply {
            repeat(5) { turn("Check screen $it and its controls", "Screen $it has been checked.") }
            starts()
            said("Continue with the remaining screens")
            answers("Checking the next screen", streaming = true)
            tell()
        }
        with(Phone()) {
            try {
                join(mac)
                until("Home") { sees(title) }
                tap(title)
                until("conversation") { sees("Checking the next screen") }
                val root = activity.window.decorView
                val top = (32 * activity.resources.displayMetrics.density).toInt()
                ViewCompat.dispatchApplyWindowInsets(root, WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, top, 0, 0)).build())
                for (mode in listOf(ThemeMode.Dark, ThemeMode.Light)) {
                    graph.prefs[AppearancePrefs.mode] = mode
                    turn(700)
                    for (at in listOf(10, 50, 90)) {
                        holdBack(at / 100f)
                        shot("header-back-$mode-$at")
                        cancelBack()
                        assertTrue(words().toString(), sees("Chat gallery") && sees("Checking the next screen"))
                    }
                }
                holdBack(0.9f)
                back()
                until("Home again") { sees(title) && !sees("Chat gallery") }
            } finally { end() }
        }
    }
}
