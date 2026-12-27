package dev.mako.vita.code

import android.Manifest
import android.app.NotificationManager
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.testing.StandInMac
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** A question that comes while its thread is on screen needs no alert, until somebody leaves without an answer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LeftQuestionTest {
    private fun StandInMac.asks(thread: String, request: String?) {
        val time = Instant.now().toString()
        val open = request?.let { ""","pendingRuntimeRequest":{"id":"$it","kind":"command","createdAt":"$time"}""" }.orEmpty()
        thread(thread, """{"title":"Task $thread","status":"running","activityRunStatus":"running","activeRunId":"r1","latestRunId":"r1","updatedAt":"$time"$open}""", """{"runs":[{"id":"r1","ordinal":1,"status":"running","requestedAt":"$time","startedAt":"$time"}]}""")
    }

    @Test
    fun `leaving a question behind brings its alert, and an answer does not`() = StandInMac().use { mac ->
        with(Phone()) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            val shade = app.getSystemService(NotificationManager::class.java)
            fun alert(thread: String) = shade.activeNotifications.firstOrNull { it.tag == "${mac.id}/$thread" }?.notification
            for (thread in listOf("one", "two")) mac.asks(thread, null)
            join(mac)
            graph.prefs[AlertPrefs.alerts] = true
            // Robolectric does not tell the process that its last screen went away.
            fun away() { app.watch.inFront = false }
            fun back() { app.watch.inFront = true; app.watch.seen() }

            back(); follow("vitacode://threads/${mac.id}/one"); until("the chat") { sees("Task one") }
            mac.asks("one", "q1"); turn(8_000)
            assertEquals("it is on screen", null, alert("one"))
            away()
            until("whoever left hears of it") { alert("one") != null }
            assertNotNull("without a project it has a window too", alert("one")!!.getLargeIcon())
            back(); until("back in the chat it is gone") { alert("one") == null }

            // Answered before anybody left.
            mac.asks("one", null); turn(500)
            follow("vitacode://threads/${mac.id}/two"); until("the other chat") { sees("Task two") }
            mac.asks("two", "q2"); turn(1_000); mac.asks("two", null); turn(1_000)
            away(); turn(11_000)
            assertEquals("nothing is open any more", null, alert("two")); assertEquals(null, alert("one"))

            // Somebody who is back at once is not told what they have seen.
            back(); mac.asks("two", "q3"); turn(1_500)
            away(); turn(1_000); back(); turn(11_000)
            assertEquals("it is on screen again", null, alert("two"))
            away(); until("gone for good, it is told") { alert("two") != null }
            end()
        }
    }
}
