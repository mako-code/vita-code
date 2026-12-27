package dev.mako.vita.code.ui

import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.sign.signColumns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SignEditorBugsTest {
    @Test fun `signs keep a full touch target in split screen`() {
        for (pane in 200..320) {
            val width = (pane - 24).dp
            assertTrue(width / signColumns(width) >= 48.dp)
        }
        assertEquals(6, signColumns(296.dp))
    }
}
