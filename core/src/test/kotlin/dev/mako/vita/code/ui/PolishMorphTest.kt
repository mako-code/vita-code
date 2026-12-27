package dev.mako.vita.code.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishMorphTest {
    private fun TextFieldState.set(text: String) = setTextAndPlaceCursorAtEnd(text)

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test
    fun `answers replace only the words they were asked for`() {
        val field = TextFieldState("make it fast pls")
        val state = PolishState { field.text.toString() }
        var interrupted = 0
        state.onInterrupted = { interrupted++ }
        val room = Showroom { Stand(dark = true) { PolishBox(field, state, Modifier.padding(12.dp)) } }
        // A scope without a clock of its own, as a caller outside the screen has.
        val outside = CoroutineScope(Dispatchers.Main)

        state.start(); room.millis(400)
        assertTrue(state.busy && !state.moving && state.glow > 0.9f)
        val first = outside.async { state.arrive { field.set("Make it fast, please.") } }
        room.millis(80)
        assertTrue(state.moving)
        assertEquals("the old words stay until they are gone", "make it fast pls", field.text.toString())
        room.millis(1_600)
        assertTrue(first.getCompleted())
        assertEquals("Make it fast, please.", field.text.toString())
        assertEquals(1, state.landed)
        assertFalse(state.busy || state.moving)
        assertEquals(0f, state.glow, 0f)

        outside.launch { state.undo { field.set("make it fast pls") } }
        room.millis(1_200)
        assertEquals("make it fast pls", field.text.toString())
        assertFalse(state.moving)
        assertEquals("Undo is no interruption", 0, interrupted)

        // The user writes while it works.
        state.start(); room.millis(200)
        field.set("make it fast pls and small"); room.frames(3)
        assertFalse(state.busy)
        assertEquals(1, interrupted)
        val late = outside.async { state.arrive { field.set("never") } }
        room.millis(300)
        assertFalse("a late answer is not taken", late.getCompleted())
        assertEquals("make it fast pls and small", field.text.toString())

        // The user writes while the old words already go.
        state.start(); room.millis(200)
        val going = outside.async { state.arrive { field.set("never") } }
        room.millis(60)
        field.set("mine"); room.millis(600)
        assertFalse(going.getCompleted())
        assertEquals("mine", field.text.toString())
        assertFalse(state.moving)
        assertEquals(2, interrupted)

        // The user writes while the new words form: they keep the answer and what they typed.
        state.start(); room.millis(200)
        val forming = outside.async { state.arrive { field.set("The answer") } }
        room.millis(500)
        assertTrue(state.moving)
        field.set("The answer!"); room.millis(300)
        assertTrue(forming.getCompleted())
        assertFalse(state.moving)
        assertEquals("The answer!", field.text.toString())
        assertEquals("nothing was waiting any more", 2, interrupted)

        // Failure, and a draft from nothing.
        state.start(); room.millis(300); state.stop(); room.millis(700)
        assertEquals("The answer!", field.text.toString())
        assertEquals(0f, state.glow, 0f)
        field.set(""); room.frames(2)
        state.start(); room.millis(300)
        val draft = outside.async { state.arrive { field.set("Yes, go on with the second step.") } }
        room.millis(1_600)
        assertTrue(draft.getCompleted())
        assertEquals("Yes, go on with the second step.", field.text.toString())

        // The page is left while the old words go: the answer is there all the same, and once.
        state.start(); room.millis(200)
        var put = 0
        val left = outside.launch { state.arrive { put++; field.set("Yes, go on.") } }
        room.millis(60)
        assertEquals("Yes, go on with the second step.", field.text.toString())
        left.cancel(); room.frames(2)
        assertEquals("Yes, go on.", field.text.toString())
        assertFalse(state.busy || state.moving)
        state.start(); room.millis(200)
        val seen = outside.launch { state.arrive { put++; field.set("Yes, go on with it.") } }
        room.millis(500)
        assertTrue(state.moving)
        seen.cancel(); room.frames(2)
        assertEquals("one that has begun to form is not set again", 2, put)

        // Somebody who wrote just before leaving keeps their own words.
        state.start(); room.millis(200)
        val mine = outside.launch { state.arrive { field.set("never") } }
        room.millis(60)
        field.set("my own"); mine.cancel(); room.frames(2)
        assertEquals("my own", field.text.toString())
        room.end()

        // Gone from the screen, texts are only swapped.
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        state.start()
        val gone = outside.async { state.arrive { field.set("Quietly") } }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertTrue(gone.getCompleted())
        assertEquals("Quietly", field.text.toString())
    }
}
