package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w891dp-h411dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddressBugsTest {
    @Test fun `save stays in reach with the keyboard up`() {
        lateinit var computer: EnvironmentConnection
        val page = StrandPage(prepare = { computer = studioMac(seen = false) }) {
            Box(Modifier.height(180.dp)) { AddressSheet(computer) {} }
        }
        page.ready()
        val save = page.nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Save" } == true && SemanticsActions.OnClick in node.config }
        assertTrue("Save: ${save.boundsInRoot}", save.boundsInRoot.height >= 48f)
        page.end()
    }
}
