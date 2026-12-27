package dev.mako.vita.code.live.terminal

import android.app.Activity
import android.content.Context
import android.os.Looper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalKeyboardTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val keyboard = shadowOf(activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
    private val page = FrameLayout(activity).also { it.addView(EditText(activity)); activity.setContentView(it) }
    private val terminal = TerminalView(activity, CoroutineScope(Dispatchers.Main)).also { page.addView(it) }

    private fun type() {
        terminal.setTyping(true)
        terminal.showKeyboard()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(keyboard.isSoftInputVisible)
    }

    /** The message box of the chat behind it must not inherit the keyboard. */
    @Test
    fun `a terminal that goes away takes its keyboard along`() {
        type()
        page.removeView(terminal)
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(keyboard.isSoftInputVisible)
    }

    @Test
    fun `a terminal on its way out hides the keyboard before it is gone`() {
        type()
        terminal.hideKeyboard()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(keyboard.isSoftInputVisible)
        assertFalse(terminal.isFocused)
    }
}
