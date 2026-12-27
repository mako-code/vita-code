package dev.mako.vita.code

import android.content.ClipboardManager
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import dev.mako.vita.code.connect.ConnectSettings
import dev.mako.vita.code.data.ConnectConfig
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.ToastState
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import java.security.MessageDigest
import java.time.Instant
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The T3 Connect page against made-up servers on this computer: an account service, a relay and a computer
 * that wants new devices approved. The real ones are never asked.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class AccountTest {
    private val asked = CopyOnWriteArrayList<String>()
    private var signedIn = false
    private var listFails = false
    private var removable = false
    private var requests = true
    private val key = "MCowBQYDK2VwAyEAGb9ECWmEzf6FQbrBZ9w7lshQhqowtrbLDFw4rXAxZuE="
    private val print = Base64.getUrlEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(Base64.getDecoder().decode(key)))

    private fun MockWebServer.endpoint(id: String, kind: String = "cloudflare_tunnel") = """{"httpBaseUrl":"${url("/$id/")}","wsBaseUrl":"ws://x/","providerKind":"$kind"}"""
    private fun computer(id: String, name: String, version: Int = 2) = """{"environmentId":"$id","label":"$name","platform":{"os":"darwin","arch":"arm64"},"serverVersion":"2.6.2","orchestrationProtocolVersion":$version,"capabilities":{}}"""

    private fun jwt() = "e30." + Base64.getUrlEncoder().withoutPadding().encodeToString("""{"sub":"user_1","exp":${System.currentTimeMillis() / 1000 + 60},"iat":${System.currentTimeMillis() / 1000}}""".toByteArray()) + ".x"

    private fun MockWebServer.answer(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        val body = request.body?.utf8().orEmpty()
        asked += "${request.method} $path"
        fun ok(text: String) = MockResponse(body = text)
        fun no(code: Int, text: String) = MockResponse(code = code, body = text)
        val later = Instant.now().plusSeconds(600)
        val session = """{"id":"sess_1","status":"active","user":{"id":"user_1","first_name":"Sam","last_name":"Example","primary_email_address_id":"idn_1","email_addresses":[{"id":"idn_1","email_address":"sam@example.com"}]}}"""
        return when {
            path.endsWith("/client/sign_ins") -> ok("""{"response":{"id":"sia_1","status":"needs_first_factor","supported_first_factors":[{"strategy":"email_code","email_address_id":"idn_1"}]}}""")
            path.endsWith("/prepare_first_factor") -> ok("""{"response":{"id":"sia_1","status":"needs_first_factor"}}""")
            path.endsWith("/attempt_first_factor") -> if ("code=424242" in body) ok("""{"response":{"id":"sia_1","status":"complete","created_session_id":"sess_1"}}""").also { signedIn = true }
                else no(422, """{"errors":[{"code":"form_code_incorrect","message":"is incorrect","long_message":"Incorrect code"}]}""")
            "/tokens" in path -> ok("""{"jwt":"${jwt()}"}""")
            path.endsWith("/client") -> ok("""{"response":{"object":"client","sessions":[${if (signedIn) session else ""}],"last_active_session_id":${if (signedIn) "\"sess_1\"" else "null"}}}""")
            "/client/sessions/" in path -> ok("""{"response":{"id":"sess_1","status":"ended"}}""").also { signedIn = false }
            path == "/v1/client/dpop-token" -> ok("""{"access_token":"relay","token_type":"DPoP","expires_in":300,"scope":"${request.scope()}"}""")
            path == "/v1/environments" -> if (listFails) no(503, """{"_tag":"RelayInternalError","code":"internal_error","traceId":"trace-list"}""") else ok(
                """{"environments":[{"environmentId":"studio","label":"Studio Mac","endpoint":${endpoint("studio")},"linkedAt":"2026-12-01T10:00:00Z"},{"environmentId":"box","label":"Build box","endpoint":${endpoint("box", "manual")},"linkedAt":"2026-12-02T10:00:00Z"}]}""",
            )
            path == "/v1/environments/studio/status" -> ok("""{"environmentId":"studio","endpoint":${endpoint("studio")},"status":"online","checkedAt":"${Instant.now()}","descriptor":${computer("studio", "Studio Mac")}}""")
            path == "/v1/environments/studio/connect" -> ok("""{"environmentId":"studio","endpoint":${endpoint("studio")},"credential":"boot","expiresAt":"$later"}""")
            path.endsWith("/.well-known/t3/environment") -> ok(computer("studio", "Studio Mac"))
            path.endsWith("/oauth/token") -> no(403, """{"_tag":"EnvironmentConnectApprovalPendingError","code":"connect_approval_pending","traceId":"trace-wait"}""")
            path == "/v1/client/host-requests" -> ok(
                if (!requests) """{"requests":[]}""" else """{"requests":[{"requestId":"hr_aaaaaaaaaaaaaaaa","status":"pending","environmentId":"node","environmentPublicKey":"-----BEGIN PUBLIC KEY-----\n$key\n-----END PUBLIC KEY-----","hostKeyThumbprint":"$print","reported":{"hostName":"render-node-3","platform":"linux","arch":"x64","version":"2.6.2"},"observed":{"country":"DE","city":"Berlin","asOrganization":"Hetzner"},"createdAt":"${Instant.now().minusSeconds(60)}","expiresAt":"$later"}]}""",
            )
            path.endsWith("/approve") -> ok("""{"ok":true}""").also { requests = false }
            path.startsWith("/v1/client/environment-links/") -> if (removable) ok("""{"ok":true}""") else no(500, """{"_tag":"RelayInternalError","code":"internal_error","traceId":"trace-remove"}""")
            else -> no(404, """{"path":"$path"}""")
        }
    }

    private fun RecordedRequest.scope() = java.net.URLDecoder.decode(Regex("scope=([^&]*)").find(body!!.utf8())!!.groupValues[1], "UTF-8")

    @Test
    fun `signing in, the computers on the account, and signing out`() = MockWebServer().use { server ->
        server.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = server.answer(request) }
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        with(Phone()) {
            val own = Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> println("background: $error") }), ConnectConfig(base, "t3-relay", base))
            val sheets = SheetStack()
            val toasts = ToastState()
            activity.setContent {
                val space = Workspace(rememberStage(), rememberStage(), rememberStage(), sheets, toasts)
                CompositionLocalProvider(LocalGraph provides own, LocalNavigator provides space.fromMain) {
                    VitaTheme(true) {
                        Box(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                            SheetHost(sheets) { ConnectSettings({}) }
                            dev.mako.vita.code.ui.ToastHost(toasts, Modifier)
                        }
                    }
                }
            }
            until("the saved list is read") { own.environments.connections.value != null }

            until("the sign-in page") { asked.isEmpty() && words().any { "email" in it.lowercase() } }
            println("sign-in: ${words()}")
            type("sam@example.com")
            tap("Continue")
            until("the code page") { sees("Six-digit code") && sees("sam@example.com") && asked.any { "prepare_first_factor" in it } }
            type("111111")
            until("it is wrong") { sees("That code isn’t right") && asked.any { "attempt_first_factor" in it } }
            println("wrong code: ${words()}")
            assertFalse(signedIn)
            type("424242")
            until("the account page") { sees("Sam Example") && sees("Studio Mac") }
            until("the computer waits to be let in") { sees("Waiting") || own.environments.find("studio")?.link?.value is Link.Retrying }
            val waiting = own.environments.find("studio")!!
            until("with its code") { (waiting.link.value as? Link.Retrying)?.problem?.trouble == LinkTrouble.Approval }
            val code = (waiting.link.value as Link.Retrying).problem.approvalCode!!
            until("which is on screen") { sees(code) }
            println("account: ${words()}")
            assertEquals("one that only shares its activity is listed but not used", null, own.environments.find("box"))
            assertTrue(sees("Build box"))

            // A computer that asks to join.
            until("the request") { sees("render-node-3") && sees("Berlin, DE · Hetzner") }
            tap("Add")
            until("it is approved and gone") { asked.any { it.endsWith("/approve") } && !sees("Berlin, DE · Hetzner") }

            // The list can't be loaded: what is known stays, and the reason has a trace to copy.
            listFails = true
            tap("Check again")
            until("the reason") { sees("Try again") && sees("Copy trace ID") }
            assertTrue(sees("Studio Mac"))
            tap("Copy trace ID")
            assertEquals("trace-list", app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text)
            listFails = false
            tap("Try again")
            until("the list again") { !sees("Try again") }

            // Taking a computer off the account fails with a trace, too, and then works.
            fun takeOff() {
                tap("Studio Mac")
                until("its options") { sees("Take off your account") }
                tap("Take off your account")
                until("the question") { sees("Take Studio Mac off your account?") }
                tap("Take off")
            }
            takeOff()
            until("it failed") { asked.any { it.startsWith("DELETE") } && sees("Copy trace ID") }
            tap("Copy trace ID")
            assertEquals("trace-remove", app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text)
            assertTrue(sees("Studio Mac"))

            // Signing out takes the account's computers along and keeps the words written for them.
            val draft = own.drafts.open(dev.mako.vita.code.data.Drafts.thread("studio", "t"))
            draft.setText("half a thought")
            tap("Sign out")
            until("the question") { words().count { it == "Sign out" } > 1 }
            tap("Sign out")
            until("the sign-in page") { !sees("Sam Example") && own.environments.connections.value!!.isEmpty() }
            assertFalse("the session is ended there, too", signedIn)
            assertEquals("half a thought", own.drafts.open(dev.mako.vita.code.data.Drafts.thread("studio", "t")).string)
            println("signed out: ${words()}\nasked: ${asked.distinct()}")
            end()
        }
    }
}
