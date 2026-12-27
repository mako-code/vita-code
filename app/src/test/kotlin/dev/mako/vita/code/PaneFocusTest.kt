package dev.mako.vita.code

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.KeysReturn
import dev.mako.vita.code.ui.PaneFocus
import dev.mako.vita.code.ui.keepWindowFocus
import dev.mako.vita.code.ui.PanePart
import dev.mako.vita.code.ui.keysIn
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w1100dp-h800dp-land-mdpi")
class PaneFocusTest {
    private var side by mutableStateOf(true)
    private var free by mutableStateOf(true)
    private var at: String? = null
    private val places = listOf("first", "second", "side", "elsewhere").associateWith { FocusRequester() }

    @Composable
    private fun Stop(name: String) = Box(Modifier.size(40.dp).focusRequester(places.getValue(name)).onFocusChanged { if (it.isFocused) at = name else if (at == name) at = null }.focusable())

    private fun turn() = repeat(12) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }

    private fun go(name: String) { places.getValue(name).requestFocus(); turn(); assertEquals(name, at) }

    private fun panes(mode: InputMode, block: () -> Unit) {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val focus = PaneFocus()
        val keys = object : InputModeManager {
            override val inputMode = mode
            override fun requestInputMode(inputMode: InputMode) = false
        }
        controller.get().keepWindowFocus()
        controller.get().setContent {
            CompositionLocalProvider(LocalInputModeManager provides keys) {
                KeysReturn(focus, PanePart.Side, side) { free }
                Row {
                    Stop("elsewhere")
                    Box(Modifier.keysIn(focus, PanePart.Main)) { Row { Stop("first"); Stop("second") } }
                    if (side) Box(Modifier.keysIn(focus, PanePart.Side)) { Stop("side") }
                }
            }
        }
        turn()
        try { block() } finally {
            controller.pause().stop().destroy()
            // Drain the shared Compose frame clock before Robolectric replaces the looper.
            turn()
        }
    }

    @Test
    fun `removing a focused view does not send Android searching back into the list`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.keepWindowFocus()
            val content = activity.requireViewById<ViewGroup>(android.R.id.content)
            val list = EditText(activity)
            val page = EditText(activity)
            content.addView(list)
            content.addView(page)
            assertTrue(page.requestFocus())
            content.removeView(page)
            // The same default focus request Android makes when it detaches the focused view.
            assertTrue(activity.window.decorView.requestFocus(View.FOCUS_DOWN))
            assertSame(content, content.findFocus())
            var received = 0
            list.setOnKeyListener { _, key, _ ->
                if (key == KeyEvent.KEYCODE_DPAD_DOWN) received++
                true
            }
            assertTrue(content.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN)))
            assertEquals(1, received)
            assertSame(list, content.findFocus())
        } finally { controller.pause().stop().destroy() }
    }

    @Test
    fun `the keys go back to what they left in the conversation`() = panes(InputMode.Keyboard) {
        go("second"); go("side")
        side = false; turn()
        assertEquals("second", at)
    }

    @Test
    fun `keys that never were in the conversation begin there`() = panes(InputMode.Keyboard) {
        go("side")
        side = false; turn()
        assertEquals("first", at)
    }

    @Test
    fun `keys that had left the pane stay where they are`() = panes(InputMode.Keyboard) {
        go("side"); go("second")
        side = false; turn()
        assertEquals("second", at)
    }

    @Test
    fun `beneath another page the conversation does not take them`() = panes(InputMode.Keyboard) {
        go("second"); go("side")
        free = false; side = false; turn()
        assertEquals(false, at == "second")
    }

    @Test
    fun `a hand brings no keyboard back`() = panes(InputMode.Touch) {
        go("second"); go("side")
        side = false; turn()
        assertEquals(false, at == "second")
    }
}
