package dev.mako.vita.code.composer

import android.view.InputDevice
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.InputDeviceBuilder

/** The cards over the message box with a real keyboard. */
internal abstract class CardKeys : CardTest() {
    @After fun fingers() = android.app.Instrumentation().setInTouchMode(true)

    private fun root(view: View): RootForTest? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { root(group.getChildAt(it)) } }
    fun keyboard() {
        android.app.Instrumentation().setInTouchMode(false)
        // Android tells every window that is there already, which nobody does here.
        (root(stage.window()) as ViewTreeObserver.OnTouchModeChangeListener).onTouchModeChanged(false)
        stage.turn(100)
    }
    fun key(code: Int, meta: Int = 0, hardware: Boolean = false) {
        val device = if (hardware) InputDeviceBuilder.newBuilder().setId(77).setName("External").setDescriptor("usb")
            .setExternal(true).setSources(InputDevice.SOURCE_KEYBOARD).setKeyboardType(InputDevice.KEYBOARD_TYPE_ALPHABETIC).build() else null
        for (action in 0..1) {
            val event = if (device == null) KeyEvent(0, 0, action, code, 0, meta) else
                KeyEvent(1, 1, action, code, 0, meta, device.id, 0, 0, InputDevice.SOURCE_KEYBOARD).also { shadowOf(it).setDevice(device) }
            (root(stage.window()) as View).dispatchKeyEvent(event)
        }
        stage.turn(60)
    }
    private fun focused() = root(stage.window())!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true).filter { it.config.getOrNull(SemanticsProperties.Focused) == true }
        .flatMap { node -> node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }

    /** Goes on with Tab until [name] has the focus, [from] the beginning or from where it is, or [back] with Shift. */
    fun go(name: String, from: Boolean = true, back: Boolean = false) {
        val seen = ArrayList<String>()
        // The message box writes a Tab.
        if (from) (root(stage.window()) as View).clearFocus()
        repeat(40) {
            if (focused().any { name in it }) return
            key(KeyEvent.KEYCODE_TAB, if (back) KeyEvent.META_SHIFT_ON else 0)
            seen += focused()
        }
        assertTrue("keys never reach “$name”: $seen", false)
    }
}

internal class ModelKeysTest : CardKeys() {
    @Test
    fun `keys choose a model`() = with(stage) {
        offer(Three); open()
        keyboard()
        card()
        go("GPT-6.3-Astra")
        key(KeyEvent.KEYCODE_ENTER)
        until("it is chosen") { sees("Model: GPT-6.3-Astra") }
    }
}

internal class PlusKeysTest : CardKeys() {
    @Test
    fun `keys choose what the plus offers`() = with(stage) {
        offer(Three); open()
        keyboard()
        val before = words().toSet()
        tap("Add photos or files"); turn(700)
        val offered = (words().toSet() - before).filter { "Close" !in it }
        assertTrue("$offered", offered.isNotEmpty())
        go(offered.first())
        key(KeyEvent.KEYCODE_ENTER); turn(900)
        assertEquals("the card is gone", emptyList<String>(), offered.filter { it in words() })
    }
}
