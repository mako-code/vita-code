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
import dev.mako.vita.code.ui.dock.DockForm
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
import org.junit.Assert.assertFalse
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
    private val density = Density(2.625f)
    private val gap = with(density) { DockGap.roundToPx() }

    private fun DockSlot.assertHeight(expected: Int) {
        assertEquals("card", expected.toFloat(), tall(), 0f)
        assertEquals("room on the page", expected + gap, px(density))
    }

    @Test
    fun `the conversation follows the first height correction in both directions`() = runBlocking {
        for (estimate in listOf(142, 288, 640)) {
            val slot = DockSlot(guess = estimate)
            assertEquals(null, slot.correction)
            assertEquals(estimate + gap, slot.px(density))
            slot.measured(254)
            assertEquals("no snap when the composer is measured", estimate + gap, slot.px(density))
            assertEquals(254 - estimate, slot.correction)
            slot.right.snapTo(0.5f)
            assertEquals(254 + gap, slot.px(density) + slot.correction!!)
            assertEquals("half way", (estimate + 254) / 2 + gap, slot.px(density))
            slot.right.snapTo(1f)
            assertEquals(254 + gap, slot.px(density))
            assertEquals(0, slot.correction)
            slot.measured(320)
            assertEquals("ordinary edits still take effect immediately", 320 + gap, slot.px(density))
        }
    }

    @Test
    fun `a composer measured before the page moves reserves its final height throughout the transition`() {
        for (estimate in listOf(142, 640)) {
            var progress = 0f
            val slot = DockSlot(guess = estimate) { progress }
            slot.own.form = DockForm.Write { }
            slot.measured(0)
            assertEquals(null, slot.correction)
            slot.measured(254)
            assertFalse(slot.correctsHeight)
            for (step in 0..10) {
                progress = step / 10f
                assertEquals(254 + gap, slot.px(density))
                assertEquals(0, slot.correction)
            }
            slot.measured(320)
            assertEquals(320 + gap, slot.px(density))
        }
    }

    @Test
    fun `a return row does not make an unfinished composer ready`() = runBlocking {
        val slot = DockSlot(guess = 142)
        slot.own.form = DockForm.Write { }
        slot.returns = true
        slot.returnHeight = 126
        slot.measured(0)
        assertFalse(slot.measured)
        slot.assertHeight(142 + 126)
        slot.measured(254)
        assertTrue(slot.measured)
        slot.assertHeight(142 + 126)
        slot.right.snapTo(0.5f)
        slot.returnHeight = 64
        slot.assertHeight(198 + 64)
        slot.returnHeight = 0
        slot.assertHeight(198)
    }

    @Test
    fun `a draft resizing during the correction stays between the estimate and its latest size`() = runBlocking {
        val slot = DockSlot(guess = 142)
        slot.measured(640)
        slot.right.snapTo(0.5f)
        slot.assertHeight(391)
        slot.measured(142)
        slot.assertHeight(142)
        slot.measured(254)
        slot.assertHeight(198)
        slot.measured(1_600)
        slot.assertHeight(871)
        slot.right.snapTo(1.005f)
        slot.assertHeight(1_600)

        val tallDraft = DockSlot(guess = 1_600)
        tallDraft.measured(142)
        tallDraft.right.snapTo(1.005f)
        tallDraft.assertHeight(142)
    }

    @Test
    fun `when the first size needs no correction edits take effect at once`() {
        for (estimate in listOf(0, 142)) {
            val slot = DockSlot(guess = estimate)
            slot.measured(142)
            slot.measured(254)
            slot.assertHeight(254)
        }
    }

    @Test
    fun `opening and leaving threads remember only their measured composer`() = runBlocking {
        val pages = Stage<Route.Thread>(this, guess = { 288 })
        fun open(id: String): DockSlot {
            pages.put(Route.Thread("a", id))
            return pages.layers.last().dock
        }
        val first = open("first")
        first.returns = true
        first.returnHeight = 126
        first.measured(254)
        open("second").assertHeight(254)
        pages.take()
        first.measured(142)
        pages.take()

        val onlyReturns = open("third")
        onlyReturns.assertHeight(142)
        onlyReturns.own.form = DockForm.Hidden
        onlyReturns.returns = true
        onlyReturns.returnHeight = 126
        onlyReturns.measured(0)
        assertTrue(onlyReturns.measured)
        onlyReturns.assertHeight(126)
        pages.take()
        open("fourth").assertHeight(142)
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
