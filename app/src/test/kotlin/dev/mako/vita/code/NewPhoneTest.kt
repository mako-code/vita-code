package dev.mako.vita.code

import android.net.Uri
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Everything between a phone that knows no computer and one that has its first, through the screens and over the network. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w448dp-h997dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NewPhoneTest {
    private val spent = AtomicInteger()

    /** A computer that takes the code `GOODCODE` once, as the real one does. */
    private fun StandInMac.takesCode(delayMs: Long = 0) = apply {
        pages["/oauth/token"] = { request ->
            val code = request.body?.utf8().orEmpty()
            if ("GOODCODE" in code && spent.incrementAndGet() == 1) {
                MockResponse.Builder().code(200).headersDelay(delayMs, TimeUnit.MILLISECONDS).body("""{"access_token":"t","token_type":"Bearer","expires_in":3600}""").build()
            } else MockResponse(code = 401, body = """{"_tag":"EnvironmentAuthInvalidError","code":"auth_invalid","reason":"invalid_credential"}""")
        }
    }

    private fun Phone.known() = graph.environments.connections.value.orEmpty()

    /** Follows the link on the computer's screen up to the page that asks once more. */
    private fun Phone.open(mac: StandInMac, code: String = "GOODCODE") {
        follow("vitacode://connections?pairingUrl=${Uri.encode("${mac.url}/pair#token=$code")}")
        until("the page with the address") { sees(mac.url.substringAfter("//")) && hears("Connect") }
    }

    private fun Phone.home() {
        until("the first computer", 15_000) { known().any { it.link.value == Link.Online } }
        until("Home with its bar", 10_000) { on("Home") && "New thread" in spoken() }
        turn(700)
    }

    @Test
    fun `a link leads to Home, and removing the only computer leads back to the start`() = workday().takesCode().use { mac ->
        with(Phone()) {
            turn(800); shot("new-1-start")
            open(mac); turn(500); shot("new-2-link")
            tap("Connect"); home(); shot("new-3-home")
            until("nothing of the pairing is left", 8_000) { !sees("Connect your computer") }
            wait { graph.environments.remove(mac.id) }
            until("the first page again") { sees("Connect your computer") && !sees("New thread") }; turn(900); shot("new-4-removed")
            spent.set(0)
            open(mac); tap("Connect"); home(); shot("new-5-again")
            end()
        }
    }

    @Test @Config(sdk = [33])
    fun `a code that was spent is never lost`() = workday().takesCode(delayMs = 1_500).use { mac ->
        with(Phone()) {
            open(mac)
            tap("Connect", wait = 0)
            until("the code is on its way") { spent.get() == 1 }
            recreate()
            until("the computer is there all the same", 8_000) { known().size == 1 }
            home()
            assertEquals(1, spent.get())
            end()
        }
    }

    @Test @Config(sdk = [34])
    fun `each refusal says what to do`() = workday().takesCode().use { mac ->
        with(Phone()) {
            val wrong = ArrayList<String>()
            fun says(expected: String, name: String, code: String = "GOODCODE") {
                open(mac, code)
                tap("Connect", wait = 0)
                until("an answer to $name") { sees("Try again") || sees("Make a new one") }
                turn(500); shot("refused-$name")
                if (!hears(expected)) wrong += "$name: ${spoken()}"
                assertEquals("only what can help is offered", name != "used", hears("Try again"))
                assertTrue(known().isEmpty())
                back()
                until("nothing is left of it") { !sees(expected) && !sees(mac.url.substringAfter("//")) }
            }
            says("That code has expired or was already used. Make a new one.", "used", "BADCODE")
            val clock = """{"_tag":"EnvironmentAuthInvalidError","code":"auth_invalid","reason":"invalid_credential","dpopFailureReason":"time_window"}"""
            mac.pages["/oauth/token"] = { MockResponse(code = 401, body = clock) }
            says("This phone’s clock is off. Turn on automatic date and time.", "clock")
            val card = "/.well-known/t3/environment"
            mac.pages[card] = { MockResponse(code = 404, body = "<html>Not found</html>") }
            says("T3 Code doesn’t answer at this address.", "stranger")
            mac.pages[card] = { MockResponse.Builder().code(302).setHeader("Location", "http://127.0.0.1:9/login").build() }
            says("T3 Code doesn’t answer at this address.", "redirected")
            mac.pages[card] = { MockResponse(body = "<html>Sign in to this Wi-Fi</html>") }
            says("T3 Code doesn’t answer at this address.", "wifi-page")
            mac.pages[card] = { MockResponse(code = 403, body = "<html>Forbidden</html>") }
            says("T3 Code doesn’t answer at this address.", "proxy")
            assertTrue(wrong.joinToString("\n"), wrong.isEmpty())
            end()
        }
    }

    @Test @Config(sdk = [35], qualifiers = "w448dp-h2400dp-hdpi")
    fun `a computer that is removed leaves with its page`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            follow("vitacode://settings/environments")
            turn(600); shot("remove-1-list")
            tap(StandInMac.Label)
            until("its page") { hears("Remove from this phone") || sees("Use this computer") }
            turn(900); shot("remove-2-page")
            tap("Remove from this phone", wait = 500); shot("remove-3-ask")
            tap("Remove", wait = 0)
            val seen = LinkedHashSet<String>()
            repeat(90) { turn(1); words().filterTo(seen) { "No longer here" in it || "removed from this phone" in it || "is connected" in it || "out of reach" in it } }
            shot("remove-4-after")
            assertTrue("$seen", seen.isEmpty())
            until("it is gone") { known().isEmpty() }
            end()
        }
    }
}
