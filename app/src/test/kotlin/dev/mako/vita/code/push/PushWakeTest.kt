package dev.mako.vita.code.push

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import dev.mako.vita.code.Phone
import dev.mako.vita.code.asking
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.AlertRules
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Alertness
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.turn
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.watch.Answer
import dev.mako.vita.code.watch.FinishedAction
import dev.mako.vita.code.watch.Notices
import dev.mako.vita.code.watch.Watch
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.get
import dev.mako.vita.protocol.str
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The whole way on the phone: it sleeps without a connection, a push comes, and the usual alert stands there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushWakeTest {
    private fun Phone.alert(thread: String): Notification? =
        app.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull { it.tag == "${StandInMac.Id}/$thread" }?.notification

    /** Above what an agent asks stands how to read it. */
    private val Notification.said get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString().lines().last()

    @Before fun today() { later = 0 }

    /** Turned on, put away and asleep. */
    private fun Phone.asleep(mac: StandInMac, ongoing: Boolean = false): EnvironmentConnection {
        val host = away(mac, ongoing)
        until("the phone sleeps although an agent works") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
        return host
    }

    /** Turned on and put away. With [ongoing] the user wants to see how agents get on. */
    private fun Phone.away(mac: StandInMac, ongoing: Boolean): EnvironmentConnection {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        app.watch.asleepMs = 100
        graph.prefs[AlertPrefs.alerts] = true
        graph.prefs[AlertPrefs.push] = true
        graph.prefs[AlertPrefs.ongoing] = ongoing
        // Nothing here starts the service, which holds the line while its card is up.
        app.watch.serving.value = ongoing
        val host = joinPrivately(mac)
        assertNull(wait { app.push.use("https://relay.example") })
        until("Firebase is asked") { app.push.book.value.named != null }
        app.push.registered("this-phone-at-firebase")
        until("the computer tells by itself") { mac.id in app.push.book.value.reaching(System.currentTimeMillis()) }
        leave()
        return host
    }

    /** What [PushMessages] and [LookWork] do with a message. */
    private fun Phone.pushed(mac: StandInMac) {
        val word = app.push.book.value.computers.getValue(mac.id).word
        app.scope.launch { app.push.heard(word, System.currentTimeMillis()); app.push.look { app.watch.finishTelling() } }
    }

    @Test
    fun `a push respects a muted thread alongside a question that should get through`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            mac.asking("b", null)
            graph.prefs[dev.mako.vita.code.data.DevicePrefs.threadAlerts] = mapOf(
                "${mac.id}:a" to dev.mako.vita.code.data.ThreadAlerts.None,
                "${mac.id}:b" to dev.mako.vita.code.data.ThreadAlerts.Needed,
            )
            val host = asleep(mac)
            mac.asking("a", "q1", mapOf("q1" to "Run tests?"))
            mac.asking("b", "q2", mapOf("q2" to "Check spelling?"))
            pushed(mac)
            until("other question") { alert("b")?.said == "Check spelling?" }
            until("finished") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            assertNull(alert("a"))
            end()
        }
    }

    @Test
    fun `a push wakes just the computer that sent it`() = StandInMac().use { mac ->
        StandInEvents(mac)
        StandInMac(id = "other").use { other ->
            StandInEvents(other)
            checkSingleWake(mac, other)
        }
    }

    private fun checkSingleWake(mac: StandInMac, other: StandInMac) {
        with(Phone()) {
            val quiet = joinPrivately(other)
            mac.asking("a", null)
            mac.asking("b", null)
            val host = asleep(mac)
            // The phone marks a shell stale before the server receives the final unsubscribe.
            until("both computers have finished closing their sockets") {
                other.id in app.push.book.value.reaching(System.currentTimeMillis()) && !quiet.shell.value.live &&
                    !mac.hasOpenSockets && !other.hasOpenSockets
            }
            val elsewhere = other.heard.get()
            val asked = mac.heard.get()
            mac.asking("a", "q1", mapOf("q1" to "Run npm test?"))
            turn(1_500)
            assertNull("nobody told the phone", alert("a"))
            assertEquals("and it asked nobody", asked, mac.heard.get())
            pushed(mac)
            until("the request") { alert("a")?.said == "Run npm test?" }
            assertNull("the other one goes on working", alert("b"))
            until("the look was worth its while, and costs nothing") { app.push.book.value.computers.getValue(mac.id).looks.let { it.full > 0 && it.wait(System.currentTimeMillis()) == 0L && it == it.spared() } }
            until("the alert was acknowledged and the target went back to sleep") {
                app.push.newsSince(mac.id) == null && graph.environments.alertness == Alertness.Asleep && !host.shell.value.live
            }
            assertEquals("no socket traffic on the other computer", elsewhere, other.heard.get())
            assertEquals(Alertness.Asleep, quiet.alertness)
            assertNull(app.push.newsSince(mac.id))
            end()
        }
    }

    @Test
    fun `news stays owed until its alert stands there`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            asleep(mac)
            // The computer has not written down what it asks, which the alert waits for.
            mac.asking("a", "q1")
            pushed(mac)
            until("the request is heard") { graph.prefs[AlertPrefs.untold].isNotEmpty() }
            elapsed(1_000)
            assertNull("its words are still on their way", alert("a"))
            assertEquals("whoever starts now looks again", true, app.push.newsSince(mac.id) != null)
            mac.asking("a", "q1", mapOf("q1" to "Run npm test?"))
            until("the request") { alert("a")?.said == "Run npm test?" }
            until("nothing is owed any more") { app.push.newsSince(mac.id) == null && graph.prefs[AlertPrefs.untold].isEmpty() }
            end()
        }
    }

    @Test
    fun `an answer from the shade wakes the line for as long as it needs, and counts for the pet once`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            graph.prefs[PlayPrefs.pet] = Pet.Nook
            mac.asking("a", null)
            val host = asleep(mac)
            mac.asking("a", "q1", mapOf("q1" to "npm test"))
            pushed(mac)
            until("the request") { alert("a")?.said == "npm test" }
            until("it sleeps again") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            assertEquals(0, graph.growth.growth.value[Count.Answers])
            alert("a")!!.actions.first { it.title == "Decline" }.actionIntent.send()
            until("the computer has it, but the shade says ${alert("a")?.said}") { mac.asked("runtime-request.respond").size == 1 }
            until("it counts") { graph.growth.growth.value[Count.Answers] == 1 }
            until("the shade says so") { alert("a")?.said == "Declined" }
            until("it sleeps once more") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            assertEquals(1, graph.growth.growth.value[Count.Answers])
            end()
        }
    }

    @Test
    fun `a delayed clear for a completed run cannot erase the result of its action`() {
        with(Phone()) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val notices = Notices(app, graph)
            val answer = Answer(StandInMac.Id, "stale", "stale", "", "Task", "Finished",
                action = FinishedAction.Settle, finishedAt = 123L)
            try {
                notices.answered(answer, "The thread has changed", failed = true)
                assertEquals("The thread has changed", alert("stale")?.said)
                // The connection's collector can run after the action receiver saw the new run.
                notices.clear(StandInMac.Id, "stale", fromUpdate = true)
                assertEquals("The thread has changed", alert("stale")?.said)
                // Opening the thread still dismisses the result.
                notices.clear(StandInMac.Id, "stale")
                assertNull(alert("stale"))
            } finally {
                end()
            }
        }
    }

    @Test
    fun `finished actions wake a sleeping connection and never send a reply`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            val now = System.currentTimeMillis() / 1000 * 1000
            val ids = listOf("read", "settle", "stale")
            ids.forEach { mac.turn(it, "running", now - 60_000, null) }
            val host = asleep(mac)
            ids.forEach { mac.turn(it, "completed", now, "Done.") }
            pushed(mac)
            until("alerts") { ids.all { alert(it)?.actions?.size == 3 } }
            fun sleepAgain() = until("the phone rests") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            sleepAgain()
            val stale = alert("stale")!!.actions.first { it.title == "Settle" }.actionIntent
            alert("read")!!.actions.first { it.title == "Mark as read" }.actionIntent.send()
            until("visit") { mac.asked("thread.visit").any { it["threadId"].str() == "read" && it["opened"] == null } }
            sleepAgain()
            alert("settle")!!.actions.first { it.title == "Settle" }.actionIntent.send()
            until("settled") { mac.asked("thread.settle").singleOrNull()?.get("threadId").str() == "settle" }
            sleepAgain()
            mac.turn("stale", "running", now + 1_000, null)
            stale.send()
            until("changed") { alert("stale")?.said?.startsWith("The thread has changed") == true }
            assertEquals(1, mac.asked("thread.settle").size)
            assertEquals(0, mac.asked("runtime-request.respond").size)
            assertEquals(0, mac.asked("thread.message.send").size)
            end()
        }
    }

    @Test
    fun `a push starts the app anew, and what happened meanwhile is told once`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            val now = System.currentTimeMillis() / 1_000 * 1_000
            mac.turn("a", "running", now - 60_000, null)
            mac.turn("old", "completed", now - 3_600_000, "Long ago.")
            asleep(mac)
            mac.turn("a", "completed", now, "All tests pass.")
            // A process that was ended remembers no list, only which alerts it has shown.
            val rules = Watch::class.java.getDeclaredField("rules").apply { isAccessible = true }.get(app.watch) as AlertRules
            rules.forget(mac.id)
            pushed(mac)
            until("the last words") { alert("a")?.said == "All tests pass." }
            assertNull("history stays history", alert("old"))
            app.getSystemService(NotificationManager::class.java).cancelAll()
            until("it sleeps") { graph.environments.alertness == Alertness.Asleep }
            rules.forget(mac.id)
            pushed(mac)
            until("it has looked") { app.push.newsSince(mac.id) == null }
            turn(1_000)
            assertNull("told before", alert("a"))
            end()
        }
    }

    @Test
    fun `started anew, it takes away what was answered at the computer meanwhile`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            val now = System.currentTimeMillis() / 1_000 * 1_000
            for (thread in listOf("a", "b", "gone")) mac.asking(thread, null)
            for (thread in listOf("read", "unread")) mac.turn(thread, "running", now - 60_000, null)
            asleep(mac)
            for (thread in listOf("a", "b", "gone")) mac.asking(thread, "ask-$thread", mapOf("ask-$thread" to "npm test"))
            for (thread in listOf("read", "unread")) mac.turn(thread, "completed", now, "Done.")
            pushed(mac)
            until("all of it stands there") { listOf("a", "b", "gone", "read", "unread").all { alert(it) != null } }
            // What somebody answered in the shade did not get through.
            Notices(app, graph).answered(Answer(mac.id, "a", "a", "ask-a", "Task a", "npm test", decision = "accept"), "Not sent", failed = true)
            until("it sleeps") { graph.environments.alertness == Alertness.Asleep }
            // A process that was ended remembers no list.
            (Watch::class.java.getDeclaredField("rules").apply { isAccessible = true }.get(app.watch) as AlertRules).forget(mac.id)
            mac.asking("a", null)
            mac.remove("gone")
            mac.thread("read", """{"title":"Task read","status":"completed","latestRunCompletedAt":"${java.time.Instant.ofEpochMilli(now)}","lastVisitedAt":"${java.time.Instant.ofEpochMilli(now + 5_000)}"}""")
            pushed(mac)
            until("nobody asks that any more") { alert("a") == null && alert("gone") == null && alert("read") == null }
            turn(1_000)
            assertEquals("this one still asks", "npm test", alert("b")?.said)
            assertEquals("and nobody has read that one", "Done.", alert("unread")?.said)
            end()
        }
    }

    @Test
    fun `away from home a sleeping phone renews over the address that answers`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            val host = asleep(mac)
            val home = SavedRoute.paired("http://127.0.0.1:9".toHttpUrl(), Credential.Bearer("stand-in"))
            wait { graph.environments.apply { host.javaClass.methods.first { it.name.startsWith("setRoutes") }.invoke(host, listOf(home) + host.saved.routes) } }
            assertEquals("the one that is dead stands first", home.id, host.saved.routes.first().id)
            val before = events.wishes.size
            later = RenewEveryMs
            app.scope.launch { app.push.tend() }
            until("it is asked again") { events.wishes.size == before + 3 }
            until("and it sleeps again") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            end()
        }
    }

    @Test
    fun `when the promise of a computer runs out the phone listens itself again`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            val host = asleep(mac)
            // Somebody takes the sign-in back at the computer, and the next renewal finds out.
            events.end("token-1")
            later = 2 * RenewEveryMs
            app.scope.launch { app.push.tend() }
            until("it is connected") { host.shell.value.live }
            mac.asking("a", "q1", mapOf("q1" to "Run npm test?"))
            until("the request, without any push") { alert("a")?.said == "Run npm test?" }
            end()
        }
    }

    @Test
    fun `with pushes that fail the phone listens itself, until one comes again`() = StandInMac().use { mac ->
        val events = StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            val host = asleep(mac)
            events.fails("thread.needs_input")
            later = RenewEveryMs
            app.scope.launch { app.push.tend(); app.push.look { app.watch.finishTelling() } }
            until("it looks at once") { host.shell.value.live }
            until("it knows what it missed") { app.push.newsSince(mac.id) == null }
            turn(2_000)
            assertEquals("and stays", Alertness.Listening, graph.environments.alertness)
            pushed(mac)
            until("it sleeps again") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            end()
        }
    }

    @Test
    fun `an agent the user sees at work keeps the phone connected, and the last one lets it sleep`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            mac.asking("b", null)
            val host = away(mac, ongoing = true)
            // The notification batches shell changes on a real clock, independently of Compose frames.
            until("both agents appear on the ongoing notification", 5_000) {
                app.watch.ongoing.value.card?.active == 2 && graph.environments.alertness == Alertness.Listening
            }
            assertTrue(host.shell.value.live)
            assertEquals(2, app.watch.ongoing.value.card?.active)
            val now = System.currentTimeMillis() / 1_000 * 1_000
            mac.turn("a", "completed", now, "Done.")
            until("the card follows") { app.watch.ongoing.value.card?.active == 1 }
            pushed(mac)
            turn(3_000)
            assertEquals("one goes on", Alertness.Listening, graph.environments.alertness)
            mac.turn("b", "completed", now, "Done too.")
            until("it sleeps", 10_000) { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            mac.asking("b", "q1", mapOf("q1" to "Run npm test?"))
            turn(1_000)
            assertNull("nobody told the phone", alert("b")?.takeIf { it.said == "Run npm test?" })
            pushed(mac)
            until("a push wakes it") { alert("b")?.said == "Run npm test?" }
            turn(2_000)
            assertEquals("and the agent is followed again", Alertness.Listening, graph.environments.alertness)
            end()
        }
    }

    @Test
    fun `where Android lets no service hold the line the phone sleeps and is woken, although an agent works`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            val host = away(mac, ongoing = true)
            app.watch.serving.value = false
            until("it sleeps, for the network is cut off soon") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            mac.asking("a", "q1", mapOf("q1" to "Run npm test?"))
            pushed(mac)
            until("a push wakes it all the same") { alert("a")?.said == "Run npm test?" }
            end()
        }
    }

    @Test
    fun `who swiped the ongoing notification away or wants none is not kept connected for it`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            val host = away(mac, ongoing = true)
            until("the notification is available for dismissal") { app.watch.ongoing.value.card != null && graph.environments.alertness == Alertness.Listening }
            assertEquals(Alertness.Listening, graph.environments.alertness)
            app.watch.hideCard()
            until("it sleeps") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            graph.prefs[AlertPrefs.ongoing] = false
            turn(300)
            graph.prefs[AlertPrefs.ongoing] = true
            until("wanted again") { host.shell.value.live }
            graph.prefs[AlertPrefs.ongoing] = false
            until("it sleeps again") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            end()
        }
    }

    @Test
    fun `a swiped card lets the phone sleep for as long as the agent works, also once its list is forgotten`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            app.watch.listKeptMs = 4_000
            val host = away(mac, ongoing = true)
            until("the notification is available for dismissal") { app.watch.ongoing.value.card != null && graph.environments.alertness == Alertness.Listening }
            assertEquals(Alertness.Listening, graph.environments.alertness)
            app.watch.hideCard()
            until("it sleeps") { graph.environments.alertness == Alertness.Asleep && !host.shell.value.live }
            // The last words of the line still come in at a busy computer after the phone has let it go.
            var asked = -1
            until("the computer has read them") { mac.heard.get().let { now -> (now == asked).also { asked = now; if (!it) turn(600) } } }
            // No push, no alarm, nobody opens the app, and the agent goes on working.
            until("the list is forgotten") { app.watch.card.value == null }
            turn(4_000)
            assertEquals("nobody connected to show a card that is not wanted", asked, mac.heard.get())
            assertEquals(Alertness.Asleep, graph.environments.alertness)
            mac.asking("b", null)
            pushed(mac)
            until("a new agent brings the card back") { app.watch.ongoing.value.card?.active == 2 }
            turn(2_000)
            assertEquals("and is followed", Alertness.Listening, graph.environments.alertness)
            end()
        }
    }

    @Test
    fun `a computer that is lost while its agent stands there is looked for, also once its list is forgotten`() = StandInMac().use { mac ->
        StandInEvents(mac)
        with(Phone()) {
            mac.asking("a", null)
            app.watch.listKeptMs = 1_500
            val host = away(mac, ongoing = true)
            turn(1_000)
            assertEquals(Alertness.Listening, graph.environments.alertness)
            mac.away = true
            host.wake()
            until("it is out of reach") { !host.shell.value.live }
            until("its list is forgotten") { app.watch.card.value == null }
            turn(2_000)
            assertEquals("nobody swiped it away", Alertness.Listening, graph.environments.alertness)
            mac.away = false
            host.wake()
            until("and it stands there again") { host.shell.value.live && app.watch.ongoing.value.card?.active == 1 }
            end()
        }
    }

    companion object {
        /** How far the clock of the pushes goes ahead. */
        @Volatile private var later = 0L
        private val usual = Push.make

        // The app starts before a test does, so its parts are put in place here.
        @BeforeClass @JvmStatic
        fun parts() {
            Push.make = { app -> Push(app, app.graph, app.scope, StandInMessenger(), { address, _ -> RelayAnswer.Good(relayAt(address)) }, { System.currentTimeMillis() + later }, lookMs = 5_000, tryLater = { }) {} }
        }

        @AfterClass @JvmStatic
        fun back() { Push.make = usual }
    }
}
