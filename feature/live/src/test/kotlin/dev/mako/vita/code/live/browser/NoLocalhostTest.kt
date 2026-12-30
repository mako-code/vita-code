package dev.mako.vita.code.live.browser

import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowWebView

/** A phone whose web view is off or too old says so, and the computer's own browser shows the page instead. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoLocalhostTest {
    private lateinit var mac: StandInMac
    private lateinit var stage: LiveStage

    @After fun end() {
        stage.end()
        mac.close()
    }

    private fun show(capabilities: String, thread: String?) {
        ShadowWebView.setCurrentWebViewPackage(null)
        mac = StandInMac(capabilities)
        mac.answers["preview.open"] = { json("""{"tabId":"tab-1"}""") }
        stage = LiveStage(mac)
        stage.show { LocalPreviewScreen(Route.LocalPreview(mac.id, "http://localhost:3000/", thread)) }
        stage.until("the reason") { stage.sees("This phone can’t open localhost pages") }
        stage.turn(400)
    }

    @Test fun `it goes on in the streamed browser`() {
        show("""{"serverBrowser":{}}""", "t")
        stage.shot("no-localhost")
        stage.tap("Open in the streamed browser")
        stage.until("the browser") { stage.opened.isNotEmpty() }
        val asked = mac.asked("preview.open").single()
        assertEquals("http://localhost:3000/", asked["url"].str())
        assertEquals("server", asked["runtime"].str())
        assertEquals(Route.Browser(mac.id, "t", "tab-1"), stage.opened.single())
    }

    @Test fun `it is not offered by a computer without one`() {
        show("{}", "t")
        assertFalse(stage.sees("Open in the streamed browser"))
        assertTrue(mac.asked("preview.open").isEmpty())
    }
}
