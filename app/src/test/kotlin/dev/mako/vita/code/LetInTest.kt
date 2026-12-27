package dev.mako.vita.code

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** A device asks to be let in at a computer that this phone looks after. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LetInTest {
    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    /** The question lies over the app in a window of its own. */
    private fun question(): List<SemanticsNode> = ShadowDialog.getShownDialogs().filter { it.isShowing }.mapNotNull { it.window?.decorView }.flatMap(::roots)
        .onEach { it.measureAndLayoutForTest() }.flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }

    private fun said(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    private fun asks(text: String = "Let this device in?") = question().any { node -> said(node).any { text in it } }
    private fun answer(text: String) = question().filter { text in said(it) }
        .firstNotNullOf { found -> generateSequence(found) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.action != null } }.config[SemanticsActions.OnClick].action!!()

    @Test
    fun `the question leaves with its computer and comes back with it`() = StandInMac().use { mac ->
        with(Phone()) {
            mac.config = json("""{"settings":{"requireConnectDeviceApproval":true},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}""")
            mac.answers["subscribeAuthAccess"] = {
                json("""{"type":"snapshot","payload":{"pairingLinks":[{"id":"waiting","createdAt":"${StandInMac.Then}","connectDeviceRequest":{"verificationCode":"AAAA-AAAA","client":{"browser":"Safari","os":"iOS"}}}],"connectDevices":[]}}""")
            }
            mac.pages["/api/auth/connect-devices/approve"] = { MockResponse(body = """{"approved":true}""") }
            val host = join(mac)
            until("it asks") { asks() }

            // Nobody can answer while the computer sleeps, and the app is not to wait behind the question.
            mac.away = true
            until("the question is gone", 10_000) { !asks() }
            mac.away = false; host.wake()
            until("it asks again") { asks() }

            answer("Approve")
            until("it is answered") { !asks() }
            assertEquals(listOf("""{"pairingLinkId":"waiting"}"""), mac.visits.filter { it.url.encodedPath == "/api/auth/connect-devices/approve" }.map { it.body?.utf8() })
            end()
        }
    }
}
