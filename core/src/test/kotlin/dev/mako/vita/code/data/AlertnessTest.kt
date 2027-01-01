package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.SavedRoute
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

class AlertnessRuleTest {
    private val away = Around(inFront = false, alerts = true, working = false)

    @Test
    fun `whoever looks gets everything, whatever else is so`() {
        for (one in listOf(away, away.copy(alerts = false), away.copy(pushed = true), away.copy(working = true, owed = true)))
            assertEquals("$one", Alertness.Awake, alertness(one.copy(inFront = true)))
    }

    @Test
    fun `out of sight it listens only for what somebody waits for`() {
        assertEquals("nothing goes on", Alertness.Asleep, alertness(away))
        assertEquals("an agent works", Alertness.Listening, alertness(away.copy(working = true)))
        assertEquals("the user wants it always", Alertness.Listening, alertness(away.copy(always = true)))
        assertEquals("nobody wants to be told", Alertness.Asleep, alertness(away.copy(alerts = false, working = true, always = true)))
    }

    @Test
    fun `with push it sleeps while agents work, but brings to an end what was begun`() {
        assertEquals(Alertness.Asleep, alertness(away.copy(working = true, always = true, pushed = true)))
        assertEquals(Alertness.Listening, alertness(away.copy(pushed = true, owed = true)))
        assertEquals("a message leaves without alerts, too", Alertness.Listening, alertness(away.copy(alerts = false, owed = true)))
    }
}

/** What a connection does while nobody looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class AlertnessTest {
    private fun run(work: suspend Roads.() -> Unit) = runBlocking { Roads().use { it.lan.open(); it.work() } }

    private suspend fun until(what: String, ms: Long = 10_000, ready: () -> Boolean) = try {
        withTimeout(ms) { while (!ready()) delay(5) }
    } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
        throw AssertionError("Never happened: $what")
    }

    private suspend fun Roads.online(): EnvironmentConnection {
        mac.thread("a", """{"title":"One","status":"running","activeRunId":"r1"}""")
        return phone(overLan).also { phone ->
            phone.start()
            until("online") { phone.link.value == Link.Online }
        }
    }

    private var sequence = 1_000L
    private fun Roads.patch(fields: String) =
        mac.push("orchestration.subscribeShell", json("""{"kind":"thread.patched","location":"active","sequence":${++sequence},"threadId":"a","patch":{$fields}}"""))

    @Test
    fun `the computer to look around with is there from the first moment, and awake`() = run {
        val http = okhttp3.OkHttpClient()
        val route = SavedRoute.paired(mac.url.toHttpUrl(), dev.mako.vita.protocol.Credential.Bearer("example"))
        val world = ExampleWorld(SavedEnvironment(mac.id, "Studio Mac", listOf(route)), http, http.newBuilder().readTimeout(0, TimeUnit.SECONDS).build()) { NoSmart }
        val all = Environments(org.robolectric.RuntimeEnvironment.getApplication(), Vault(File(folder, "example")), scope, example = world)
        val computer = all.connections.value!!.single()
        assertEquals(Alertness.Awake, computer.alertness)
        until("online") { computer.link.value == Link.Online }
        all.alertness = Alertness.Asleep
        assertEquals(Alertness.Asleep, computer.alertness)
        val here = setOf(computer.id)
        all.whileListeningTo(setOf("elsewhere")) {
            assertEquals("another computer was asked", Alertness.Asleep, computer.alertness)
            all.whileListeningTo(here) {
                assertEquals(Alertness.Listening, computer.alertness)
                all.whileListeningTo(here) {
                    all.alertness = Alertness.Awake
                    assertEquals("a screen takes priority", Alertness.Awake, computer.alertness)
                }
                all.alertness = Alertness.Asleep
                assertEquals("the first request is still open", Alertness.Listening, computer.alertness)
            }
            assertEquals("nothing left here", Alertness.Asleep, computer.alertness)
        }
        computer.stop()
    }

    @Test
    fun `asleep it says nothing and hears nothing, and awake it knows what it missed`() = run {
        val phone = online()
        phone.alertness = Alertness.Asleep
        until("the line is down") { mac.followed("orchestration.subscribeShell") == 0 && phone.route.value == null }
        delay(300)
        val visits = lan.text.length
        val said = mac.told.get() + mac.heard.get()
        mac.thread("a", """{"title":"Two","status":"completed"}""")
        // The network comes and goes in the pocket as well.
        phone.wake()
        delay(1_500)
        assertEquals("nothing is tried", visits, lan.text.length)
        assertEquals(said, mac.told.get() + mac.heard.get())
        assertEquals("the list stays in sight", "One", phone.shell.value.threads["a"]?.title)
        assertFalse(phone.shell.value.live)
        phone.alertness = Alertness.Listening
        until("it is told", 3_000) { phone.link.value == Link.Online && phone.shell.value.threads["a"]?.title == "Two" }
    }

    @Test
    fun `an answer that is on its way still comes when the phone falls asleep`() = run {
        val phone = online()
        val go = CountDownLatch(1)
        mac.answers["something.slow"] = { go.await(5, TimeUnit.SECONDS); json("""{"done":true}""") }
        val asked = scope.async { phone.call("something.slow") }
        until("asked") { mac.asked("something.slow").isNotEmpty() }
        phone.alertness = Alertness.Asleep
        until("the list is let go") { mac.followed("orchestration.subscribeShell") == 0 }
        delay(300)
        assertTrue(asked.isActive)
        go.countDown()
        assertEquals("""{"done":true}""", withTimeout(3_000) { asked.await() }.toString())
    }

    @Test
    fun `whoever falls asleep and wakes at once is connected`() = run {
        val phone = online()
        repeat(20) { phone.alertness = Alertness.Asleep; delay(it * 7L); phone.alertness = Alertness.Awake; delay(it * 3L) }
        until("connected", 5_000) { phone.link.value == Link.Online && phone.shell.value.live }
        delay(500)
        assertEquals("over one line", 1, mac.followed("orchestration.subscribeShell"))
    }

    @Test
    fun `listening it tells at once what is news, and keeps an agent's words until somebody looks`() = run {
        val phone = online()
        phone.alertness = Alertness.Listening
        val lists = CopyOnWriteArrayList<String?>()
        scope.launch { phone.shell.collect { lists += it.threads["a"]?.latestVisibleMessage?.text } }
        delay(200)
        lists.clear()
        repeat(36) { patch(""""itemCount":$it,"latestVisibleMessage":{"id":"m","role":"assistant","text":"word $it","updatedAt":"2026-12-23T20:00:00.000Z"}"""); delay(50) }
        assertEquals("almost two seconds of words, which a phone in use hears of every second", 0, lists.size)
        val from = System.nanoTime()
        patch(""""pendingRuntimeRequest":{"id":"q","kind":"command","createdAt":"2026-12-23T20:00:00.000Z"}""")
        until("the request") { phone.shell.value.threads["a"]?.pendingRuntimeRequest?.id == "q" }
        val ms = (System.nanoTime() - from) / 1_000_000
        assertTrue("$ms ms", ms < 500)
        patch(""""latestVisibleMessage":{"id":"m","role":"assistant","text":"the last word","updatedAt":"2026-12-23T20:00:01.000Z"}""")
        delay(300)
        phone.alertness = Alertness.Awake
        assertEquals("the last word", phone.shell.value.threads["a"]?.latestVisibleMessage?.text)
        patch(""""latestVisibleMessage":{"id":"m","role":"assistant","text":"and one more","updatedAt":"2026-12-23T20:00:02.000Z"}""")
        until("the next words come as usual", 2_500) { phone.shell.value.threads["a"]?.latestVisibleMessage?.text == "and one more" }
    }

    @Test
    fun `the list is saved when the app is left, and then left alone`() = run {
        val phone = online()
        val file = File(folder, "shells0/${mac.id}.json")
        // What an agent says. What somebody decides is written at once, see KeptListTest.
        fun says(text: String) = patch(""""latestVisibleMessage":{"id":"m","role":"assistant","text":"$text","updatedAt":"2026-12-23T20:00:00.000Z"}""")
        says("Before")
        until("heard") { phone.shell.value.threads["a"]?.latestVisibleMessage?.text == "Before" }
        // A list that came as a whole is there for the next start at once. From then on words wait.
        until("the first list is kept") { file.exists() && file.readText().endsWith("]}") }
        val first = file.lastModified()
        repeat(20) { says("Meanwhile $it"); delay(20) }
        until("heard, too") { phone.shell.value.threads["a"]?.latestVisibleMessage?.text == "Meanwhile 19" }
        assertEquals("words are written later", first, file.lastModified())
        // The first save can already contain "Before". Wait for a value unique to this write.
        says("Leaving")
        until("heard again") { phone.shell.value.threads["a"]?.latestVisibleMessage?.text == "Leaving" }
        phone.alertness = Alertness.Listening
        until("saved") { file.exists() && "Leaving" in file.readText() }
        val saved = file.lastModified()
        repeat(20) { says("After $it"); delay(20) }
        delay(500)
        assertEquals(saved, file.lastModified())
        phone.alertness = Alertness.Asleep
        until("the last state is kept for a start without a network") { "After 19" in file.readText() }
    }
}
