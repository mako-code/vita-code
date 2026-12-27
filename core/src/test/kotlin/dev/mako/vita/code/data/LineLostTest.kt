package dev.mako.vita.code.data

import android.app.Application
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val Card = "/.well-known/t3/environment"

/** What the app says, and how often it tries, while a computer is away and when it comes back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LineLostTest {
    private fun run(work: suspend Roads.() -> Unit) = runBlocking { Roads().use { it.lan.open(); it.work() } }

    private suspend fun until(what: String, ms: Long = 15_000, ready: () -> Boolean) = try {
        withTimeout(ms) { while (!ready()) delay(5) }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("Never happened: $what")
    }

    private suspend fun Roads.connected(online: () -> Boolean = { true }): Pair<EnvironmentConnection, CopyOnWriteArrayList<Link>> {
        val phone = phone(overLan, online = online)
        phone.start()
        until("online") { phone.link.value == Link.Online }
        val seen = CopyOnWriteArrayList<Link>()
        scope.launch { phone.link.collect { seen += it } }
        return phone to seen
    }

    private val EnvironmentConnection.blocked get() = (link.value as? Link.Blocked)?.problem
    private val EnvironmentConnection.retrying get() = (link.value as? Link.Retrying)?.problem

    @Test
    fun `a short gap is never called out of reach, a long one is`() = run {
        val (phone, seen) = connected()
        repeat(3) {
            mac.away = true; delay(700); mac.away = false
            until("back again") { phone.link.value == Link.Online }
        }
        assertTrue("$seen", seen.none { it is Link.Retrying || it is Link.Blocked })
        mac.away = true
        until("it says so in the end") { phone.retrying != null }
        assertEquals("Studio Mac isn’t answering.", phone.retrying!!.message)
        mac.away = false
        until("and finds back by itself, while somebody looks", 20_000) { phone.link.value == Link.Online }
    }

    @Test
    fun `the sign-in page of a hotel is no refusal of this phone`() = run {
        val (phone, seen) = connected()
        mac.pages[Card] = { MockResponse(code = 403, body = "<html>Sign in to the Wi-Fi</html>") }
        mac.away = true; mac.away = false
        until("out of reach") { phone.link.value is Link.Retrying || phone.link.value is Link.Blocked }
        assertEquals("$seen", LinkTrouble.Network, phone.retrying?.trouble)
        mac.pages.remove(Card)
        until("back without a hand") { phone.link.value == Link.Online }
    }

    @Test
    fun `a session that was revoked at the computer says so and is not tried again and again`() = run {
        val (phone, _) = connected()
        val asked = AtomicInteger()
        mac.pages["/ws"] = { asked.incrementAndGet(); MockResponse(code = 401, body = """{"_tag":"EnvironmentAuthInvalidError","credentialFailureReason":"session_revoked"}""") }
        mac.away = true; mac.away = false
        until("told") { phone.blocked != null }
        assertEquals(LinkTrouble.Refused, phone.blocked!!.trouble)
        delay(1_500)
        assertEquals(1, asked.get())
    }

    @Test
    fun `an update at the computer is noticed without a touch, and nothing flickers until then`() = run {
        val (phone, seen) = connected()
        phone.recheckMs = 400
        val now = mac.descriptor
        mac.descriptor = dev.mako.vita.code.testing.json(now.toString().replace("\"orchestrationProtocolVersion\":${dev.mako.vita.protocol.OrchestrationProtocolVersion}", "\"orchestrationProtocolVersion\":1"))
        mac.away = true; mac.away = false
        until("outdated") { phone.blocked?.trouble == LinkTrouble.MachineOutdated }
        seen.clear()
        delay(1_500)
        assertTrue("$seen", seen.isEmpty())
        mac.descriptor = now
        until("connected after the update") { phone.link.value == Link.Online }
    }

    @Test
    fun `an attempt that hangs since before the phone slept begins anew once it is roused`() = run {
        tail.open()
        tail.deaf = true
        val phone = phone(overTail).also { it.sinceBoot = { System.nanoTime() / 1_000_000 } }
        phone.start()
        delay(1_800)
        // The network is back. What was asked before gets no answer for all that.
        tail.deaf = false
        phone.rouse()
        until("connected at once and not when the old attempt has run out", 2_500) { phone.link.value == Link.Online }
    }

    @Test
    fun `an attempt that has only just begun goes on, however often it is roused`() = run {
        tail.open()
        val asked = AtomicInteger()
        mac.pages[Card] = { asked.incrementAndGet(); Thread.sleep(700); MockResponse(body = mac.descriptor.toString()) }
        val phone = phone(overTail).also { it.sinceBoot = { System.nanoTime() / 1_000_000 } }
        phone.start()
        repeat(5) { delay(100); phone.rouse() }
        until("connected") { phone.link.value == Link.Online }
        assertEquals(1, asked.get())
    }

    @Test
    fun `with no network and nobody looking nothing is tried until there is one`() = run {
        var network = true
        val (phone, _) = connected { network }
        phone.alertness = Alertness.Listening
        network = false
        lan.disconnect()
        until("lost") { phone.link.value is Link.Retrying }
        delay(300)
        lan.forget(); lan.open()
        delay(1_500)
        assertEquals("", lan.text)
        network = true
        phone.wake()
        until("back at once", 3_000) { phone.link.value == Link.Online }
    }
}
