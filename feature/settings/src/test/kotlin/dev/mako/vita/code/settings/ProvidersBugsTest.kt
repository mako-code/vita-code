package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The space left above the keyboard in a short window. */
internal fun checkSheetButton(label: String, sheet: @Composable (Machine) -> Unit) = StandInMac().use { mac ->
    lateinit var machine: Machine
    val page = StrandPage(font = 2f, prepare = {
        val host = follows(mac)
        machine = Machine(host, host.link.value, null, null, emptyMap())
    }) { Box(Modifier.height(180.dp)) { sheet(machine) } }
    try {
        page.ready()
        page.nodes().firstOrNull { SemanticsProperties.VerticalScrollAxisRange in it.config }
            ?.config?.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, 5000f)
        page.turn(40)
        val button = page.nodes().first { node ->
            SemanticsActions.OnClick in node.config && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == label }
        }
        assertTrue("$label is clipped: ${button.boundsInRoot}", button.boundsInRoot.height >= 48f && button.boundsInRoot.height >= button.size.height - 1)
    } finally { page.end() }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProvidersBugsTest {
    @Test fun `adding an account is reachable above the keyboard`() = checkSheetButton("Add") { ClaudeSheet(it, null) {} }
}
