package dev.mako.vita.code

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.testing.StandInMac
import java.time.Instant
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A row in a computer's list never names the last message, so an alert has to find the reply in the thread. */
internal fun StandInMac.turn(thread: String, status: String, at: Long, said: String?, streaming: Boolean = false) {
    val time = Instant.ofEpochMilli(at).toString()
    val done = status == "completed"
    fun item(id: String, run: String, ordinal: Int, more: String) =
        """{"visibility":"local","sourceThreadId":"$thread","sourceItemId":"$id","item":{"id":"$id","threadId":"$thread","runId":"$run","ordinal":$ordinal,"status":"completed","updatedAt":"$time",$more}}"""
    val items = listOfNotNull(
        item("m0", "r0", 1, """"type":"assistant_message","text":"What the turn before said.""""),
        item("c1", "r1", 2, """"type":"command_execution","input":"npm test""""),
        said?.let { item("m1", "r1", 3, """"type":"assistant_message","streaming":$streaming,"text":${JsonPrimitive(it)}""") },
    )
    val then = StandInMac.Then
    val runs = """{"id":"r0","ordinal":1,"status":"completed","requestedAt":"$then","startedAt":"$then","completedAt":"$then"},{"id":"r1","ordinal":2,"status":"$status","requestedAt":"$time","startedAt":"$time"${if (done) ""","completedAt":"$time"""" else ""}}"""
    thread(
        thread, """{"title":"Task $thread","status":"$status","latestVisibleMessage":null,"updatedAt":"$time",${if (done) """"latestRunCompletedAt":"$time"""" else """"activeRunId":"r1","activityRunStatus":"running""""}}""",
        """{"runs":[$runs],"visibleTurnItems":[${items.joinToString(",")}]}""",
    )
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ReplyAlertTest {
    private val Notification.said get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    @Test
    fun `the alert carries the reply, also when it comes late, and Finished only when there is none`() = StandInMac().use { mac ->
        with(Phone()) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val shade = app.getSystemService(NotificationManager::class.java)
            fun alert(thread: String) = shade.activeNotifications.firstOrNull { it.tag == "${mac.id}/$thread" }?.notification
            val now = System.currentTimeMillis() / 1_000 * 1_000
            val threads = listOf("ready", "soon", "late", "silent")
            threads.forEach { mac.turn(it, "running", now - 60_000, null) }
            join(mac)
            graph.prefs[AlertPrefs.alerts] = true
            leave()

            mac.turn("ready", "completed", now, "**Fixed** the crash in `Login.kt`.\n\n| Check | Result |\n|---|---|\n| tests | *pass* |")
            until("the reply at once, in plain words") { alert("ready") != null }
            assertEquals("Fixed the crash in Login.kt.\nCheck, Result\ntests, pass", alert("ready")!!.said)

            // The list says it is over while the words are still on their way.
            mac.turn("soon", "completed", now, "Done and", streaming = true)
            turn(1_000)
            assertEquals("half a sentence is not shown", null, alert("soon"))
            mac.turn("soon", "completed", now, "Done and pushed.")
            until("the whole one") { alert("soon")?.said == "Done and pushed." }

            mac.turn("late", "completed", now, null)
            mac.turn("silent", "completed", now, null)
            until("it does not wait for ever") { alert("late")?.said == "Finished." && alert("silent")?.said == "Finished." }
            mac.turn("late", "completed", now, "Sorry, that took a moment.")
            until("the late reply takes its place") { alert("late")?.said == "Sorry, that took a moment." }
            assertTrue("without a sound", alert("late")!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)
            turn(2_000)
            assertEquals("the turn before is never quoted", "Finished.", alert("silent")!!.said)
            end()
        }
    }
}
