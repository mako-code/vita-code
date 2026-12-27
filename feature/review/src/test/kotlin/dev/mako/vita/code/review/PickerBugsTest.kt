package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
class PickerBugsTest {
    @Test
    fun `a long error loading labels leaves Save in reach`() = OnePage().use { page ->
        var saved = false
        page.show {
            Box(Modifier.padding(bottom = 228.dp)) {
                val commit = PickCommit("Save", "Remove label", Sending(rememberCoroutineScope())) { saved = true }
                PickSheet("Labels", "Search", "", {}, listOf(PickItem("a", "A", null, false) {}), true, false, null, "",
                    error = "Could not load labels.\n".repeat(40), commit = commit) {}
            }
        }
        val nodes = page.views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        val save = nodes.first { it.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Save" } == true }
        assertTrue("Save at ${save.boundsInRoot}", save.boundsInRoot.height > 0 && save.boundsInRoot.bottom <= 340)
        page.tap("Save")
        assertTrue(saved)
    }
}
