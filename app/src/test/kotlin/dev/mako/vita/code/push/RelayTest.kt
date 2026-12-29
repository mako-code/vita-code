package dev.mako.vita.code.push

import dev.mako.vita.code.Phone
import dev.mako.vita.code.withTestPhone
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.connect.RelayNow
import dev.mako.vita.code.connect.RelayTrouble
import dev.mako.vita.code.data.Alertness
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.workspace
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.relayLink
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A relay is entered, changed and removed, and what a version with one built in has left is cleaned up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RelayTest {
    private val firebase = StandInMessenger()
    private val first = "https://relay.example"
    private val second = "https://other.example"

    /** The relays there are, by address. */
    private val there = HashMap<String, RelayAnswer>(mapOf(first to RelayAnswer.Good(relayAt(first, "stand-in")), second to RelayAnswer.Good(relayAt(second, "another"))))
    private val asked = CopyOnWriteArrayList<String>()

    /** What those relays want, and nothing where they ask for none. */
    private val passwords = HashMap<String, String>()
    @Volatile private var now = System.currentTimeMillis()

    @Volatile private var laterAsked = 0
    private var running: Job? = null

    /** A start of the app, which ends the one before. */
    private fun Phone.push(messenger: Messenger = firebase): Push {
        running?.let { old -> wait { old.cancelAndJoin() } }
        val life = SupervisorJob(app.scope.coroutineContext[Job]).also { running = it }
        return Push(app, graph, CoroutineScope(app.scope.coroutineContext + life), messenger, { address, password -> answer(address, password) }, { now }, lookMs = 1_500, tryLater = { laterAsked++ }) { }.also { it.start() }
    }

    private fun answer(address: String, password: String): RelayAnswer {
        asked += address
        val answer = there[address] ?: return RelayAnswer.Bad(RelayTrouble.Unreachable)
        if (answer !is RelayAnswer.Good) return answer
        val right = passwords[address]
        return if (right == null || right == password) RelayAnswer.Good(answer.relay.copy(password = password)) else RelayAnswer.Bad(if (password.isEmpty()) RelayTrouble.NoPassword else RelayTrouble.WrongPassword)
    }

    private fun Phone.reaches(push: Push) = wait { push.pushed.first() }
    private fun Phone.offer() = PushOffer.of(graph)

    /** Enters [address] and has Firebase give a name. */
    private fun Phone.enter(push: Push, address: String, name: String) {
        val before = firebase.asked.count { it == "register" }
        assertNull(wait { push.use(address) })
        until("Firebase is asked") { firebase.asked.count { it == "register" } > before }
        push.registered(name)
        until("the computer tells") { reaches(push) }
    }

    @Test
    fun `nobody is asked for anything before a relay is entered, and then pushes are on`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            until("it is known that there is none") { offer().desk.value === push }
            turn(300)
            assertEquals(0, asked.size + firebase.asked.size + events.clients.size)
            assertNull(offer().relay.value)
            assertFalse(offer().available.value)
            enter(push, "relay.example/", "a-name-for-this-phone")
            assertEquals("the address as it is written everywhere", RelayNow(first), offer().relay.value)
            assertTrue(offer().available.value && graph.prefs[AlertPrefs.push])
            assertEquals(listOf("register stand-in"), firebase.projects.toList())
            assertTrue(events.leases.size == 3 && events.leases.all { it.url.startsWith("$first/v1/") })
            end()
        }
    }

    @Test
    fun `while alerts are off a relay can be entered, and Google hears nothing`() = with(Phone()) {
        val push = push()
        assertNull(wait { push.use(first) })
        turn(500)
        assertEquals(emptyList<String>(), firebase.asked.toList())
        graph.prefs[AlertPrefs.alerts] = true
        until("then it does") { firebase.asked.toList() == listOf("register") }
        end()
    }

    @Test
    fun `a link only fills the field, and a second one takes the place of the first`() = with(Phone()) {
        follow(relayLink(first, "a-password"))
        until("the page is there") { workspace.main.top == Route.Settings("push-relay/$first") && sees("Use for pushes") }
        turn(500)
        assertFalse("a password from the link must not be saved with the page", "a-password" in WireJson.encodeToString(Route.serializer(), workspace.main.top!!))
        follow("https://app.t3.codes/settings/push-relay/https://Other.example/")
        until("the other address stands there") { workspace.main.top == Route.Settings("push-relay/$second") }
        turn(500)
        assertEquals("one page and not two", 1, workspace.main.layers.count { !it.leaving && (it.screen as? Route.Settings)?.page?.startsWith("push-relay") == true })
        until("known") { app.push.book.value == PushBook() }
        assertFalse(graph.prefs[AlertPrefs.push])
        end()
    }

    @Test
    fun `what is wrong is said, and nothing changes`() = with(Phone()) {
        val push = push()
        there["https://old.example"] = RelayAnswer.Bad(RelayTrouble.TooOld)
        val troubles = mapOf("http://relay.example" to RelayTrouble.NotHttps, "ftp://relay.example" to RelayTrouble.NoAddress, "" to RelayTrouble.NoAddress, "https://relay.example/?a=b" to RelayTrouble.NoAddress, "nobody.example" to RelayTrouble.Unreachable, "old.example" to RelayTrouble.TooOld)
        for ((text, trouble) in troubles) assertEquals(text, trouble, wait { push.use(text) })
        assertEquals("the others were not even asked", listOf("https://nobody.example", "https://old.example"), asked.toList())
        val without = push(StandInMessenger(here = false))
        assertEquals(RelayTrouble.NoGoogle, wait { without.use(first) })
        assertTrue(push.book.value.relay == null && !graph.prefs[AlertPrefs.push])
        end()
    }

    @Test
    fun `switching relays during registration retires the original leases before registering again`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        val entered = CountDownLatch(1)
        val finish = CountDownLatch(1)
        val endpoint = mac.pages.getValue("/mcp")
        mac.pages["/mcp"] = { request ->
            endpoint(request).also {
                if (events.leases.size == 3 && entered.count != 0L) {
                    entered.countDown()
                    check(finish.await(10, TimeUnit.SECONDS))
                }
            }
        }
        withTestPhone {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            try {
                assertNull(wait { push.use(first) })
                until("first registration") { "register" in firebase.asked }
                push.registered("first-installation")
                until("the old relay has received all subscriptions") { entered.count == 0L }
                assertNull(wait { push.use(second) })
            } finally {
                finish.countDown()
            }
            until("new registration") { "register another" in firebase.projects }
            push.registered("second-installation")
            until("the new relay is ready") { reaches(push) }
            assertEquals(3, events.leases.size)
            assertTrue(events.leases.all { it.url.startsWith("$second/v1/") })
            assertNull("an intentional move is not a missed notification", push.newsSince(mac.id))
        }
    }

    @Test
    fun `another relay takes the place of the first without a new start, and nothing of the first is left`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            enter(push, first, "a-name-for-this-phone")
            val word = push.book.value.computers.getValue(mac.id).word
            firebase.foreign += "a-name-for-this-phone"
            enter(push, second, "a-name-for-the-second")
            assertEquals("the first project forgets the phone before the second hears of it", listOf("register stand-in", "forget stand-in", "register another"), firebase.projects.toList())
            assertTrue(events.leases.size == 3 && events.leases.all { it.url.startsWith("$second/v1/") })
            assertEquals("nor is there a sign-in too many", 1, events.tokens.size)
            wait { push.heard(word, now) }
            assertNull("a push to the old address means nothing", push.newsSince(mac.id))
            // Firebase may answer late.
            push.registered("a-name-for-this-phone")
            turn(500)
            assertEquals("a-name-for-the-second", push.book.value.installation)
            end()
        }
    }

    @Test
    fun `while Google can't be reached the first relay is not left half, and it goes on with the second by itself`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            enter(push, first, "a-name-for-this-phone")
            firebase.reachable = false
            assertNull(wait { push.use(second) })
            until("the old addresses are revoked and the failed removal is saved") {
                events.leases.isEmpty() && laterAsked > 0
            }
            assertEquals("no name in the second project yet", listOf("register stand-in"), firebase.projects.toList())
            assertFalse(reaches(push))
            // The app starts again meanwhile.
            val again = push()
            until("it knows where it was") { again.book.value.moves }
            firebase.reachable = true
            wait { again.tend() }
            again.registered("new-installation")
            until("only the new relay can wake this phone") { reaches(again) }
            assertEquals(3, events.leases.size)
            assertTrue(events.leases.all { it.url.startsWith("$second/v1/") })
            now += 60_000
            wait { again.tend() }
            assertEquals(listOf("register stand-in", "forget stand-in", "register another"), firebase.projects.toList())
            end()
        }
    }

    @Test
    fun `removed, the computers and Google forget the phone, and pushes are off`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            enter(push, first, "a-name-for-this-phone")
            wait { push.remove() }
            until("all is taken back") { events.leases.isEmpty() && events.tokens.isEmpty() && push.book.value == PushBook() }
            assertEquals(listOf("register stand-in", "forget stand-in"), firebase.projects.toList())
            assertFalse(reaches(push) || graph.prefs[AlertPrefs.push])
            until("the page says so") { offer().relay.value == null && !offer().available.value }
            end()
        }
    }

    @Test
    fun `a computer that is away when the relay is removed is told later, and its address does not bring the relay back`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            enter(push, first, "a-name-for-this-phone")
            mac.away = true
            wait { push.remove() }
            until("Google forgets at once") { firebase.projects.last() == "forget stand-in" }
            until("it is written down") { push.book.value.named == null }
            mac.away = false
            val again = push()
            until("the sign-in ends") { events.tokens.isEmpty() }
            assertNull(again.book.value.relay)
            end()
        }
    }

    @Test
    fun `a new key or a new project of the same relay is noticed within a day`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            enter(push, first, "a-name-for-this-phone")
            val before = events.leases.map { it.url }.toSet()
            there[first] = RelayAnswer.Good(relayAt(first, key = "BGsX0fLhLEJH-Lzm5WOkQPJ3A32BLeszoPShOUXYmMKWT-NC4v4af5uO5-tKfA-eFivOM1drMV7Oy7ZAaDe_UfU"))
            wait { push.tend() }
            assertEquals("it was asked just now", 1, asked.size)
            now += 25 * LeaseMs
            wait { push.tend() }
            until("all addresses are sealed for the new key") { events.leases.size == 3 && events.leases.none { it.url in before } }
            assertEquals("with the same name", listOf("register stand-in"), firebase.projects.toList())
            there[first] = RelayAnswer.Good(relayAt(first, "another"))
            now += 25 * LeaseMs
            wait { push.tend() }
            until("a new project needs a new name") { firebase.projects.toList() == listOf("register stand-in", "forget stand-in", "register another") }
            // One that is down for a while changes nothing.
            there.remove(first)
            now += 25 * LeaseMs
            wait { push.tend() }
            assertEquals(RelayNow(first), offer().relay.value)
            end()
        }
    }

    /** The file as version 0.12.1 wrote it, with a relay that only its addresses name. */
    private fun Phone.fromBefore(push: Push) {
        until("it is saved") { graph.vault.trouble.value.unsaved.isEmpty() && graph.vault.read("push", PushBook.serializer()) == push.book.value }
        val now = WireJson.encodeToJsonElement(PushBook.serializer(), push.book.value).obj()!!
        graph.vault.write("push", JsonObject.serializer(), JsonObject(now - "relay" - "named"))
    }

    @Test
    fun `a password that was changed is said with the next renewal, and entering the new one is enough`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            passwords[first] = "a-password-of-ours"
            assertNull(wait { push.use(first, "a-password-of-ours") })
            until("Firebase is asked") { "register" in firebase.asked }
            push.registered("a-name-for-this-phone")
            until("the computer tells") { reaches(push) }
            assertFalse("a-password-of-ours" in "${push.book.value} ${offer().relay.value}")
            val before = events.leases.map { it.url }.toSet()
            passwords[first] = "another-password"
            // The relay refuses what the computer sends now.
            events.fails("thread.run_settled")
            now += RenewEveryMs
            wait { push.tend() }
            until("the page says it") { offer().relay.value?.trouble == RelayTrouble.WrongPassword }
            assertNull(wait { push.use(first, "another-password") })
            until("new addresses") { events.leases.size == 3 && events.leases.none { it.url in before } && offer().relay.value?.trouble == null }
            assertEquals("with the same name", listOf("register stand-in"), firebase.projects.toList())
            end()
        }
    }

    @Test
    fun `Google that never lets the old name go holds the next relay up for three days and no longer`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            enter(push, first, "a-name-for-this-phone")
            firebase.reachable = false
            assertNull(wait { push.use(second) })
            until("the page says until when") { offer().nameGoes.value == now + AddressLivesMs }
            now += AddressLivesMs - 1
            // Also a start of the app does not begin the three days anew.
            val again = push()
            until("tried again") { offer().desk.value === again }
            wait { again.tend() }
            assertEquals(listOf("register stand-in"), firebase.projects.toList())
            now += 1
            wait { again.tend() }
            assertEquals("the second begins", listOf("register stand-in", "register another"), firebase.projects.toList())
            until("and the page says no more") { offer().nameGoes.value == null }
            again.registered("a-name-for-the-second")
            until("the computer tells") { reaches(again) }
            assertTrue(events.leases.all { it.url.startsWith("$second/v1/") })
            end()
        }
    }

    @Test
    fun `a removal without a network is tried again when it is back`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val push = push()
            enter(push, first, "a-name-for-this-phone")
            firebase.reachable = false
            wait { push.remove() }
            until("it is left for later") { laterAsked > 0 && offer().nameGoes.value != null }
            firebase.reachable = true
            // What that work does.
            wait { push.tend() }
            until("Google has deleted it") { firebase.projects.last() == "forget stand-in" && push.book.value == PushBook() && offer().nameGoes.value == null }
            androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
            GiveUpWork.start(app)
            val work = androidx.work.WorkManager.getInstance(app).getWorkInfosForUniqueWork(GiveUpWork.Name).get().single()
            assertEquals("it waits for a network, whether the app runs or not", androidx.work.NetworkType.CONNECTED, work.constraints.requiredNetworkType)
            end()
        }
    }

    @Test
    fun `a password longer than any is wrong, and is sent to nobody`() = with(Phone()) {
        val push = push()
        assertEquals(RelayTrouble.WrongPassword, wait { push.use(first, "a".repeat(65)) })
        assertTrue(asked.isEmpty())
        end()
    }

    @Test
    fun `after an update from a version with a relay built in pushes are off, and what the phone held of it is given back`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
            joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val before = push()
            enter(before, first, "a-name-for-this-phone")
            fromBefore(before)
            asked.clear(); firebase.projects.clear()
            assertEquals("what is set there by itself", Keep.WhileWorking, graph.prefs[AlertPrefs.keep])
            val push = push()
            until("the computer has it back, and nothing is left") { events.leases.isEmpty() && events.tokens.isEmpty() && push.book.value == PushBook() }
            until("the row says that none is set up") { offer().desk.value === push && offer().relay.value == null && !offer().available.value }
            assertFalse(graph.prefs[AlertPrefs.push])
            assertTrue("neither that relay nor Google is asked", asked.isEmpty() && firebase.projects.isEmpty())
            assertEquals("the phone's own files of the old name are gone", 1, firebase.cleared)
            assertEquals("nobody is alerted", 0, app.getSystemService(android.app.NotificationManager::class.java).activeNotifications.size)
            // It was told of work wherever that began, and still is.
            assertEquals(Keep.Always, graph.prefs[AlertPrefs.keep])
            app.watch.asleepMs = 100
            leave(); turn(1_500)
            assertEquals("though no agent works", Alertness.Listening, graph.environments.alertness)

            // All of that once. What the user chooses afterwards stays.
            graph.prefs[AlertPrefs.keep] = Keep.WhileWorking
            until("the phone sleeps then") { graph.environments.alertness == Alertness.Asleep }
            val again = push()
            until("started") { offer().desk.value === again }
            turn(300)
            assertEquals(Keep.WhileWorking to 1, graph.prefs[AlertPrefs.keep] to firebase.cleared)
            enter(again, second, "a-name-of-their-own")
            assertEquals("a relay of one's own changes nothing there", Keep.WhileWorking, graph.prefs[AlertPrefs.keep])
            end()
        }
    }

    @Test
    fun `a computer that is away at the update is told when the app is opened later`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            val host = joinPrivately(mac)
            graph.prefs[AlertPrefs.alerts] = true
            val before = push()
            enter(before, first, "a-name-for-this-phone")
            fromBefore(before)
            mac.away = true
            until("the line is gone") { !host.shell.value.live }
            val push = push()
            until("nothing leads to the phone any more") { push.book.value.run { installation == null && computers.values.none { it.given } } && !graph.prefs[AlertPrefs.push] }
            assertEquals(1, events.tokens.size)
            mac.away = false
            // What opening the app does.
            wait { push.tend() }
            until("told") { events.tokens.isEmpty() && push.book.value == PushBook() }
            end()
        }
    }

    @Test
    fun `who had no alerts, or has a relay of their own, keeps the choice of when to stay connected`() = with(Phone()) {
        graph.prefs[AlertPrefs.push] = true
        val push = push()
        until("pushes are off") { !graph.prefs[AlertPrefs.push] }
        assertEquals(Keep.WhileWorking, graph.prefs[AlertPrefs.keep])
        graph.prefs[AlertPrefs.alerts] = true
        assertNull(wait { push.use(first) })
        val again = push()
        until("started") { offer().desk.value === again }
        turn(300)
        assertEquals(Keep.WhileWorking to true, graph.prefs[AlertPrefs.keep] to graph.prefs[AlertPrefs.push])
        end()
    }

    @Test
    fun `an address that an earlier try of this version took over is dropped, and the file is read all the same`() = with(Phone()) {
        graph.vault.write("push", JsonObject.serializer(), WireJson.parseToJsonElement("""{"installation":"a-name-for-this-phone","relay":{"address":"$first"},"named":{"address":"$first"}}""").obj()!!)
        val push = push()
        until("read") { offer().desk.value === push }
        assertEquals(PushBook(), push.book.value)
        assertTrue(graph.vault.trouble.value.lost.isEmpty() && asked.isEmpty())
        end()
    }
}
