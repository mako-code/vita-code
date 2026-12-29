package dev.mako.vita.code

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.GlanceId
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.runComposition
import dev.mako.vita.code.connect.ActivityCard
import dev.mako.vita.code.connect.ActivityRow
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.watch.Answer
import dev.mako.vita.code.watch.Notices
import dev.mako.vita.code.watch.OngoingLine
import dev.mako.vita.code.watch.OngoingState
import dev.mako.vita.code.watch.WatchService
import dev.mako.vita.code.watch.sendableHeads
import dev.mako.vita.code.watch.wakeComputers
import dev.mako.vita.code.watch.OutboxWork
import dev.mako.vita.code.data.Outgoing
import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.data.DraftFile
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject
import dev.mako.vita.code.widget.AgentsWidget
import java.time.Instant
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A thread that asks for [request], or works on when that is null. [items] are the requests whose words the computer has written down. */
internal fun StandInMac.asking(thread: String, request: String?, items: Map<String, String> = emptyMap()) {
    val now = Instant.ofEpochMilli(System.currentTimeMillis()).toString()
    val pending = request?.let { ""","pendingRuntimeRequest":{"id":"$it","kind":"command","createdAt":"$now"}""" }.orEmpty()
    fun item(id: String, prompt: String) = """{"id":"$id","threadId":"$thread","runId":"r1","ordinal":2,"status":"pending","updatedAt":"$now","type":"approval_request","requestId":"$id","prompt":${JsonPrimitive(prompt)}}"""
    val written = items.entries.joinToString(",") { (id, prompt) -> """{"visibility":"local","sourceThreadId":"$thread","sourceItemId":"$id","item":${item(id, prompt)}}""" }
    thread(thread, """{"title":"Task $thread","status":"running","activeRunId":"r1","activityRunStatus":"running","updatedAt":"$now"$pending}""", """{"runs":[{"id":"r1","ordinal":1,"status":"running","requestedAt":"$now","startedAt":"$now"}],"visibleTurnItems":[$written],"turnItems":[${items.entries.joinToString(",") { (id, prompt) -> item(id, prompt) }}]}""")
}

/** What the app does and says while its own screen is not in front. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class BackgroundTest {
    private val Notification.said get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()
    private val shade get() = org.robolectric.RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)
    private fun alert(thread: String) = shade.activeNotifications.firstOrNull { it.tag == "${StandInMac.Id}/$thread" }?.notification

    private fun Phone.allow() {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        graph.prefs[AlertPrefs.alerts] = true
    }

    private fun Phone.asksForService() = generateSequence { shadowOf(app).nextStartedService }.any { it.component?.className == WatchService::class.java.name }

    @Test
    fun `always connected begins at once and not when a pause is over`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            graph.prefs[AlertPrefs.keep] = Keep.Always
            join(mac)
            until("the service is asked for", 5_000) { asksForService() }
            end()
        }
    }

    @Test
    fun `a request that was answered before its words came is not told any more`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            mac.asking("a", null)
            val host = join(mac)
            leave()
            // The phone waits six of its seconds for the words, and its clock runs faster here.
            mac.asking("a", "q1")
            until("the request is heard") { host.shell.value.threads["a"]?.pendingRuntimeRequest != null }
            turn(150)
            assertNull("its words are still on their way", alert("a"))
            mac.asking("a", null)
            until("the answer is heard") { host.shell.value.threads["a"]?.pendingRuntimeRequest == null }
            mac.asking("a", null, mapOf("q1" to "Run npm test?"))
            turn(1_500)
            assertNull("answered on the computer", alert("a")?.said)
            end()
        }
    }

    @Test
    fun `the words of an older request never take the place of a newer one`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            mac.asking("a", null)
            val host = join(mac)
            leave()
            mac.asking("a", "q1")
            until("the first one is heard") { host.shell.value.threads["a"]?.pendingRuntimeRequest?.id == "q1" }
            turn(100)
            mac.asking("a", "q2", mapOf("q2" to "Push to main?"))
            until("the newer one") { alert("a") != null }
            // What stands over it says that a push is read in the thread.
            assertEquals("Push to main?", alert("a")!!.said.lines().last())
            mac.asking("a", "q2", mapOf("q1" to "Run npm test?", "q2" to "Push to main?"))
            turn(1_500)
            assertEquals("Push to main?", alert("a")!!.said.lines().last())
            end()
        }
    }

    @Test
    fun `what became of an answer goes by itself, and never takes the next question with it`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            mac.asking("a", null)
            mac.asking("b", null)
            join(mac)
            leave()
            fun decline(thread: String, request: String) {
                mac.asking(thread, request, mapOf(request to "Run npm test?"))
                until("the request") { alert(thread)?.actions?.any { it.title == "Decline" } == true }
                alert(thread)!!.actions.first { it.title == "Decline" }.actionIntent.send()
                until("the shade says so") { alert(thread)?.said == "Declined" }
            }
            decline("a", "q1")
            assertEquals("Android 12 to 14 would end the next alert of this thread by it", 0, alert("a")!!.timeoutAfter)
            mac.asking("a", "q2", mapOf("q2" to "Run npm build?"))
            until("the next question") { alert("a")?.said?.lines()?.last() == "Run npm build?" }
            decline("b", "q3")
            until("it is gone after a moment", 8_000) { alert("b") == null }
            turn(1_000)
            assertEquals("Run npm build?", alert("a")?.said?.lines()?.last())
            // The computer can be slower to say that it has the answer than the agent is to ask again.
            Notices(app, graph).answered(Answer(mac.id, "a", "a", "q1", "Task a", "Run npm test?", decision = "decline"), "Declined", failed = false)
            turn(300)
            assertEquals("Run npm build?", alert("a")?.said?.lines()?.last())
            end()
        }
    }

    @Test
    fun `a service that Android started again waits until it is known whether it is wanted`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            graph.prefs[AlertPrefs.keep] = Keep.Always
            app.watch.inFront = false
            fun service() = org.robolectric.Robolectric.buildService(WatchService::class.java).create()
            val asked = service()
            asked.get().onStartCommand(android.content.Intent(), 0, 1)
            assertEquals("the app asked for it and does not want it any more", true, shadowOf(asked.get()).isStoppedBySelf)
            asked.destroy()
            val again = service()
            assertEquals(android.app.Service.START_STICKY, again.get().onStartCommand(null, 0, 1))
            assertEquals("the computers are not read yet", false, shadowOf(again.get()).isStoppedBySelf)
            join(mac)
            until("it holds the line") { app.watch.serving.value }
            assertEquals(false, shadowOf(again.get()).isStoppedBySelf)
            again.destroy()
            end()
        }
    }

    @Test
    fun `a service that is wanted again before it is gone is asked for anew`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            graph.prefs[AlertPrefs.keep] = Keep.Always
            join(mac)
            until("it is asked for", 5_000) { asksForService() }
            fun service() = org.robolectric.Robolectric.buildService(WatchService::class.java).create().also { it.get().onStartCommand(android.content.Intent(), 0, 1) }
            val first = service()
            until("it holds the line") { app.watch.serving.value }
            graph.prefs[AlertPrefs.keep] = Keep.WhileWorking
            until("it is told to stop") { WatchService.stopping }
            while (asksForService()) Unit
            graph.prefs[AlertPrefs.keep] = Keep.Always
            // Android has not taken the first one away yet.
            until("another is asked for", 5_000) { asksForService() }
            first.destroy()
            val second = service()
            assertEquals(listOf(true, false), listOf(WatchService.running, WatchService.stopping))
            second.destroy()
            end()
        }
    }

    /** The app is ended and started again, as far as alerts are concerned: what was under way is gone, and only the settings are left. */
    private fun Phone.restartAlerts() {
        fun part(name: String) = dev.mako.vita.code.watch.Watch::class.java.getDeclaredField(name).apply { isAccessible = true }
        (part("telling").get(app.watch) as Map<*, *>).values.forEach { (it as dev.mako.vita.code.watch.Telling).job.cancel() }
        turn(300)
        part("rules").set(app.watch, dev.mako.vita.code.connect.AlertRules(graph.prefs[AlertPrefs.shown], graph.prefs[AlertPrefs.untold]))
    }

    @Test
    fun `an alert whose words were still read when the app ended is told once after the start`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            mac.asking("a", null)
            join(mac)
            leave()
            mac.asking("a", "q1")
            until("it is about to be told") { graph.prefs[AlertPrefs.untold] == listOf("${mac.id}/a/Approval/q1") }
            assertNull("its words are still on their way", alert("a"))
            restartAlerts()
            assertEquals("nobody has seen it", listOf("${mac.id}/a/Approval/q1"), graph.prefs[AlertPrefs.untold])
            mac.asking("a", "q1", mapOf("q1" to "Run npm test?"))
            until("the request") { alert("a")?.said?.lines()?.last() == "Run npm test?" }
            until("that is known") { graph.prefs[AlertPrefs.untold].isEmpty() }
            shade.cancelAll()
            restartAlerts()
            mac.asking("b", null)
            elapsed(1_500)
            assertNull("it was told", alert("a"))
            end()
        }
    }

    @Test
    fun `a message for a computer that is switched off keeps no other one awake`() = StandInMac().use { mac ->
        StandInMac(id = "laptop", label = "Laptop").use { laptop ->
            with(Phone()) {
                allow()
                app.watch.asleepMs = 300
                laptop.thread("t")
                join(mac)
                join(laptop)
                wait { graph.environments.setEnabled(laptop.id, false) }
                wait { graph.outbox.send(laptop.id, "t", dev.mako.vita.code.data.OutgoingMessage(text = "For later")) }
                leave()
                until("the phone sleeps") { graph.environments.alertness == dev.mako.vita.code.data.Alertness.Asleep }
                assertEquals("it still waits", 1, graph.outbox.entries.value.size)
                laptop.away = true
                wait { graph.environments.setEnabled(laptop.id, true) }
                until("only the recipient stays connected") {
                    graph.environments.find(laptop.id)?.alertness == dev.mako.vita.code.data.Alertness.Listening &&
                        graph.environments.find(mac.id)?.alertness == dev.mako.vita.code.data.Alertness.Asleep
                }
                laptop.away = false
                graph.environments.find(laptop.id)!!.wake()
                until("it goes out once it can") { laptop.asked("message.dispatch").size == 1 }
                until("and the phone sleeps again") { graph.outbox.entries.value.isEmpty() && graph.environments.alertness == dev.mako.vita.code.data.Alertness.Asleep }
                end()
            }
        }
    }

    @Test
    fun `only what can go out by itself needs a connection`() {
        fun entry(environment: String, thread: String, held: Boolean = false, refusal: String? = null) =
            dev.mako.vita.code.data.Outgoing(environmentId = environment, threadId = thread, method = "m", payload = kotlinx.serialization.json.JsonObject(emptyMap()), held = held, refusal = refusal)
        fun leaves(vararg entries: dev.mako.vita.code.data.Outgoing, used: Set<String>? = setOf("on")) = entries.toList().sendableHeads(used).any()
        assertEquals(true, leaves(entry("on", "a")))
        assertEquals("switched off", false, leaves(entry("off", "a")))
        assertEquals("nobody knows yet", true, leaves(entry("off", "a"), used = null))
        assertEquals("refused", false, leaves(entry("on", "a", refusal = "no")))
        assertEquals("the user decides, and what follows waits for that", false, leaves(entry("on", "a", held = true), entry("on", "a")))
        assertEquals("another thread does not", true, leaves(entry("on", "a", held = true), entry("on", "b")))
        assertEquals("nor does what follows a refused one", true, leaves(entry("on", "a", refusal = "no"), entry("on", "a")))
    }

    @Test fun `a wake belongs only to computers with eligible text at the head of a queue`() {
        val text = OutgoingMessage(text = "Send later")
        val chat = Outgoing(environmentId = "on", threadId = "a", method = "send", payload = JsonObject(emptyMap()), message = text)
        val enabled = setOf("on")
        fun wake(vararg entries: Outgoing) = entries.toList().wakeComputers(enabled)
        assertEquals(enabled, wake(chat, chat.copy(threadId = "b")))
        assertEquals(emptySet<String>(), wake(chat.copy(environmentId = "off")))
        assertEquals(emptySet<String>(), wake(chat.copy(held = true), chat))
        assertEquals(emptySet<String>(), wake(chat.copy(saving = true), chat))
        assertEquals(enabled, wake(chat.copy(held = true), chat.copy(threadId = "b")))
        assertEquals(emptySet<String>(), wake(chat.copy(refusal = "denied")))
        assertEquals(emptySet<String>(), wake(chat.copy(message = null), chat))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(place = TaskPlace("on", "p")))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(text = "/compact"))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(restorable = false))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(records = listOf(JsonObject(emptyMap()))))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(compactFirst = true))))
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(text = ""))))
        val file = DraftFile(name = "picture.png", mimeType = "image/png", sizeBytes = 10, file = "photo")
        assertEquals(emptySet<String>(), wake(chat.copy(message = text.copy(files = listOf(file)))))
        val request = OutboxWork.request().workSpec
        assertEquals(androidx.work.NetworkType.CONNECTED, request.constraints.requiredNetworkType)
        assertEquals(androidx.work.BackoffPolicy.EXPONENTIAL, request.backoffPolicy)
        assertTrue(request.input.keyValueMap.isEmpty())
        assertTrue(request.expedited)
        assertEquals(androidx.work.OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST, request.outOfQuotaPolicy)
    }

    @Test fun `a lost acknowledgement reuses the command id and the next message waits its turn`() = StandInMac().use { mac ->
        Phone().use { phone ->
            with(phone) {
                mac.thread("a")
                val host = join(mac)
                val received = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                val applied = java.util.concurrent.CopyOnWriteArrayList<String>()
                mac.answers["message.dispatch"] = { command ->
                    val id = checkNotNull(command["commandId"].str())
                    val text = checkNotNull(command["text"].str())
                    if (received.add(id)) {
                        applied += text
                        if (text == "One") mac.away = true
                    }
                    mac.receipt()
                }
                val first = wait { graph.outbox.send(host.id, "a", OutgoingMessage(text = "One")) }
                until("lost the reply") { mac.away && host.link.value != dev.mako.vita.code.data.Link.Online }
                val second = wait { graph.outbox.send(host.id, "a", OutgoingMessage(text = "Two")) }
                leave()
                assertEquals(listOf(first.id, second.id), graph.outbox.entries.value.map { it.id })
                mac.away = false
                host.wake()
                until("both delivered") { graph.outbox.idle }
                assertEquals(listOf("One", "Two"), applied.toList())
                assertEquals(listOf(first.id, first.id, second.id), mac.asked("message.dispatch").map { it["commandId"].str() })
            }
        }
    }

    @Test
    fun `out of sight with nobody at work the line is let go, and is back with the app`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            app.watch.asleepMs = 300
            mac.thread("a", """{"title":"Before"}""")
            app.watch.inFront = true
            val host = join(mac)
            leave()
            app.watch.inFront = false
            until("nobody listens, but ${graph.environments.alertness} and ${host.alertness}, ${host.link.value}") { mac.followed("orchestration.subscribeShell") == 0 }
            mac.thread("a", """{"title":"After"}""")
            turn(600)
            assertEquals("Before", host.shell.value.threads["a"]?.title)
            come()
            app.watch.inFront = true
            until("it knows what it missed", 5_000) { host.shell.value.threads["a"]?.title == "After" && host.link.value == dev.mako.vita.code.data.Link.Online }
            end()
        }
    }

    @Test
    fun `whoever only passes by leaves no line open`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            app.watch.asleepMs = 300
            app.watch.inFront = true
            join(mac)
            leave()
            app.watch.inFront = false
            until("asleep") { graph.environments.alertness == dev.mako.vita.code.data.Alertness.Asleep }
            repeat(50) { app.watch.inFront = true; app.watch.inFront = false }
            elapsed(1_000)
            assertEquals(dev.mako.vita.code.data.Alertness.Asleep, graph.environments.alertness)
            end()
        }
    }

    @Test
    fun `while an agent works it listens out of sight, and tells of a request as soon as ever`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            app.watch.asleepMs = 300
            mac.asking("a", null)
            app.watch.inFront = true
            join(mac)
            leave()
            app.watch.inFront = false
            turn(1_500)
            assertEquals(1, mac.followed("orchestration.subscribeShell"))
            val from = System.nanoTime()
            mac.asking("a", "q1", mapOf("q1" to "Run npm test?"))
            until("the alert") { alert("a")?.said?.lines()?.last() == "Run npm test?" }
            val ms = (System.nanoTime() - from) / 1_000_000
            println("~~ a request was told after $ms ms")
            org.junit.Assert.assertTrue("$ms ms", ms < 2_000)
            end()
        }
    }

    @Test
    fun `a notification cannot show an earlier run or another computer's progress`() {
        val row = ActivityRow("one", "t", "Build", "Project", Phase.Running, 42, runId = "r1")
        fun state(vararg agents: ActivityRow) = OngoingState(ActivityCard(agents.toList(), agents.size, 0))
        val line = OngoingLine(requireNotNull(state(row).progressSource()), "Building")
        assertEquals("Building", state(row.copy(title = "Release")).withProgress(line).progress)
        for (next in listOf(
            row.copy(environmentId = "two"), row.copy(threadId = "u"), row.copy(runId = "r2"),
            row.copy(since = 43), row.copy(phase = Phase.Approval),
        )) assertNull(next.toString(), state(next).withProgress(line).progress)
        assertNull(state(row, row.copy(threadId = "u")).withProgress(line).progress)
        assertNull(OngoingState().withProgress(line).progress)
    }

    /** What the service would show now. */
    private fun Phone.standing() = dev.mako.vita.code.watch.Notices(app, graph).ongoing(app.watch.ongoing.value)
    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()

    @Test
    fun `the standing notice names a computer as connected only while it is`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            join(mac)
            until("it says so") { standing().title == "Connected to ${StandInMac.Label}" }
            mac.away = true
            until("it says so no more: ${standing().title}") { standing().title == "Waiting for ${StandInMac.Label}" }
            mac.away = false
            until("and again") { standing().title == "Connected to ${StandInMac.Label}" }
            end()
        }
    }

    @Test
    fun `a hidden card stays away while those that worked already go on, however many there are`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            val begun = System.currentTimeMillis() / 1_000 * 1_000 - 3_600_000
            fun agent(number: Int, status: String) {
                val done = if (status == "completed") ""","latestRunCompletedAt":"${Instant.now()}"""" else ""
                mac.thread("a$number", """{"title":"Task $number","status":"$status","activityRunStatus":"$status","activityRunStartedAt":"${Instant.ofEpochMilli(begun + number * 60_000L)}","updatedAt":"${Instant.now()}"$done}""")
            }
            for (number in 1..7) agent(number, "running")
            join(mac)
            until("the card") { app.watch.ongoing.value.card?.active == 7 }
            app.watch.hideCard()
            until("it is hidden") { app.watch.ongoing.value.card == null }
            for (number in 1..2) {
                agent(number, "completed")
                until("one less works") { app.watch.card.value?.active == 7 - number }
                turn(300)
                assertNull("nobody started anything", app.watch.ongoing.value.card)
            }
            agent(8, "running")
            until("a new one brings it back") { app.watch.ongoing.value.card?.active == 6 }
            end()
        }
    }

    @Test
    fun `an alert keeps its place when its words are replaced`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            val now = System.currentTimeMillis() / 1_000 * 1_000
            mac.turn("late", "running", now - 60_000, null)
            join(mac)
            leave()
            mac.turn("late", "completed", now, null)
            until("it is over") { alert("late")?.said == "Finished." }
            val group = alert("late")!!.group
            mac.turn("late", "completed", now, "Sorry, that took a moment.")
            until("the reply") { alert("late")?.said == "Sorry, that took a moment." }
            assertEquals(group, alert("late")!!.group)
            org.junit.Assert.assertNotEquals("the live notice has another", group, standing().group)
            end()
        }
    }

    @Test
    fun `a reply that could not leave says that it waits`() = StandInMac().use { mac ->
        with(Phone()) {
            allow()
            val now = System.currentTimeMillis() / 1_000 * 1_000
            mac.turn("a", "running", now - 60_000, null)
            join(mac)
            leave()
            mac.turn("a", "completed", now, "Done and pushed.")
            until("the alert") { alert("a")?.said == "Done and pushed." }
            mac.away = true
            val action = alert("a")!!.actions.single { it.remoteInputs != null }
            val reply = android.content.Intent()
            android.app.RemoteInput.addResultsToIntent(action.remoteInputs, reply, android.os.Bundle().apply { putCharSequence(action.remoteInputs[0].resultKey, "Thanks, now the docs") })
            action.actionIntent.send(app, 0, reply)
            until("what became of it") { alert("a")?.said != "Done and pushed." }
            assertEquals("Not sent yet. It goes out once ${StandInMac.Label} is connected.", alert("a")!!.said)
            end()
        }
    }

    @OptIn(androidx.glance.ExperimentalGlanceApi::class)
    /** Runs [widget] as the launcher's session does, which goes on for a while after it was drawn. */
    private fun Phone.placed(widget: GlanceAppWidget): Pair<Job, () -> String> {
        val drawn = AtomicReference<RemoteViews>()
        // Glance only knows widgets a launcher has placed, and there is none here.
        val id = Class.forName("androidx.glance.appwidget.AppWidgetId").getConstructor(Int::class.java).newInstance(1) as GlanceId
        val job = app.scope.launch { widget.runComposition(app, id, sizes = listOf(DpSize(320.dp, 230.dp))).collect { drawn.set(it) } }
        return job to { drawn.get()?.apply(app, FrameLayout(app))?.let(::textsOf).orEmpty().joinToString(" | ") }
    }

    private fun textsOf(view: android.view.View): List<String> = when (view) {
        is android.widget.TextView -> listOf(view.text.toString())
        is android.view.ViewGroup -> (0 until view.childCount).flatMap { textsOf(view.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun `a widget that was just drawn hears of the next change`() = StandInMac().use { mac ->
        with(Phone()) {
            mac.asking("a", null)
            join(mac)
            until("one works") { app.watch.card.value != null }
            val (session, says) = placed(AgentsWidget())
            until("the widget shows it") { "Working" in says() }
            mac.asking("a", "q1")
            until("and that it asks: ${says()}", 5_000) { "Needs approval" in says() }
            session.cancel()
            end()
        }
    }
}
