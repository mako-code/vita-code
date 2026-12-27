package dev.mako.vita.code.review

import androidx.compose.runtime.mutableStateOf
import dev.mako.vita.code.review.pull.PullListModel
import dev.mako.vita.code.review.pull.PullRefine
import dev.mako.vita.code.review.pull.rememberPullViews
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.protocol.review.PullFilters
import dev.mako.vita.protocol.review.PullListControls
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullFiltersBugsTest {
    @Test
    fun `labels and authors can share names with the fixed filter rows`() {
        OnePage().use { page ->
            val model = PullListModel(ReviewStore(page.graph), page.graph.scope)
            val controls = PullListControls(filters = PullFilters(labels = listOf(listOf("All:"))))
            val refine = PullRefine(emptyList(), null, controls, "author:Me:", model, { _, _ -> }, {})
            val panel = mutableStateOf(R.string.review_labels)
            page.show {
                val menu = refine.menu(page, rememberPullViews(refine))
                menu.groups.flatten().filterIsInstance<Panel>().single { it.name == say(panel.value) }.content {}
            }
            assertTrue("All:" in page.words())
            panel.value = R.string.review_author
            page.frames()
            assertTrue("Me:" in page.words())
        }
    }
}
