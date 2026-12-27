package dev.mako.vita.code.settings

import android.content.ClipDescription
import android.content.ClipboardManager
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChatGptTransferTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private val laptop = StandInMac(id = "laptop", label = "Laptop")
    private lateinit var screen: ToolStage
    private val subscribe = "provider.auth.subscribe"
    private val connect = "provider.chatgpt.reconnect-profile"
    private val other = "provider.chatgpt.handoff.subscribe"
    private val receive = "provider.chatgpt.import-profile"
    private val another = "Sign in on another computer"
    private val copy = "Copy sign-in link"
    private val confirm = "Use this account on Studio Mac"
    private val fail = "Couldn’t finish the transfer"
    private val callback = "http://127.0.0.1:52201/auth/callback"
    private val state = "t".repeat(32)
    private val url = "https://auth.openai.com/api/accounts/authorize?response_type=code&client_id=oaiapp_123" +
        "&redirect_uri=$callback&state=$state&code_challenge_method=S256&code_challenge=${"c".repeat(43)}" +
        "&login_hint=hidden&id_token_hint=hidden"
    private val waiting = json("""{"phase":"waiting","flowId":"f","interaction":{"type":"browser","id":"f",
        "url":"$url","acceptsCallback":true,"requiresConsent":false}}""")
    private val finish = json("""{"phase":"finished","profile":{"registration":{"clientId":"oaiapp_123","subject":"fixture"},
        "credentials":{"issuer":"https://auth.openai.com","subject":"fixture","clientId":"oaiapp_123",
            "accessToken":"private-example","idToken":"private-example","refreshToken":null,
            "scopes":["chatgpt.tokens.use.direct"],"email":"user@example.test","expiresAt":4102444800000,"earliestRefreshAt":null}}}""")
    private fun config(name: String) = json("""{"settings":{"providerInstances":{"office":{"driver":"codex","config":{"setupMode":"managed"}}}},
        "providers":[{"driver":"codex","displayName":"$name","instanceId":"office","auth":{"status":"unauthenticated"},
        "enabled":true,"installed":true,"setup":{"canAuthenticate":true}}]}""")

    private fun open(font: Float = 1f): ToolStage {
        mac.config = config("Work")
        laptop.config = json("""{"settings":{},"providers":[]}""")
        mac.streams += subscribe
        laptop.streams += other
        mac.answers[subscribe] = { json("""{"phase":"idle","methods":[{"id":"chatgpt","name":"ChatGPT"}]}""") }
        mac.answers[connect] = { json("""{"clientId":"oaiapp_123","subject":"fixture","idTokenHint":"hidden"}""") }
        laptop.answers[other] = { json("""{"phase":"auth","state":$waiting}""") }
        mac.answers[receive] = { json("""{"phase":"succeeded"}""") }
        return ToolStage("/${SettingsPages.Providers}", computer, font = font, more = {
            follows(laptop, "Laptop", append = true)
        }).also { screen = it }
    }

    private fun ToolStage.begin() {
        until("option") { row(another) != null }
        touch(another)
        until("trusted computer") { row("Laptop") != null && says("computer you trust") }
        assertTrue(heard(connect).isEmpty())
        touch("Laptop")
        until("copy") { row(copy) != null }
    }

    private fun ToolStage.finishLogin() {
        laptop.push(other, finish)
        until("explicit transfer") { row(confirm) != null }
        assertTrue(heard(receive).isEmpty())
        assertFalse(says("user@example.test") || says("private-example"))
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        laptop.close()
        computer.close()
    }

    @Test fun `two real RPC connections route sign-in and import separately with no automatic transfer`() {
        val clipboard = RuntimeEnvironment.getApplication().getSystemService(ClipboardManager::class.java)
        with(open()) {
            begin()
            assertEquals(json("""{"instanceId":"office","methodId":"chatgpt"}"""), heard(connect).single())
            val subscription = laptop.asked(other).single()
            assertEquals("office", subscription["instanceId"].str())
            assertEquals(StandInMac.Id, subscription["environmentId"].str())
            assertFalse("hidden" in subscription.toString())
            assertTrue(subscription["attemptId"].str()!!.isNotBlank())
            page.shot("transfer-browser")
            touch(copy)
            val clip = checkNotNull(clipboard.primaryClip)
            assertTrue(clip.description.extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE))
            val text = clip.getItemAt(0).text.toString()
            assertTrue(text.startsWith("https://auth.openai.com/"))
            assertFalse("hidden" in text)
            finishLogin()
            page.shot("transfer-confirm")
            touch(confirm)
            until("import") { heard(receive).isNotEmpty() && row("Done") != null }
            val request = heard(receive).single()
            assertEquals("office", request["instanceId"].str())
            assertEquals(finish["profile"], request["profile"])
            assertTrue(laptop.asked(receive).isEmpty() && heard(other).isEmpty())
            assertEquals(text, clipboard.primaryClip!!.getItemAt(0).text.toString())
            touch("Done")
            until("closed") { Nowhere.raised == null }
        }
    }

    @Test fun `cancel closes the helper stream, including when a browser is still signing in`() {
        with(open(font = 2f)) {
            begin()
            touch("Cancel")
            until("cancelled") { Nowhere.raised == null && laptop.followed(other) == 0 }
            laptop.push(other, finish)
            page.turn(30)
            assertTrue(heard(receive).isEmpty())
        }
    }

    @Test fun `account replacement after browser consent blocks an old confirmation`() {
        with(open()) {
            begin()
            finishLogin()
            mac.config = config("New account")
            until("replacement") { says("New account") }
            touch(confirm)
            until("stale") { says(fail) }
            assertTrue(heard(receive).isEmpty())
        }
    }

    @Test fun `a failed attempt cannot leak an error or reuse its stream on retry`() {
        with(open()) {
            mac.answers[connect] = { JsonNull }
            begin()
            laptop.push(other, json("""{"phase":"auth","state":{"phase":"failed","message":"private-example"}}"""))
            until("failure") { says(fail) }
            assertFalse(says("private-example"))
            touch("Try again")
            until("new page") { row(copy) != null }
            assertEquals(2, laptop.asked(other).map { it["attemptId"] }.distinct().size)
            finishLogin()
            mac.answers[receive] = { json("""{"phase":"failed","message":"private-example"}""") }
            touch(confirm)
            until("refusal") { says(fail) }
            assertFalse(says("private-example"))
        }
    }

    @Test fun `read-only computers are never offered for a transfer`() {
        laptop.scopes = laptop.scopes - Scope.ProvidersManage.wire
        with(open()) {
            until("ready") { row("Sign in") != null && heard(subscribe).isNotEmpty() }
            assertNull(row(another))
            assertTrue(heard(connect).isEmpty())
        }
    }

    @Test fun `phone login requests its own callback and validates pasted state before submission`() {
        val start = "provider.auth.start"
        val complete = "provider.auth.complete"
        with(open()) {
            mac.answers[start] = { json("""{"flowId":"f","phase":"starting"}""") }
            mac.answers[complete] = { json("{}") }
            until("ready") { row(another) != null }
            touch("Sign in")
            until("starting") { heard(start).isNotEmpty() }
            assertEquals("client", heard(start).single()["callbackMode"].str())
            mac.push(subscribe, waiting)
            val paste = "Paste the address the browser ended on"
            until("waiting") { field(paste) != null }
            type(paste, "$callback?state=wrong&code=x")
            touch("Continue")
            assertTrue(heard(complete).isEmpty())
            type(paste, "$callback?state=$state&code=ok")
            touch("Continue")
            until("answered") { heard(complete).isNotEmpty() }
            assertEquals("$callback?state=$state&code=ok", heard(complete).single()["callbackUrl"].str())
        }
    }
}
