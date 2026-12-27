package dev.mako.vita.code.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h568dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PermissionBugsTest {
    @Test fun `the last permission is reachable with large text in split screen`() {
        val page = StrandPage(font = 2f) {
            Box(Modifier.height(220.dp)) { PermissionSheet(emptySet(), false) }
        }
        page.ready()
        page.nodes().first { SemanticsActions.ScrollBy in it.config }.config[SemanticsActions.ScrollBy].action!!(0f, 10000f)
        page.turn(40)
        val last = page.nodes().first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == "Set up T3 Connect" } == true }
        assertTrue("Last permission: ${last.boundsInRoot}", last.boundsInRoot.height >= 48f)
        page.end()
    }

    @Test fun `the permission sheet stays open and changes from retry to the actual grants`() {
        val computer = ToolMac()
        val path = "/api/auth/session"
        val mac = computer.mac
        mac.pages[path] = {
            if (mac.visits.count { it.url.encodedPath == path } == 1) MockResponse.Builder().code(503).build()
            else MockResponse.Builder().code(200).body("""{"authenticated":true,"permissions":["access:read"]}""").build()
        }
        lateinit var host: EnvironmentConnection
        val page = StrandPage(font = 2f, prepare = { host = follows(mac, waitForScopes = false) }) {
            Box(Modifier.height(220.dp)) { PermissionSheet(host) }
        }
        try {
            page.ready()
            fun row(label: String) = page.nodes().firstOrNull { node ->
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
            }
            until("retry") { page.turn(2); row("Try again") != null }
            page.nodes().first { SemanticsActions.ScrollBy in it.config }.config[SemanticsActions.ScrollBy].action!!(0f, 10000f)
            page.turn(20)
            page.shot("permissions-sheet-retry")
            val retry = checkNotNull(row("Try again"))
            assertTrue(retry.boundsInRoot.height >= 48f)
            retry.config[SemanticsActions.OnClick].action!!()
            until("grants") { page.turn(2); row("Set up T3 Connect") != null }
            assertEquals(2, mac.visits.count { it.url.encodedPath == path })
            assertEquals(setOf("access:read"), host.scopes.value)
        } finally {
            page.end()
            computer.close()
        }
    }
}
