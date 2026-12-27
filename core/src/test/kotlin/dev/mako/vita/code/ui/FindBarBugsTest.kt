package dev.mako.vita.code.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.ui.kit.FindBar
import dev.mako.vita.code.ui.kit.FindWords
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FindBarBugsTest {
    @Test
    fun `a long search error leaves room to edit and step through matches`() {
        val words = FindWords("Search", "Close", "Previous", "Next")
        val room = Showroom {
            Stand(true) {
                FindBar("one", {}, words, "The computer disconnected before the search could finish.", false, {}) {}
            }
        }
        val nodes = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
        for (label in listOf(words.label, words.previous, words.next)) {
            val node = nodes.first { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
            assertTrue("$label at ${node.boundsInRoot}", node.boundsInRoot.width >= 96f)
        }
        room.end()
    }
}
