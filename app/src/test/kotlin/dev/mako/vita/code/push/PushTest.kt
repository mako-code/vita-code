package dev.mako.vita.code.push

import android.app.AlarmManager
import android.app.NotificationManager
import android.os.SystemClock
import dev.mako.vita.code.Phone
import dev.mako.vita.code.withTestPhone
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.PushDelivery
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.join
import dev.mako.vita.code.data.Link
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import okhttp3.HttpUrl.Companion.toHttpUrl
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.str
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Plays Firebase as far as the phone talks to it. */
class StandInMessenger(override val here: Boolean = true) : Messenger {
    val asked = CopyOnWriteArrayList<String>()

    /** The same with the project it was about. */
    val projects = CopyOnWriteArrayList<String>()
    @Volatile var reachable = true
    override val failures = MutableStateFlow(false)
    override var registrationFailed: Boolean
        get() = failures.value
        set(value) { failures.value = value }
    @Volatile override var needsRestart = false

    /** Names it gave in other projects than the one that is open now. */
    val foreign = CopyOnWriteArrayList<String>()
    @Volatile var cleared = 0
    override fun clearOld() { cleared++ }
    override fun register(project: FirebaseProject) { asked += "register"; projects += "register ${project.project}" }
    override suspend fun isCalled(name: String, project: FirebaseProject): Boolean = name !in foreign
    override suspend fun forget(project: FirebaseProject): Boolean { if (reachable) { asked += "forget"; projects += "forget ${project.project}" }; return reachable }
}

/** A relay with invented values, which opens the addresses of `relay/test/address.json`. */
internal fun relayAt(address: String = "https://relay.example", project: String = "stand-in", key: String = json(File("../relay/test/address.json").readText())["publicKey"].str()!!) =
    PushRelay(address, key = key, firebase = FirebaseProject(project, "123456789012", "1:123456789012:android:0a1b2c3d4e5f60718293a4", "AIza" + "a".repeat(35)))

/** The phone has [relay] from an earlier start, unless it has kept something newer. */
internal fun Phone.entered(relay: PushRelay) {
    if (!graph.vault.exists("push")) graph.vault.write("push", PushBook.serializer(), PushBook(relay = relay))
}

/** The phone's side of pushes against a computer that hands out events as T3 Code does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushTest {
    private val relay = relayAt()
    private val firebase = StandInMessenger()
    @Volatile private var now = System.currentTimeMillis()
    @Volatile private var looksAsked = 0

    private fun Phone.push(relay: PushRelay? = this@PushTest.relay, messenger: Messenger = firebase, lookMs: Long = 1_500, tendMs: Long = 9_000, scope: CoroutineScope = app.scope): Push {
        relay?.let { entered(it) }
        return Push(app, graph, scope, messenger, { address, password -> RelayAnswer.Good(relayAt(address).copy(password = password)) }, { now }, lookMs = lookMs, tendMs = tendMs, tryLater = { }) { looksAsked++ }.also { it.start() }
    }

    /** For a computer that is known to be gone, so that a look only runs out. One that still seems connected needs the longer time. */
    private val AwayLookMs = 300L

    private fun Phone.turnOn(push: Push) {
        graph.prefs[AlertPrefs.alerts] = true
        graph.prefs[AlertPrefs.push] = true
        until("Firebase is asked") { "register" in firebase.asked }
        push.registered("this-phone-at-firebase")
    }

    /** What anybody may ask a computer, to know who answers. */
    private val descriptor = "/.well-known/t3/environment"

    private fun Phone.reaches(push: Push) = wait { push.pushed.first() }

    @Test
    fun `a failed registration retries on a later visit without a loop or a second registration in flight`() = withTestPhone {
        firebase.needsRestart = true
        val push = push()
        graph.prefs[AlertPrefs.alerts] = true
        graph.prefs[AlertPrefs.push] = true
        until("first attempt") { "register" in firebase.asked }
        until("the reason for the delay is shown") { wait { push.delivery.first() } == PushDelivery.Restart }
        assertFalse(reaches(push))
        firebase.registrationFailed = true
        wait { push.tend() }
        assertEquals(listOf("register"), firebase.asked.toList())
        firebase.needsRestart = false
        now += 60_000
        wait { push.tend(); push.tend() }
        assertEquals(listOf("register", "register"), firebase.asked.toList())
        assertEquals("a refusal differs from a registration in progress", PushDelivery.Failed, wait { push.delivery.first() })
        firebase.registrationFailed = false
        assertEquals(PushDelivery.NoComputer, wait { push.delivery.first() })
        now += RenewEveryMs
        wait { push.tend() }
        assertEquals("leave a pending or successful attempt alone", 2, firebase.asked.size)
    }

    @Test
    fun `turned on, the computer is asked for its news and signs in a client that may only read`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turn(300)
            assertEquals("nobody hears of it before", 0, firebase.asked.size + events.clients.size)
            turnOn(push)
            until("it tells") { events.leases.size == 3 }
            assertEquals(1, events.clients.size)
            assertTrue(events.clients.single().endsWith("· Push"))
            until("and the phone may sleep") { reaches(push) }
            assertEquals("what wakes the phone goes to one address", events.told("thread.needs_input"), events.told("thread.run_settled"))
            assertNotEquals("and what can wait to another", events.told("thread.needs_input"), events.told("thread.input_resolved"))
            assertTrue(events.leases.all { it.url.startsWith("https://relay.example/v1/") && "firebase" !in it.url })
            assertEquals("what the helpers of an agent do would be pushes about nothing", emptyList<String>(), events.withHelpers.toList())
            val alarm = shadowOf(app.getSystemService(AlarmManager::class.java)).scheduledAlarms.single { it.operation != null && shadowOf(it.operation).savedIntent.component?.className == RenewReceiver::class.java.name }
            assertTrue(alarm.triggerAtMs - SystemClock.elapsedRealtime() in 1..RenewEveryMs)
            assertTrue(alarm.isAllowWhileIdle)
            end()
        }
    }

    @Test
    fun `renewing goes on with the same address, and a promise that ran out counts for nothing`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            val first = events.leases.map { it.url }
            wait { push.tend() }
            assertEquals("just asked", 3, events.wishes.size)
            assertEquals(PushDelivery.Ready, wait { push.delivery.first() })
            now += RenewEveryMs
            wait { push.tend() }
            assertEquals(6, events.wishes.size)
            assertEquals(first, events.leases.map { it.url })
            assertEquals("still the one sign-in", 1, events.clients.size)
            assertNull("nothing was missed", push.newsSince(mac.id))
            mac.away = true
            now += LeaseMs
            wait { push.tend() }
            assertFalse("nobody promised anything for now", push.book.value.reaching(now).contains(mac.id))
            assertEquals(PushDelivery.Away, wait { push.delivery.first() })
            end()
        }
    }

    @Test
    fun `a computer that started again is asked anew, and the phone looks what it missed`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            val asked = now
            events.restart()
            now += RenewEveryMs
            wait { push.tend() }
            assertEquals(3, events.leases.size)
            assertEquals("everything since it was asked before", asked, push.newsSince(mac.id))
            assertEquals(1, looksAsked)
            end()
        }
    }

    @Test
    fun `after a cut on the way to the relay the phone looks what it missed`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            val asked = now
            events.restart()
            events.relayAnswers = false
            now += RenewEveryMs
            wait { push.tend() }
            until("nobody relies on it") { !reaches(push) }
            events.relayAnswers = true
            now += RenewEveryMs
            wait { push.tend() }
            until("it tells again") { reaches(push) }
            assertEquals(asked, push.newsSince(mac.id))
            end()
        }
    }

    @Test
    fun `a laptop that is closed does not keep the phone awake for the others`() = StandInMac().use { mac ->
        StandInMac(id = "laptop", label = "Laptop").use { laptop ->
            StandInEvents(mac)
            StandInEvents(laptop)
            with(Phone()) {
                joinPrivately(mac)
                joinPrivately(laptop)
                val push = push()
                turnOn(push)
                until("both tell") { push.book.value.reaching(now).size == 2 }
                laptop.away = true
                now += RenewEveryMs
                wait { push.tend() }
                now += RenewEveryMs + 1
                wait { push.tend() }
                assertEquals("its promise ran out", setOf(mac.id), push.book.value.reaching(now))
                until("the phone may sleep all the same") { reaches(push) }
                assertEquals(PushDelivery.Away, wait { push.delivery.first() })
                mac.away = true
                now += LeaseMs
                wait { push.tend() }
                until("but not when nobody is left to wake it") { !reaches(push) }
                end()
            }
        }
    }

    @Test
    fun `one that does not even answer keeps the phone awake no more than one that says it is closed`() = StandInMac().use { mac ->
        StandInMac(id = "laptop", label = "Laptop").use { laptop ->
            StandInEvents(mac)
            StandInEvents(laptop)
            with(Phone()) {
                joinPrivately(mac)
                val host = joinPrivately(laptop)
                val push = push(tendMs = 1_500)
                turnOn(push)
                until("both tell") { push.book.value.reaching(now).size == 2 }
                laptop.pages[descriptor] = { MockResponse.Builder().headersDelay(1, TimeUnit.MINUTES).build() }
                laptop.away = true
                laptop.away = false
                until("the line is gone") { !host.shell.value.live }
                now += RenewEveryMs
                wait { push.tend() }
                now += RenewEveryMs + 1
                wait { push.tend() }
                assertEquals("its promise ran out", setOf(mac.id), push.book.value.reaching(now))
                until("the phone may sleep all the same") { reaches(push) }
                end()
            }
        }
    }

    @Test
    fun `one that was away is asked as soon as it is connected again, and not only with the next alarm`() = StandInMac().use { mac ->
        StandInMac(id = "laptop", label = "Laptop").use { laptop ->
            StandInEvents(mac)
            StandInEvents(laptop)
            with(Phone()) {
                joinPrivately(mac)
                val host = joinPrivately(laptop)
                val push = push()
                turnOn(push)
                until("both tell") { push.book.value.reaching(now).size == 2 }
                laptop.away = true
                until("the line is gone") { !host.shell.value.live }
                now += RenewEveryMs
                wait { push.tend() }
                now += RenewEveryMs + 1
                wait { push.tend() }
                until("the phone may sleep without it") { reaches(push) }
                laptop.away = false
                host.wake()
                until("it is there again") { host.shell.value.live }
                until("it tells by itself again") { push.book.value.reaching(now).size == 2 }
                end()
            }
        }
    }

    @Test
    fun `the private route can recover between the two checks of a captive portal`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        withTestPhone {
            // Keep the socket out of the way. Only the first descriptor request sees the portal.
            joinPrivately(mac).stop()
            mac.pages[descriptor] = {
                mac.pages.remove(descriptor)
                MockResponse.Builder().code(200).setHeader("Content-Type", "text/html").body("<html>Sign in</html>").build()
            }
            val push = push()
            turnOn(push)
            until("the portal answered once") { descriptor !in mac.pages.keys }
            wait { push.tend() }
            assertNull("the private route must remain eligible for retry", push.book.value.computers[mac.id]?.trouble)
            until("notifications resume") { reaches(push) }
            assertEquals(1, events.clients.size)
        }
    }

    @Test
    fun `a web page at the address of a computer is no answer, and ends nothing`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            val host = joinPrivately(mac)
            mac.pages[descriptor] = { MockResponse.Builder().code(200).setHeader("Content-Type", "text/html").body("<html><body>Sign in to this network</body></html>").build() }
            mac.away = true
            mac.away = false
            until("the line is gone") { !host.shell.value.live }
            val push = push()
            turnOn(push)
            until("it knows the phone") { push.book.value.installation != null }
            wait { push.tend() }
            assertEquals("nothing was signed in there", 0, events.clients.size)
            assertFalse(reaches(push))
            mac.pages.remove(descriptor)
            wait { push.tend() }
            until("it tells once it is there again") { reaches(push) }
            end()
        }
    }

    @Test
    fun `turned off, the computer and Firebase forget the phone`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            graph.prefs[AlertPrefs.push] = false
            until("all is taken back") { events.leases.isEmpty() && events.tokens.isEmpty() }
            until("also at Firebase") { firebase.asked.last() == "forget" }
            until("and nothing is kept") { push.book.value.idle }
            assertFalse(reaches(push))
            end()
        }
    }

    @Test
    fun `a computer that was away when pushes were turned off is told later`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        withTestPhone {
            joinPrivately(mac)
            val first = SupervisorJob(app.scope.coroutineContext[Job])
            val push = push(scope = app.scope + first)
            turnOn(push)
            until("it tells") { reaches(push) }
            mac.away = true
            graph.prefs[AlertPrefs.push] = false
            until("Firebase forgets at once") { firebase.asked.last() == "forget" }
            // The messenger callback runs before Push writes the result. Restart only after
            // the vault contains that result and the first process has stopped its requests.
            until("only the offline computer is left to notify") {
                val saved = graph.vault.read("push", PushBook.serializer())
                saved != null && saved.named == null && !saved.leaving && saved.computers.isNotEmpty()
            }
            wait { first.cancelAndJoin() }
            assertEquals(1, events.tokens.size)
            mac.away = false
            // The next start of the app.
            push()
            until("the sign-in ends") { events.tokens.isEmpty() }
            assertEquals("Firebase is not asked again", listOf("register", "forget"), firebase.asked.toList())
        }
    }

    @Test
    fun `who takes the sign-in back at the computer is not overruled`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            events.end("token-1")
            now += RenewEveryMs
            repeat(3) { wait { push.tend() }; now += 24 * LeaseMs }
            assertEquals("no second sign-in", 1, events.clients.size)
            assertFalse(reaches(push))
            until("the settings say so") { PushOffer.of(graph).without.value == listOf(StandInMac.Label) }
            // Off and on again is a wish of the user's.
            graph.prefs[AlertPrefs.push] = false
            until("off") { push.book.value.idle }
            graph.prefs[AlertPrefs.push] = true
            push.registered("this-phone-at-firebase")
            until("asked anew") { events.clients.size == 2 && reaches(push) }
            end()
        }
    }

    @Test
    fun `the sign-in is renewed before its month is over`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            now += 28L * 24 * LeaseMs
            wait { push.tend() }
            assertEquals(setOf("token-2"), events.tokens.keys.toSet())
            assertEquals(3, events.leases.size)
            assertTrue(events.leases.all { it.token == "token-2" })
            end()
        }
    }

    @Test
    fun `one that cannot is named, and the phone stays connected as before`() {
        // One phone for all of them. Each leaves its computer behind for the next.
        with(Phone()) {
            try {
                for ((name, breaks) in mapOf<String, (StandInEvents) -> Unit>("too old" to { it.knowsEvents = false }, "not allowed" to { it.mayApprove = false }, "no way to the relay" to { it.relayAnswers = false })) {
                    StandInMac().use { mac ->
                        val events = StandInEvents(mac).also(breaks)
                        graph.environments.connections.value.orEmpty().forEach { old -> wait { graph.environments.remove(old.id) } }
                        joinPrivately(mac)
                        firebase.asked.clear()
                        graph.prefs[AlertPrefs.push] = false
                        val push = push()
                        turnOn(push)
                        until("$name is said") { PushOffer.of(graph).without.value == listOf(StandInMac.Label) }
                        assertEquals("$name is nothing that T3 Connect or Tailscale would help", emptyList<String>(), PushOffer.of(graph).open.value)
                        assertFalse(name, reaches(push))
                        assertEquals(name, 0, events.leases.size)
                        graph.prefs[AlertPrefs.push] = false
                        until("$name off") { push.book.value.idle }
                    }
                }
            } finally {
                end()
            }
        }
    }

    @Test
    fun `what the user wants to hear of decides what may wake the phone`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            val urgent = events.told("thread.needs_input")
            graph.prefs[AlertPrefs.onlyWhenNeeded] = true
            until("a finished turn can wait") { events.told("thread.run_settled").let { it != null && it != urgent } }
            assertEquals(urgent, events.told("thread.needs_input"))
            graph.prefs[AlertPrefs.whenNeeded] = false
            until("requests are not asked for") { events.told("thread.needs_input") == null }
            assertEquals("nothing is told twice", 2, events.leases.size)
            assertEquals("and nothing was missed that would need a look", 0, looksAsked)
            end()
        }
    }

    @Test
    fun `without a relay there is no switch and nobody is asked`() = unavailable(null, firebase)

    @Test
    fun `without Google there is no switch and nobody is asked`() = unavailable(relay, StandInMessenger(here = false))

    // Each case needs its own vault. Constructing the second push service writes
    // the relay before the first service has necessarily read its configuration.
    private fun unavailable(config: PushRelay?, messenger: StandInMessenger) = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            try {
                joinPrivately(mac)
                graph.prefs[AlertPrefs.alerts] = true
                graph.prefs[AlertPrefs.push] = true
                val service = push(config, messenger)
                val offer = PushOffer.of(graph)
                until("push configuration loaded") { offer.desk.value === service }
                assertFalse(offer.available.value)
                assertFalse(reaches(service))
                assertEquals(0, messenger.asked.size + events.clients.size)
            } finally {
                end()
            }
        }
    }

    @Test
    fun `news of a computer out of reach is told once, without a word of what it is`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            val shade = app.getSystemService(NotificationManager::class.java)
            fun notice() = shade.activeNotifications.singleOrNull { it.tag == mac.id }?.notification
            val host = joinPrivately(mac)
            val push = push(lookMs = AwayLookMs)
            turnOn(push)
            until("it tells") { reaches(push) }
            wait { push.heard("a word nobody gave out", now) }
            assertNull(push.newsSince(mac.id))
            wait { push.heard(push.book.value.computers.getValue(mac.id).word, now) }
            assertNotNull(push.newsSince(mac.id))
            mac.away = true
            until("the line is gone") { !host.shell.value.live }
            wait { push.look {} }
            assertEquals("News from ${StandInMac.Label}", notice()!!.extras.getCharSequence("android.title").toString())
            shade.cancelAll()
            wait { push.look {} }
            assertNull("only once", notice())
            wait { push.heard(push.book.value.computers.getValue(mac.id).word, now) }
            now += 2 * 60_000
            wait { push.look {} }
            assertNull("also when it goes on calling", notice())
            assertNotNull("and it is still owed", push.newsSince(mac.id))
            push.told(mac.id, push.newsSince(mac.id), found = true)
            until("read at last") { push.newsSince(mac.id) == null }
            end()
        }
    }

    @Test
    fun `news of a computer out of reach makes no sound during quiet hours`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            val shade = app.getSystemService(NotificationManager::class.java)
            val host = joinPrivately(mac)
            val push = push(lookMs = AwayLookMs)
            turnOn(push)
            until("it tells") { reaches(push) }
            mac.away = true
            until("the line is gone") { !host.shell.value.live }
            fun silent(): Boolean {
                shade.cancelAll()
                PushNotice(app).show(mac.id, "x", null, silent = false)
                val loud = shade.activeNotifications.single { it.tag == mac.id }.notification.groupAlertBehavior
                shade.cancelAll()
                wait { push.heard(push.book.value.computers.getValue(mac.id).word, now) }
                wait { push.look {} }
                val notice = shade.activeNotifications.single { it.tag == mac.id }.notification
                assertEquals("News from ${StandInMac.Label}", notice.extras.getCharSequence("android.title").toString())
                return notice.groupAlertBehavior != loud
            }
            // The same time twice is the whole day.
            graph.prefs[AlertPrefs.quietFrom] = 0
            graph.prefs[AlertPrefs.quietUntil] = 0
            graph.prefs[AlertPrefs.quiet] = true
            assertTrue(silent())
            // What was read is news again the next time.
            push.told(mac.id, push.newsSince(mac.id), found = true)
            until("read") { push.newsSince(mac.id) == null }
            now += 10 * 60_000
            graph.prefs[AlertPrefs.quiet] = false
            assertFalse(silent())
            end()
        }
    }

    private fun Phone.names() = PushOffer.of(graph).without.value

    @Test
    fun `the sign-in for events is never asked for where others can read along`() {
        // One phone for all of them. Each leaves its computer behind for the next.
        with(Phone()) {
            try {
                for (way in listOf("at home", "in the tailnet with the VPN off")) StandInMac().use { mac ->
                    val events = StandInEvents(mac)
                    graph.environments.connections.value.orEmpty().forEach { old -> wait { graph.environments.remove(old.id) } }
                    vpn(way == "at home")
                    join(mac, at = if (way == "at home") mac.atHome else mac.inTailnet)
                    val push = push()
                    turnOn(push)
                    until("$way, the settings say so, and what helps") { names() == listOf(StandInMac.Label) && PushOffer.of(graph).open.value == names() }
                    assertEquals(way, emptySet<String>(), events.calledAt.toSet())
                    assertFalse("it stays connected as before", reaches(push))
                    graph.prefs[AlertPrefs.push] = false
                    until("off") { push.book.value.idle }
                    firebase.asked.clear()
                }
            } finally {
                end()
            }
        }
    }

    @Test
    fun `nor renewed, dropped or ended there after the computer's address has changed`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            val host = joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            fun moveTo(address: String) {
                wait { graph.environments.changeAddress(mac.id, address.toHttpUrl()) }
                until("connected there") { host.route.value?.address == address && host.link.value == Link.Online && host.shell.value.live }
            }
            moveTo(mac.atHome)
            events.calledAt.clear()
            now += RenewEveryMs
            wait { push.tend() }
            until("nobody relies on it") { !reaches(push) }
            now += 29L * 24 * LeaseMs
            wait { push.tend() }
            assertEquals("renewed", emptySet<String>(), events.calledAt.toSet())
            now -= 29L * 24 * LeaseMs
            graph.prefs[AlertPrefs.push] = false
            until("Firebase forgets the phone") { firebase.asked.last() == "forget" }
            assertEquals("ended", emptySet<String>(), events.calledAt.toSet())
            assertEquals("the computer still has it", 1, events.tokens.size)
            moveTo(mac.inTailnet)
            wait { push.tend() }
            until("and is told where nobody listens") { events.tokens.isEmpty() && push.book.value.idle }
            assertEquals(setOf(mac.inTailnet.toHttpUrl().host), events.calledAt.toSet())
            end()
        }
    }

    @Test
    fun `pushes that did not get through are noticed, and relied on only after the next one`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            val asked = now
            events.fails("thread.run_settled")
            now += RenewEveryMs
            wait { push.tend() }
            until("nobody relies on it") { !reaches(push) }
            assertEquals("a look at once", 1, looksAsked)
            assertEquals("for all since it was asked before", asked, push.newsSince(mac.id))
            until("the settings say so") { names() == listOf(StandInMac.Label) }
            wait { push.look {} }
            until("looked") { push.newsSince(mac.id) == null }
            assertEquals(3, events.leases.size)
            now += RenewEveryMs
            wait { push.tend() }
            assertEquals("the same failure is no news", 1, looksAsked)
            assertFalse("no push has come yet", reaches(push))
            wait { push.heard(push.book.value.computers.getValue(mac.id).word, now) }
            until("they arrive again") { reaches(push) && names().isEmpty() }
            end()
        }
    }

    @Test
    fun `one push from a computer out of reach costs one look, and many cost few`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            val host = joinPrivately(mac)
            val looks = AtomicInteger()
            lateinit var push: Push
            entered(relay)
            // What LookWork does, wherever the app starts it at once.
            push = Push(app, graph, app.scope, firebase, { address, password -> RelayAnswer.Good(relayAt(address).copy(password = password)) }, { now }, lookMs = 300, tryLater = { }) { wait ->
                if (wait == 0L) app.scope.launch { if (push.look {}) { looks.incrementAndGet(); push.tend() } }
            }.also { it.start() }
            turnOn(push)
            until("it tells") { reaches(push) }
            mac.away = true
            until("the line is gone") { !host.shell.value.live }
            val word = push.book.value.computers.getValue(mac.id).word
            wait { push.heard(word, now) }
            until("one look has finished") { looks.get() == 1 }
            repeat(40) { wait { push.heard(word, now) }; turn(50) }
            turn(1_000)
            assertEquals("all in the same moment", 1, looks.get())
            now += 60_000
            repeat(5) { wait { push.heard(word, now) }; turn(200) }
            until("the next permitted look") { looks.get() >= 2 }
            assertEquals(2, looks.get())
            // An hour of it, one every fifteen seconds.
            repeat(240) { now += 15_000; wait { push.heard(word, now) }; turn(20) }
            turn(1_000)
            assertTrue("ten at once and then one in five minutes, and not $looks", looks.get() in 10..23)
            end()
        }
    }

    @Test
    fun `a push that comes while the phone is connected is no news from somewhere out of reach`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            wait { push.heard(push.book.value.computers.getValue(mac.id).word, now) }
            wait { push.look {} }
            until("all was heard already") { push.newsSince(mac.id) == null }
            assertNull(app.getSystemService(NotificationManager::class.java).activeNotifications.singleOrNull { it.tag == mac.id })
            end()
        }
    }

    @Test
    fun `pushes that come while the phone is connected cost none of its looks and hold up none`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push(lookMs = 300)
            turnOn(push)
            until("it tells") { reaches(push) }
            val word = push.book.value.computers.getValue(mac.id).word
            // More than the phone has looks for nothing, all in the same moment.
            repeat(12) {
                wait { push.heard(word, now) }
                assertEquals("push ${it + 1} waits for nothing", 0L, push.book.value.nextLook(now))
                wait { push.look {} }
                until("the line had said it already") { push.newsSince(mac.id) == null }
            }
            assertEquals(0L, push.book.value.computers.getValue(mac.id).looks.wait(now))
            end()
        }
    }

    @Test
    fun `a computer reached over plain http at home tells over the private way saved beside it, and only there`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            vpn(true)
            val host = join(mac, SavedRoute.paired(mac.inTailnet.toHttpUrl(), Credential.Bearer("stand-in")), at = mac.atHome)
            assertEquals("connected where others could read along", mac.atHome, host.route.value?.address)
            val push = push()
            turnOn(push)
            until("it tells all the same") { reaches(push) }
            assertEquals(emptyList<String>(), names())
            assertEquals("and was asked only inside the tailnet", setOf(mac.inTailnet.toHttpUrl().host), events.calledAt.toSet())
            assertEquals("the connection stayed where it was", mac.atHome, host.route.value?.address)
            // The VPN is turned off, so the name of the tailnet leads anywhere.
            vpn(false)
            events.calledAt.clear()
            now += RenewEveryMs
            wait { push.tend() }
            until("the settings say why and what helps") { PushOffer.of(graph).open.value == listOf(StandInMac.Label) }
            assertEquals(emptySet<String>(), events.calledAt.toSet())
            now += LeaseMs
            until("and nobody relies on what ran out") { !reaches(push) }
            vpn(true)
            wait { push.tend() }
            until("with the VPN it tells again") { reaches(push) && PushOffer.of(graph).open.value.isEmpty() }
            end()
        }
    }

    @Test
    fun `news that comes while the last is told is looked at next, and nobody says that the computer is out of reach`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            val word = push.book.value.computers.getValue(mac.id).word
            fun notice() = app.getSystemService(NotificationManager::class.java).activeNotifications.singleOrNull { it.tag == mac.id }
            wait { push.heard(word, now) }
            // An agent's last words take a while, and a busy computer has more to say by then.
            wait { push.look { push.heard(word, now) } }
            assertNull("it was reached a moment ago", notice())
            assertEquals("and what came since is looked at without another push", 0L, push.book.value.also { now += 5_000 }.nextLook(now))
            wait { push.look {} }
            until("nothing is left") { push.newsSince(mac.id) == null }
            assertNull(notice())
            end()
        }
    }

    @Test
    fun `when Firebase threw something away, nobody out of reach is said to have news`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            val host = joinPrivately(mac)
            val push = push(lookMs = AwayLookMs)
            turnOn(push)
            until("it tells") { reaches(push) }
            mac.away = true
            until("the line is gone") { !host.shell.value.live }
            wait { push.heard(null, now) }
            wait { push.look {} }
            assertNull(app.getSystemService(NotificationManager::class.java).activeNotifications.singleOrNull { it.tag == mac.id })
            assertNotNull("but it is looked at once it is there", push.newsSince(mac.id))
            end()
        }
    }

    @Test
    fun `a computer that is removed loses its address at once, and the others get new ones`() = StandInMac().use { mac ->
        StandInMac(id = "laptop", label = "Laptop").use { laptop ->
            val events = StandInEvents(mac)
            StandInEvents(laptop)
            with(Phone()) {
                joinPrivately(mac)
                joinPrivately(laptop)
                val push = push()
                turnOn(push)
                until("both tell") { push.book.value.reaching(now).size == 2 }
                val before = events.leases.map { it.url }.toSet()
                firebase.asked.clear()
                firebase.reachable = false
                wait { graph.environments.remove(laptop.id) }
                until("it is forgotten") { laptop.id !in push.book.value.computers }
                until("removal is waiting for a retry") { push.book.value.givingUp > 0L }
                assertEquals("Google can't be asked now", emptyList<String>(), firebase.asked.toList())
                assertFalse("the old name may already be unregistered", reaches(push))
                assertEquals(PushDelivery.Failed, wait { push.delivery.first() })
                firebase.reachable = true
                wait { push.tend() }
                assertEquals("the old name is gone, and a new one asked for", listOf("forget", "register"), firebase.asked.toList())
                until("until it is there nobody is relied on") { !reaches(push) }
                push.registered("another-name-for-this-phone")
                until("the other one tells again") { reaches(push) }
                assertEquals(3, events.leases.size)
                assertTrue("at new addresses", events.leases.none { it.url in before })
                end()
            }
        }
    }

    @Test
    fun `a computer that is switched off loses its address at once, and removing it afterwards costs nothing more`() = StandInMac().use { mac ->
        StandInMac(id = "laptop", label = "Laptop").use { laptop ->
            val events = StandInEvents(mac)
            val theirs = StandInEvents(laptop)
            with(Phone()) {
                joinPrivately(mac)
                joinPrivately(laptop)
                val push = push()
                turnOn(push)
                until("both tell") { push.book.value.reaching(now).size == 2 }
                val before = events.leases.map { it.url }.toSet()
                val asked = now
                firebase.asked.clear()
                wait { graph.environments.setEnabled(laptop.id, false) }
                until("the name it knows is gone, and a new one asked for") { firebase.asked.toList() == listOf("forget", "register") }
                assertTrue("it was told as well", theirs.leases.isEmpty() && theirs.tokens.isEmpty())
                assertFalse(laptop.id in push.book.value.computers)
                until("until the new name is there nobody is relied on") { !reaches(push) }
                push.registered("another-name-for-this-phone")
                until("the other one tells again") { reaches(push) }
                assertEquals(3, events.leases.size)
                assertTrue("at new addresses", events.leases.none { it.url in before })
                assertEquals("and the phone looks what it may have missed between them", asked, push.newsSince(mac.id))
                wait { graph.environments.remove(laptop.id) }
                wait { push.tend() }
                turn(500)
                assertEquals("removed now, it has nothing left to give back", listOf("forget", "register"), firebase.asked.toList())
                end()
            }
        }
    }

    @Test
    fun `one that is out of reach when it is switched off loses its address all the same, and is told later`() = StandInMac().use { mac ->
        StandInMac(id = "laptop", label = "Laptop").use { laptop ->
            StandInEvents(mac)
            val theirs = StandInEvents(laptop)
            with(Phone()) {
                joinPrivately(mac)
                joinPrivately(laptop)
                val push = push()
                turnOn(push)
                until("both tell") { push.book.value.reaching(now).size == 2 }
                firebase.asked.clear()
                laptop.away = true
                wait { graph.environments.setEnabled(laptop.id, false) }
                until("Google forgets the name at once") { firebase.asked.toList() == listOf("forget", "register") }
                assertEquals("the laptop still has its sign-in", 1, theirs.tokens.size)
                push.registered("another-name-for-this-phone")
                until("the other one tells again") { reaches(push) }
                laptop.away = false
                wait { push.tend() }
                until("the sign-in ends") { theirs.tokens.isEmpty() && laptop.id !in push.book.value.computers }
                wait { graph.environments.remove(laptop.id) }
                wait { push.tend() }
                turn(500)
                assertEquals("Google is not asked again", listOf("forget", "register"), firebase.asked.toList())
                assertTrue(reaches(push))
                end()
            }
        }
    }

    @Test
    fun `switched off and on again and again, a computer costs a name only when it holds an address`() = StandInMac().use { mac ->
        StandInMac(id = "laptop", label = "Laptop").use { laptop ->
            StandInEvents(mac)
            val theirs = StandInEvents(laptop)
            with(Phone()) {
                joinPrivately(mac)
                joinPrivately(laptop)
                val push = push()
                turnOn(push)
                until("both tell") { push.book.value.reaching(now).size == 2 }
                firebase.asked.clear()
                fun switch(on: Boolean) {
                    wait { graph.environments.setEnabled(laptop.id, on) }
                    wait { push.tend() }
                    turn(300)
                }
                switch(false)
                until("its address is taken back") { firebase.asked.toList() == listOf("forget", "register") }
                // Google has not answered with a new name yet, so there is nothing to give the laptop, or to take back.
                repeat(5) { switch(true); switch(false) }
                assertEquals(listOf("forget", "register"), firebase.asked.toList())
                assertEquals("and it was asked for nothing", 0, theirs.leases.size)
                push.registered("another-name-for-this-phone")
                switch(true)
                until("both tell again") { push.book.value.reaching(now).size == 2 }
                switch(false)
                until("what it got since is taken back too") { firebase.asked.toList() == listOf("forget", "register", "forget", "register") }
                // One that can't take part never held an address.
                push.registered("a-third-name-for-this-phone")
                until("the other one tells again") { reaches(push) }
                theirs.knowsEvents = false
                switch(true)
                until("it is named") { names() == listOf("Laptop") }
                repeat(3) { switch(false); switch(true) }
                switch(false)
                assertEquals("and switching it costs nothing", 4, firebase.asked.size)
                assertTrue(reaches(push))
                end()
            }
        }
    }

    @Test
    fun `an address is renewed while pushes go on, without a gap or a look`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            val first = events.leases.map { it.url }.toSet()
            val word = push.book.value.computers.getValue(mac.id).word
            repeat(50) {
                now += RenewEveryMs
                wait { push.tend() }
                assertTrue(push.book.value.reaching(now).contains(mac.id))
            }
            assertEquals(3, events.leases.size)
            assertTrue(events.leases.none { it.url in first })
            assertEquals("a push still under way is known", word, push.book.value.computers.getValue(mac.id).word)
            assertEquals(0, looksAsked)
            assertEquals(1, events.clients.size)
            end()
        }
    }

    @Test
    fun `a week passes before the last subscription reply arrives and the gap still gets checked`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        val respond = mac.pages.getValue("/mcp")
        val asked = now
        mac.pages["/mcp"] = { request ->
            respond(request).also {
                // Android suspended the client after the computer accepted all three subscriptions.
                if (now == asked && events.leases.size == 3) {
                    events.ended += events.leases.map { it.url }
                    events.restart()
                    now += 7 * 24 * LeaseMs
                }
            }
        }
        withTestPhone {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("the computer restarted and the original subscriptions expired") { now > asked }
            wait { push.tend() }
            assertTrue(reaches(push))
            assertEquals(3, events.leases.size)
            assertEquals("check from before suspension", asked, push.newsSince(mac.id))
            assertTrue("scheduled a check for missed alerts", looksAsked > 0)
        }
    }

    @Test
    fun `after a week in a drawer it works again once the app was opened`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            val push = push()
            turnOn(push)
            until("it tells") { reaches(push) }
            val asked = now
            events.ended += events.leases.map { it.url }
            events.restart()
            now += 7 * 24 * LeaseMs
            assertEquals(emptySet<String>(), push.book.value.reaching(now))
            wait { push.tend() }
            until("it tells again") { reaches(push) }
            assertEquals(3, events.leases.size)
            assertEquals("and the phone looks what it missed", asked, push.newsSince(mac.id))
            end()
        }
    }
}
