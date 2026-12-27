package dev.mako.vita.code.review

import androidx.compose.runtime.Composable
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.review.pull.GuideModel
import dev.mako.vita.code.review.pull.PullModel
import dev.mako.vita.code.review.pull.PullTarget
import dev.mako.vita.code.review.pull.stop
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.protocol.review.GuideNote
import dev.mako.vita.protocol.review.GuideResult
import dev.mako.vita.protocol.review.GuideStop
import dev.mako.vita.protocol.review.PullRef
import dev.mako.vita.protocol.review.ReviewGuide
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullGuideNotesBugsTest {
    @Test
    fun `short guide notes leave separate 48 dp tap targets`() {
        OnePage().use { page ->
            val navigator = object : Navigator by page {
                override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = page.show { content {} }
            }
            val model = PullModel(
                PullTarget("a", PullRef("p", null, "org/repo", 1)), null, false, false, false, Answer(), Answer(), Answer(), Answer(),
                null, null, false, false, mutableListOf(), page.graph, navigator, page.graph.scope,
            )
            val notes = (1..2).map { GuideNote("file.kt", it, "Note $it") }
            val answer = Answer<GuideResult>()
            answer.value = GuideResult(ReviewGuide("head", 0, listOf(GuideStop("Changes", notes = notes))))
            navigator.stop(model, GuideModel(true, answer, false, false, null) {}, 0)
            page.until { "Note 2" in page.words() }
            val nodes = page.views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
            fun top(title: String) = nodes.single { it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == title }.boundsInRoot.top
            assertTrue(top("Note 2") - top("Note 1") >= 48f)
        }
    }
}
