package dev.mako.vita.code.data

import android.app.Application
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
    /** One wait of the connection between two attempts. It lasts until the test lets its time pass, or something wakes the connection. */
    private class Pause(val ms: Long) { val over = CompletableDeferred<Unit>() }

    /**
     * Time that passes only when the test says so. The connection stands still in every [Pause], after it has said how things are,
     * so what it says there is final and not a matter of who was faster. Requests and sockets are real and take the time they take.
     */
    private class HeldTime : LineTime {
        // The connection reads zero as never.
        private val now = AtomicLong(1_000_000_000)
        private val pauses = Channel<Pause>(Channel.UNLIMITED)
        val ms get() = now.get() / 1_000_000

        override fun nanos() = now.get()

        override suspend fun pause(ms: Long, wakes: ReceiveChannel<Unit>): Boolean {
            val pause = Pause(ms)
            pauses.trySend(pause)
            return select {
                pause.over.onAwait { true }
                wakes.onReceive { false }
            }
        }

        suspend fun next(): Pause = pauses.receive()
        fun nextOrNull(): Pause? = pauses.tryReceive().getOrNull()

        fun pass(pause: Pause) {
            assertTrue("This one waits for a hand", pause.ms != Long.MAX_VALUE)
            now.addAndGet(pause.ms * 1_000_000)
            pause.over.complete(Unit)
        }
    }

    private var time = HeldTime()

    private fun run(work: suspend Roads.() -> Unit) = runBlocking {
        time = HeldTime()
        Roads().use { it.lan.open(); it.work() }
    }

    /** Waits for something real, such as an answer over the network. The limit is only there to end a test that failed. */
    private suspend fun <T> within(what: String, work: suspend () -> T): T = try {
        withTimeout(15_000) { work() }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("Never happened: $what")
    }

    private suspend fun until(what: String, ready: () -> Boolean) = within(what) { while (!ready()) delay(5) }

    private suspend fun nextPause(what: String) = within(what) { time.next() }

    /** Lets one wait after the other pass until [ready], and answers with the one the connection stands in then. */
    private suspend fun pauseWhen(what: String, ready: () -> Boolean): Pause = within(what) {
        var pause = time.next()
        while (!ready()) { time.pass(pause); pause = time.next() }
        pause
    }

    /** Online with nothing but time passing. A slow machine may need another attempt. */
    private suspend fun EnvironmentConnection.comesOnline(what: String) = until(what) {
        time.nextOrNull()?.let(time::pass)
        link.value == Link.Online
    }

    private suspend fun Roads.connected(online: () -> Boolean = { true }): Pair<EnvironmentConnection, CopyOnWriteArrayList<Link>> {
        val phone = phone(overLan, online = online).also { it.lineTime = time }
        phone.start()
        phone.comesOnline("online")
        val seen = CopyOnWriteArrayList<Link>()
        scope.launch { phone.link.collect { seen += it } }
        return phone to seen
    }

    private val EnvironmentConnection.blocked get() = (link.value as? Link.Blocked)?.problem
    private val EnvironmentConnection.retrying get() = (link.value as? Link.Retrying)?.problem

    @Test
    fun `a short gap is never called out of reach, a long one is`() {
        shortGaps()
        longGap()
    }

    private fun shortGaps() = run {
        val (phone, seen) = connected()
        repeat(3) {
            mac.away = true
            var pause = nextPause("the loss is noticed")
            assertEquals(Link.Connecting, phone.link.value)
            // Whatever is tried in the first 700 ms finds nobody.
            var left = 700L
            while (pause.ms <= left) {
                left -= pause.ms
                time.pass(pause)
                pause = nextPause("nobody was there")
                assertEquals(Link.Connecting, phone.link.value)
            }
            mac.away = false
            time.pass(pause)
            phone.comesOnline("back again")
        }
        assertTrue("$seen", seen.none { it is Link.Retrying || it is Link.Blocked })
    }

    private fun longGap() = run {
        val (phone, _) = connected()
        val lost = time.ms
        mac.away = true
        val pause = pauseWhen("it says so in the end") {
            // Not before four seconds, and at the first attempt after them.
            assertEquals("after ${time.ms - lost} ms", time.ms - lost >= 4_000, phone.link.value is Link.Retrying)
            phone.retrying != null
        }
        assertEquals("Studio Mac isn’t answering.", phone.retrying!!.message)
        assertTrue("while somebody looks it tries again soon, not in ${pause.ms} ms", pause.ms <= 15_000)
        mac.away = false
        time.pass(pause)
        phone.comesOnline("and finds back by itself")
    }

    @Test
    fun `the sign-in page of a hotel is no refusal of this phone`() = run {
        val (phone, seen) = connected()
        mac.pages[Card] = { MockResponse(code = 403, body = "<html>Sign in to the Wi-Fi</html>") }
        mac.away = true; mac.away = false
        val pause = pauseWhen("out of reach") { phone.link.value is Link.Retrying || phone.link.value is Link.Blocked }
        assertEquals("$seen", LinkTrouble.Network, phone.retrying?.trouble)
        mac.pages.remove(Card)
        time.pass(pause)
        phone.comesOnline("back without a hand")
    }

    @Test
    fun `a session that was revoked at the computer says so and is not tried again and again`() = run {
        val (phone, _) = connected()
        val asked = AtomicInteger()
        mac.pages["/ws"] = { asked.incrementAndGet(); MockResponse(code = 401, body = """{"_tag":"EnvironmentAuthInvalidError","credentialFailureReason":"session_revoked"}""") }
        mac.away = true; mac.away = false
        val pause = pauseWhen("told") { phone.blocked != null }
        assertEquals(LinkTrouble.Refused, phone.blocked!!.trouble)
        assertEquals("no time is long enough for another attempt", Long.MAX_VALUE, pause.ms)
        assertEquals(1, asked.get())
    }

    @Test
    fun `an update at the computer is noticed without a touch, and nothing flickers until then`() = run {
        val (phone, _) = connected()
        val now = mac.descriptor
        mac.descriptor = dev.mako.vita.code.testing.json(now.toString().replace("\"orchestrationProtocolVersion\":${dev.mako.vita.protocol.OrchestrationProtocolVersion}", "\"orchestrationProtocolVersion\":1"))
        mac.away = true; mac.away = false
        var pause = pauseWhen("outdated") { phone.blocked?.trouble == LinkTrouble.MachineOutdated }
        val told = phone.link.value
        // What the phone says in the middle of each look, while the computer is being asked.
        val during = CopyOnWriteArrayList<Link>()
        mac.pages[Card] = { during += phone.link.value; MockResponse(body = mac.descriptor.toString()) }
        repeat(3) { look ->
            assertEquals(60_000L, pause.ms)
            time.pass(pause)
            pause = nextPause("looked again")
            assertSame(told, phone.link.value)
            assertEquals(look + 1, during.size)
        }
        during.forEach { assertSame(told, it) }
        mac.descriptor = now
        time.pass(pause)
        phone.comesOnline("connected after the update")
    }

    @Test
    fun `an attempt that hangs since before the phone slept begins anew once it is roused`() = run {
        tail.open()
        tail.deaf = true
        val boot = AtomicLong()
        val phone = phone(overTail).also { it.lineTime = time; it.sinceBoot = boot::get }
        phone.start()
        until("the attempt is under way") { tail.swallowed.get() > 0 }
        boot.addAndGet(1_800)
        // The network is back. What was asked before gets no answer for all that.
        tail.deaf = false
        phone.rouse()
        until("connected") { phone.link.value == Link.Online }
        assertNull("at once and not when the old attempt has run out", time.nextOrNull())
    }

    @Test
    fun `an attempt that has only just begun goes on, however often it is roused`() = run {
        tail.open()
        val asked = AtomicInteger()
        val answer = CountDownLatch(1)
        mac.pages[Card] = { asked.incrementAndGet(); answer.await(15, TimeUnit.SECONDS); MockResponse(body = mac.descriptor.toString()) }
        val boot = AtomicLong()
        // Read once when the attempt begins, and once for every rouse that is weighed.
        val read = AtomicInteger()
        val phone = phone(overTail).also { it.lineTime = time; it.sinceBoot = { boot.get().also { read.incrementAndGet() } } }
        try {
            phone.start()
            until("asked") { asked.get() == 1 }
            repeat(5) { before ->
                boot.addAndGet(100)
                phone.rouse()
                until("the rouse is weighed") { read.get() == before + 2 }
            }
        } finally {
            answer.countDown()
        }
        until("connected") { phone.link.value == Link.Online }
        assertEquals(1, asked.get())
    }

    @Test
    fun `with no network and nobody looking nothing is tried until there is one`() = run {
        val network = AtomicBoolean(true)
        val (phone, _) = connected(network::get)
        // The last request of a new connection is through, so that all that comes later is an attempt.
        until("permissions") { phone.scopes.value != null }
        phone.alertness = Alertness.Listening
        network.set(false)
        lan.disconnect()
        val pause = nextPause("lost")
        assertTrue("${phone.link.value}", phone.link.value is Link.Retrying)
        assertEquals("no time is long enough for another attempt", Long.MAX_VALUE, pause.ms)
        until("the way is empty") { lan.carrying.get() == 0 }
        lan.forget(); lan.open()
        assertEquals("", lan.text)
        network.set(true)
        phone.wake()
        until("back") { phone.link.value == Link.Online }
        assertNull("at once, with the first attempt", time.nextOrNull())
    }
}
