package dev.mako.vita.code.settings

import android.content.ClipboardManager
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import java.util.Locale
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A computer that is reached at one of the long addresses of T3 Connect. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectNamesTest {
    private val host = "prod-0a1b2c3d4e5f60718293a4b5c6d7e8f9.t3coderelay.com"

    private fun page(vararg more: SavedRoute): StrandPage {
        Locale.setDefault(Locale.US)
        val route = SavedRoute.paired("https://$host/".toHttpUrl(), Credential.Bearer("x"))
        return StrandPage(prepare = {
            studioMac(Link.Online).let { mac ->
                mac.set("_record", mac.saved.copy(routes = listOf(route) + more))
                mac.set("_route", route)
            }
        }) { EnvironmentScreen(Route.Environment("mac")) }.apply { ready(); turn(60) }
    }

    @Test fun `it is called T3 Connect, once below the name and once among the ways`() {
        val page = page()
        val said = page.spoken()
        assertTrue("$said", "Through T3 Connect" in said)
        assertEquals("$said", 1, said.count { it.startsWith("T3 Connect") })
        assertFalse("$said", said.any { "t3coderelay" in it })

        val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        clipboard.clearPrimaryClip()
        page.press("MCP address")
        page.frame()
        assertEquals("https://$host/mcp", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

        page.press("T3 Connect")
        page.turn(4)
        assertEquals("its address is where it can be changed", host, page.menu!!.head.detail.toString())
        page.shot("connect-names")
        page.end()
    }

    @Test fun `with the other way over T3 Connect it is still one, whose menu tells them apart`() {
        val page = page(SavedRoute.Relay)
        assertEquals(1, page.spoken().count { it.startsWith("T3 Connect") })
        page.press("T3 Connect")
        page.turn(4)
        val ways = page.menu!!.groups.first()
        assertEquals(listOf("T3 Connect", "T3 Connect"), ways.map { it.name })
        assertEquals(listOf(host, null), ways.map { it.note })
        page.end()
    }
}
