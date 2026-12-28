package dev.mako.vita.code.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.dock.DockGap
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.dock.DockReturn
import dev.mako.vita.code.ui.dock.DockSlot
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.VitaTheme
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What stands in the bar ends where its card ends, however much of the screen it wants. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DockRoomTest {
    private lateinit var stage: Stage<String>
    private var wants by mutableStateOf<Dp>(200.dp)

    @Test
    fun `the conversation follows the first height correction in both directions`() = runBlocking {
        val density = Density(2.625f)
        val gap = with(density) { DockGap.roundToPx() }
        for (estimate in listOf(142, 288, 640)) {
            val slot = DockSlot(guess = estimate)
            assertEquals(estimate + gap, slot.px(density))
            slot.measured(254)
            assertEquals("no snap when the composer is measured", estimate + gap, slot.px(density))
            slot.right.snapTo(0.5f)
            assertEquals("half way", (estimate + 254) / 2 + gap, slot.px(density))
            slot.right.snapTo(1f)
            assertEquals(254 + gap, slot.px(density))
            slot.measured(320)
            assertEquals("ordinary edits still take effect immediately", 320 + gap, slot.px(density))
        }
    }

    @Test
    fun `a box that wants more than there is stays whole on its card`() {
        var chats by mutableStateOf(emptyList<DockReturn>())
        val room = Showroom {
            VitaTheme(true) {
                stage = rememberStage({ false })
                DockHost(stage, returns = chats) {
                    StageHost(stage, root = {
                        PageDock { Box(Modifier.fillMaxWidth().height(wants).semantics { contentDescription = "box" }) }
                        Box(Modifier.fillMaxSize())
                    }) { }
                }
            }
        }
        fun box(): SemanticsNode {
            fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
            return all(room.root.semanticsOwner.unmergedRootSemanticsNode).last { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("box") == true }
        }
        for (high in listOf(200.dp, 700.dp, 850.dp, 3_000.dp)) {
            wants = high; room.millis(1_200)
            val card = stage.dockPlace!!.card()
            val at = box().positionInRoot.y + box().size.height
            assertEquals("$high: the lower edge", card.bottom, at, 1.5f)
            assertTrue("$high: the upper edge is on the screen: $card", card.top >= 0f)
        }
        wants = 200.dp
        room.millis(900)
        val before = stage.dockPlace!!.card()
        chats = listOf(DockReturn(Route.Thread("a", "t", "Export"), "Question") {})
        room.millis(900)
        val after = stage.dockPlace!!.card()
        assertTrue("the return row has its own room inside the card", after.top < before.top && after.bottom == before.bottom)
        assertEquals(before.top, box().positionInRoot.y, 1.5f)
        chats = emptyList()
        room.millis(900)
        assertEquals(before, stage.dockPlace!!.card())
        room.end()
    }
}
