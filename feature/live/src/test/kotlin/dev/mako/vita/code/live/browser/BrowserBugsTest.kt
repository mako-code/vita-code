package dev.mako.vita.code.live.browser

import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.live.BarScene
import dev.mako.vita.protocol.PreviewControl
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BrowserBugsTest {
    @Test
    fun `a long page question leaves the browser controls in reach above the keyboard`() {
        var question = Rect.Zero
        var bar = Rect.Zero
        val dialog = PreviewControl.Dialog("prompt", "Choose a name. ".repeat(100), "", "d")
        val scene = BarScene(font = 2f) {
            Column(Modifier.height(220.dp)) {
                Asked(dialog) { PageDialog(it, true, Modifier.onGloballyPositioned { question = it.boundsInRoot() }) { _, _, _ -> } }
                BrowserBar("", true, {}, true, true, {}, {}, {}, {}, Modifier.onGloballyPositioned { bar = it.boundsInRoot() })
            }
        }
        try {
            val density = scene.root.resources.displayMetrics.density
            assertTrue("question $question, controls $bar", question.height > 0 && question.bottom <= bar.top && bar.height >= 48 * density && bar.bottom - question.top <= 220 * density + 1)
        } finally {
            scene.end()
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w320dp-h640dp-420dpi")
    fun `a local page names its computer and keeps its port beside a long name`() {
        var linked by mutableStateOf(true)
        var expanded by mutableStateOf(true)
        val name = "The big studio computer in the back room"
        val scene = BarScene {
            Column { BrowserBar("http://localhost:5173/cart", expanded, { expanded = true }, true, true, {}, {}, {}, {}, machine = name, linked = linked) }
        }
        fun nodes() = scene.owner(scene.root)!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
        fun checkPort() {
            val port = nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { "5173" in it.text } == true }
            val layouts = mutableListOf<TextLayoutResult>()
            assertTrue(port.config[SemanticsActions.GetTextLayoutResult].action!!(layouts))
            // The font's fractional line height can round down by a pixel. Check the
            // horizontal extent of the port, including the last digit, directly.
            val text = layouts.single()
            assertFalse("the port is ellipsized", text.isLineEllipsized(0))
            assertEquals(text.layoutInput.text.length, text.getLineEnd(0, visibleEnd = true))
            assertTrue(text.getLineRight(0) <= text.size.width + 0.5f)
            assertTrue(port.boundsInRoot.width > 0 && port.boundsInRoot.right <= scene.root.width)
        }
        fun address() = nodes().first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Address, http://localhost:5173/cart on $name") == true }
        try {
            scene.shot("browser-port")
            checkPort()
            assertEquals(null, address().config.getOrNull(SemanticsProperties.StateDescription))
            linked = false
            scene.turn(10)
            assertEquals("$name is not connected", address().config.getOrNull(SemanticsProperties.StateDescription))
            expanded = false
            scene.turn(80)
            scene.shot("browser-port-folded")
            checkPort()
        } finally {
            scene.end()
        }
    }
}
