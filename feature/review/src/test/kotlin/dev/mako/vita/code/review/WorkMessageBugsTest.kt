package dev.mako.vita.code.review

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.work.WorkMessage
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.dock.DockHeight
import dev.mako.vita.code.ui.dock.LocalDockHeight
import dev.mako.vita.code.ui.theme.Vita
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-mdpi")
class WorkMessageBugsTest {
    @Test
    fun theEndOfALongMessageScrollsAboveTheBar() = OnePage().use { page ->
        val bar = object : DockHeight { override fun px(density: Density) = 72 }
        page.show {
            Box(Modifier.requiredHeight(240.dp)) {
                CompositionLocalProvider(LocalDockHeight provides bar) {
                    WorkMessage {
                        Text("Line\n".repeat(40), Vita.type.body)
                        QuietAction("Show files") {}
                    }
                }
            }
        }
        fun nodes() = page.views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        val column = nodes().first { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
        column.config[SemanticsActions.ScrollBy].action!!(0f, 5000f)
        page.frames()
        val action = nodes().first { it.config.getOrNull(SemanticsActions.OnClick) != null }
        assertTrue("action: ${action.boundsInRoot}", action.boundsInRoot.height >= 48f && action.boundsInRoot.bottom <= column.boundsInRoot.bottom - 72f)
    }
}
