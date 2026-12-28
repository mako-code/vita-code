package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.pull.DiffEmpty
import dev.mako.vita.code.review.pull.PullModel
import dev.mako.vita.code.review.pull.PullTarget
import dev.mako.vita.code.review.pull.rememberPullFiles
import dev.mako.vita.code.ui.dock.DockHeight
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.protocol.review.PullRef
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullDiffBugsTest {
    @Test
    fun `the offline notice scrolls above the dock in split screen`() = OnePage().use { page ->
        val model = PullModel(
            PullTarget("a", PullRef("p", null, "org/repo", 1)), null, false, false, false,
            Answer(), Answer(), Answer(), Answer(), null, null, false, false, mutableListOf(), page.graph, page, page.graph.scope,
        )
        val dock = object : DockHeight {
            override fun px(density: Density) = with(density) { 80.dp.roundToPx() }
        }
        page.show {
            CompositionLocalProvider(LocalDockHeight provides dock, LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                Box { Box(Modifier.height(220.dp)) { DiffEmpty(model, rememberPullFiles(model, null)) } }
            }
        }
        val nodes = page.views().filterIsInstance<RootForTest>().single().semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
        val notice = nodes.first { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text.startsWith("These changes") } == true }
        generateSequence(notice) { it.parent }.firstNotNullOfOrNull {
            it.config.getOrNull(SemanticsActions.ScrollBy)?.action
        }?.invoke(0f, 2000f)
        page.frames()
        val bounds = notice.boundsInRoot
        assertTrue("End of notice at $bounds", bounds.height > 0 && bounds.bottom <= 140 * page.app.resources.displayMetrics.density + 1)
    }
}
