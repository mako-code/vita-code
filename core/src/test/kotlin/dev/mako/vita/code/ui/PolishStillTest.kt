package dev.mako.vita.code.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PolishStillTest {
    @Test
    fun `without animations the words are simply others`() {
        val field = TextFieldState("make it fast pls")
        val state = PolishState { field.text.toString() }
        val room = Showroom(still = true) { Stand(dark = true) { PolishBox(field, state) } }
        state.start(); room.frames(3)
        assertEquals("no light", 0f, state.glow, 0f)
        room.scope.launch { state.arrive { field.setTextAndPlaceCursorAtEnd("Make it fast.") } }
        room.frames(1)
        assertEquals("Make it fast.", field.text.toString())
        assertFalse(state.moving || state.busy)
        assertEquals(1, state.landed)
        room.end()
    }
}
