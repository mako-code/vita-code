package dev.mako.vita.code.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.ui.thread.askText
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h300dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SheetBugsTest : Navigator {
    private val sheets = SheetStack()
    override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
    override fun back() = Unit
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = sheets.show(content)
    override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit

    @Test
    fun `the last action can be reached after long messages and many choices`() {
        val room = Showroom(still = true) { Stand(true) { SheetHost(sheets) } }
        fun nodes() = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
        fun reach(label: String) {
            room.frames(10)
            nodes().firstNotNullOfOrNull { it.config.getOrNull(SemanticsActions.ScrollBy) }?.action?.invoke(0f, 5000f)
            room.millis(800)
            val text = nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label } }
            assertTrue("$label at ${text.boundsInRoot}", text.size.height > 0 && text.boundsInRoot.height >= text.size.height - 1)
            sheets.leave()
            room.frames(10)
        }
        val message = "A long explanation.\n".repeat(24)
        confirm("Continue?", message, "Continue") { }
        reach("Continue")
        actions("Choose", List(20) { Action("Choice $it") { } })
        reach("Choice 19")
        askText("Rename", "Name", "One", "Save", message) { }
        reach("Save")
        room.end()
    }
}
