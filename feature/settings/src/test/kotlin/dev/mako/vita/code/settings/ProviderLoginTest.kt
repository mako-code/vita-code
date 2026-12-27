package dev.mako.vita.code.settings

import android.content.ClipDescription
import android.content.ClipboardManager
import androidx.compose.ui.semantics.SemanticsProperties
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h920dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProviderLoginTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val method = "provider.auth.subscribe"

    private fun open(signedIn: Boolean = false, font: Float = 1f): ToolStage {
        val status = if (signedIn) "authenticated" else "unauthenticated"
        mac.config = json("""{"settings":{},"providers":[{"driver":"githubCopilot","instanceId":"work",
            "auth":{"status":"$status","canLogout":false},"installed":true,"setup":{"canAuthenticate":true}}]}""")
        return ToolStage("/${SettingsPages.Providers}", computer, font = font).also { screen = it }
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `a failed sign-in subscription offers a retry and identifies the account that owns sign-out`() {
        mac.answers[method] = { throw Refusal("Error", "No $method") }
        with(open(signedIn = true)) {
            until("retry") { row("Try again") != null }
            assertFalse(says(method))
            mac.answers[method] = { json("""{"phase":"idle"}""") }
            mac.streams += method
            touch("Try again")
            until("options") { row("Options for GitHub Copilot") != null }
            touch("Options for GitHub Copilot")
            val menu = checkNotNull(page.menu)
            assertTrue("GitHub CLI" in menu.head.detail.toString())
            assertEquals("Change account", (menu.groups.flatten().single() as Act).name)
            assertTrue(heard("provider.auth.logout").isEmpty())
        }
    }

    @Test fun `a menu cannot change the sign-in of an account that took the same ID`() {
        mac.streams += method
        mac.answers[method] = { json("""{"phase":"idle"}""") }
        with(open(signedIn = true)) {
            until("options") { row("Options for GitHub Copilot") != null }
            touch("Options for GitHub Copilot")
            val action = checkNotNull(page.menu).groups.flatten().filterIsInstance<Act>().single()
            mac.config = json("""{"settings":{},"providers":[{"driver":"githubCopilot","instanceId":"work",
                "displayName":"Another account","auth":{"status":"authenticated","canLogout":false},
                "installed":true,"setup":{"canAuthenticate":true}}]}""")
            until("replacement") { says("Another account") }
            action.run()
            until("warning or request") { says("settings changed") || heard("provider.auth.start").isNotEmpty() }
            assertTrue(heard("provider.auth.start").isEmpty())
        }
    }

    @Test fun `sign-in errors do not echo private provider details`() {
        mac.streams += method
        mac.answers[method] = { json("""{"phase":"idle"}""") }
        mac.answers["provider.auth.start"] = { throw Refusal("Error", "private sign-in detail") }
        with(open()) {
            until("ready") { row("Sign in") != null }
            touch("Sign in")
            until("failed") { says("private sign-in detail") || says("The sign-in couldn’t go on") }
            assertFalse(says("private sign-in detail"))
            assertTrue(row("Sign in") != null)
        }
    }

    @Test fun `a device code is copied only on request and the system knows to hide the preview`() {
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        clipboard.clearPrimaryClip()
        mac.streams += method
        mac.answers[method] = {
            json("""{"phase":"waiting","flowId":"f","interaction":{"type":"deviceCode","id":"a",
                "url":"https://example.test/verify","userCode":"ABCD-1234"}}""")
        }
        with(open()) {
            until("device code") { row("ABCD-1234") != null }
            assertFalse(clipboard.hasPrimaryClip())
            touch("ABCD-1234")
            until("copied") { clipboard.hasPrimaryClip() }
            val clip = checkNotNull(clipboard.primaryClip)
            assertEquals("ABCD-1234", clip.getItemAt(0).text)
            assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
            assertTrue(heard("provider.auth.respond").isEmpty())
            page.shot("provider-device-code")
        }
    }

    @Test fun `a computer without a keychain waits for an explicit answer for each interaction`() {
        fun ask(id: String) = json("""{"phase":"waiting","flowId":"f","interaction":{"type":"plaintextStorage","id":"$id"}}""")
        mac.streams += method
        mac.answers[method] = { ask("first") }
        mac.answers["provider.auth.respond"] = { json("{}") }
        with(open(font = 1.5f)) {
            val send = "provider.auth.respond"
            until("warning with both choices") { says("unencrypted file") && row("Don’t allow") != null && row("Save without encryption") != null }
            assertTrue(says("Studio Mac") && says("GitHub Copilot"))
            assertTrue(heard(send).isEmpty())
            page.shot("provider-without-keychain")
            touch("Don’t allow")
            until("declined") { heard(send).size == 1 }
            val first = heard(send).single()
            assertEquals("work", first["instanceId"].str())
            assertEquals("f", first["flowId"].str())
            assertEquals("first", first["interactionId"].str())
            assertEquals("plaintextStorage", first["response"].obj()?.get("type").str())
            assertEquals(false, first["response"].obj()?.get("allow").bool())
            fun enabled() = row("Save without encryption")?.config?.contains(SemanticsProperties.Disabled) == false
            until("first answer settled") { !enabled() }
            mac.push(method, ask("second"))
            until("the new question") { enabled() }
            touch("Save without encryption")
            until("allowed for the new question only") { heard(send).size == 2 }
            val second = heard(send).last()
            assertEquals("second", second["interactionId"].str())
            assertEquals(true, second["response"].obj()?.get("allow").bool())
        }
    }
}
