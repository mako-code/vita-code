package dev.mako.vita.code.ui.theme

import android.graphics.Paint
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MesloTest {
    @Test fun oneFaceForChatAndTerminal() {
        val resources = RuntimeEnvironment.getApplication().resources
        val face = Meslo.load(resources)
        assertSame(face, Meslo.load(resources))
        val paint = Paint().apply { typeface = face }
        assertTrue(paint.hasGlyph("\uE0B0"))
        assertTrue(paint.measureText("iiii") == paint.measureText("WWWW"))
    }
}
