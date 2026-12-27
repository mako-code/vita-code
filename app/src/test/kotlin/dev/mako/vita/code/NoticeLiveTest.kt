package dev.mako.vita.code

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import android.content.Intent
import android.os.Bundle
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.watch.Notices
import dev.mako.vita.code.watch.WatchService
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.launchFields
import dev.mako.vita.protocol.threadLink
import java.util.UUID
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Agents of the real test server ask while the app is away, and are answered from the notification. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NoticeLiveTest {
    @Before fun needsServer() = Phone.needsServer()

    private val made = ArrayList<String>()

    /** Starts one of the free replayed agents. It has to ask before it does anything. */
    private fun Phone.agent(host: EnvironmentConnection, model: String, title: String): String {
        val project = host.shell.value.projects.values.first { it.title.contains("demo", ignoreCase = true) }
        val id = UUID.randomUUID().toString().also { made += it }
        val fields = launchFields(
            UUID.randomUUID().toString(), id, UUID.randomUUID().toString(), TaskPlace(host.id, project.id), title, "Go", emptyList(), emptyList(),
            ModelSelection("devReplay", model), "approval-required", "default",
        )
        wait { host.call("orchestration.launchThread", fields) }
        return id
    }

    private val Notification.title get() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private val Notification.text get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Test
    fun `an agent asks, is answered in the shade, and goes on`() = with(Phone()) {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val shade = app.getSystemService(NotificationManager::class.java)
        val host: EnvironmentConnection = pair()
        fun notice(thread: String) = shade.activeNotifications.firstOrNull { it.tag == "${host.id}/$thread" }?.notification
        assertEquals(setOf("agent-alerts", "agent-activity", "staying-connected"), shade.notificationChannels.map { it.id }.toSet())
        graph.prefs[AlertPrefs.alerts] = true
        val service = Robolectric.buildService(WatchService::class.java, Intent(app, WatchService::class.java))
        try {
            leave()
            until("the app knows it is away") { !app.watch.inFront }
            val asking = agent(host, "approval", "Vita notice check")
            until("the alert") { notice(asking) != null }
            val alert = notice(asking)!!
            println("alert: ${alert.title} | ${alert.text} | ${alert.actions?.map { it.title }}")
            assertEquals("Vita notice check", alert.title)
            assertEquals("agent-alerts", alert.channelId)
            assertEquals(listOf("Allow", "Decline"), alert.actions.map { it.title.toString() })
            assertTrue("nobody answers for a locked phone's owner", alert.actions.all { it.isAuthenticationRequired })
            assertEquals(threadLink(host.id, asking), shadowOf(alert.contentIntent).savedIntent.dataString)

            // The card that keeps the phone connected.
            until("the service is asked for") { generateSequence { shadowOf(app).nextStartedService }.any { it.component?.className == WatchService::class.java.name } }
            service.create().startCommand(0, 1)
            assertEquals(Notices.OngoingId, shadowOf(service.get()).lastForegroundNotificationId)
            // The foreground snapshot may still say Working. The shade follows the next overview too.
            fun card() = shade.activeNotifications.firstOrNull { it.id == Notices.OngoingId && it.tag == null }?.notification
            until("Review on the ongoing card") { card()?.actions?.firstOrNull()?.title == "Review" }
            val approval = card()!!
            assertEquals(listOf("Review", "Hide"), approval.actions.map { it.title.toString() })
            assertEquals(threadLink(host.id, asking), shadowOf(approval.contentIntent).savedIntent.dataString)

            alert.actions[0].actionIntent.send()
            until("the answer is confirmed") { notice(asking)?.text == "Allowed" || notice(asking)?.text != alert.text }
            println("answered: ${notice(asking)?.text}")
            until("the agent goes on") { host.shell.value.threads[asking]?.pendingRuntimeRequest == null }

            // Said once more, it is too late and says why.
            alert.actions[1].actionIntent.send()
            turn(2_000)
            println("answered twice: ${notice(asking)?.title} | ${notice(asking)?.text}")

            val question = agent(host, "question", "Vita question check")
            until("the question") { notice(question) != null }
            val asked = notice(question)!!
            println("question: ${asked.text} | ${asked.actions?.map { it.title to it.remoteInputs?.size }}")
            val action = asked.actions.first()
            val reply = Intent()
            action.remoteInputs?.let { RemoteInput.addResultsToIntent(it, reply, Bundle().apply { putCharSequence(it[0].resultKey, "The first one") }) }
            action.actionIntent.send(app, 0, reply)
            until("the question is answered") { host.shell.value.threads[question]?.pendingRuntimeRequest == null }
            until("both agents finish", 40_000) { made.all { host.shell.value.threads[it]?.activeRunId == null } }

            // Back in front, on the thread itself, its alert goes.
            graph.prefs[AlertPrefs.keep] = Keep.Always
            come()
            follow(threadLink(host.id, question))
            until("nothing is left to say") { notice(question) == null }
        } finally {
            try {
                if (WatchService.running) service.destroy()
                // A title is not proof that we created the thread.
                made.forEach { id -> wait { host.dispatch("thread.delete") { put("threadId", id) } } }
            } finally {
                end()
            }
        }
    }
}
