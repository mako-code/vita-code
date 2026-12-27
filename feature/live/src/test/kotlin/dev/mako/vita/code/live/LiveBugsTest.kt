package dev.mako.vita.code.live

import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w891dp-h411dp-land-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LiveBugsTest {
    @Test
    fun `a long connection error scrolls its retry button above the controls`() {
        val mac = StandInMac()
        val stage = LiveStage(mac, font = 2f)
        try {
            stage.host.stop()
            @Suppress("UNCHECKED_CAST")
            val link = stage.host.javaClass.getDeclaredField("_link").apply { isAccessible = true }.get(stage.host) as MutableStateFlow<Link>
            link.value = Link.Blocked(LinkProblem({ "Connection failed. ".repeat(60) }, LinkPart.Machine, LinkTrouble.Network))

            fun checkRetry(close: String) {
                stage.until("the error and controls") { stage.sees("Retry now") && stage.sees(close) }
                stage.pass(800)
                val root = stage.find(stage.root) { it is RootForTest } as RootForTest
                fun nodes() = root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
                val scroll = nodes().first { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
                scroll.config[SemanticsActions.ScrollBy].action!!(0f, 100000f)
                stage.pass(1_600)
                val retry = nodes().first { it.config.getOrNull(SemanticsProperties.Text)?.any { word -> word.text == "Retry now" } == true }
                val button = generateSequence(retry) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick) != null }
                val bar = nodes().first { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(close) == true }
                assertTrue("$close covers ${button.boundsInRoot} at ${bar.boundsInRoot}", button.boundsInRoot.height > 0 && button.boundsInRoot.bottom <= bar.boundsInRoot.top)
            }
            stage.show { DeviceScreen(Route.Device(mac.id, "t")) }
            checkRetry("Close device")
            stage.show { BrowserScreen(Route.Browser(mac.id, "t")) }
            checkRetry("Close browser")
        } finally {
            stage.end()
            mac.close()
        }
    }
}
