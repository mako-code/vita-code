package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h800dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DiagnosisBugsTest {
    @Test fun `a long trace does not squeeze its label out of the report`() {
        val trace = "0123456789abcdef".repeat(2)
        val page = StrandPage(font = 2f) {
            DiagnosisSheet("Computer", Diagnosis("Offline", "Network", null, emptyList(), emptyList(), listOf("Trace ID" to trace), null))
        }
        page.ready()
        val label = page.nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Trace ID" } == true }
        assertTrue("Trace label: ${label.boundsInRoot}", label.boundsInRoot.width > 0f)
        page.end()
    }
}
