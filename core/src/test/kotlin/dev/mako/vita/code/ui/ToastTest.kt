package dev.mako.vita.code.ui

import android.app.Application
import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A message at the bottom reaches somebody who listens as well, and stays as long as they asked Android for. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToastTest {
    private val state = ToastState()
    private lateinit var room: Showroom

    private fun nodes(): List<SemanticsNode> = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
    private fun shown() = nodes().any { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Archived" } }

    @Test
    fun `it is spoken, can be sent away, and waits for whoever needs longer`() {
        val manager = shadowOf(RuntimeEnvironment.getApplication().getSystemService(AccessibilityManager::class.java))
        manager.setEnabled(true); manager.setTouchExplorationEnabled(true)
        manager.setInteractiveUiTimeout(20_000); manager.setNonInteractiveUiTimeout(20_000)
        room = Showroom { Stand(true) { Box(Modifier.fillMaxSize()) { ToastHost(state, Modifier.align(Alignment.BottomCenter)) } } }
        room.millis(300)
        // A screen reader only speaks up for a place it knew before the words came into it.
        assertTrue("the place is there before", nodes().any { it.config.getOrNull(SemanticsProperties.LiveRegion) != null })

        var undone = false
        state.show("Archived", "Undo") { undone = true }
        room.millis(6_000)
        assertTrue("still there after the usual time", shown())
        val live = nodes().filter { it.config.getOrNull(SemanticsProperties.LiveRegion) != null }
        assertEquals("said once", 1, live.size)
        assertTrue("the message lies in it", generateSequence(nodes().first { "Archived" in it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }) { it.parent }.any { it.id == live[0].id })
        nodes().firstNotNullOf { it.config.getOrNull(SemanticsActions.Dismiss) }.action!!()
        room.millis(800)
        assertFalse("sent away without a swipe", shown())
        assertFalse(undone)

        state.show("Archived", "Undo") { undone = true }
        room.millis(18_000); assertTrue(shown())
        room.millis(4_000); assertFalse("and it does go", shown())
        room.end()
    }
}
