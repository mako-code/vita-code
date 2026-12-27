package dev.mako.vita.code

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import dev.mako.vita.code.connect.Alert
import dev.mako.vita.code.connect.Phase
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.watch.Notices
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** One sentence takes the place of a finished agent's reply, but only while that very notification still shows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SummaryTest {
    private val phone = Phone()
    private val app = phone.app
    private val graph = phone.graph
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> })
    private val shade = app.getSystemService(NotificationManager::class.java)
    private val reply = "## Done\n\nFixed the empty-password crash in `LoginValidator.kt` and added a test.\n\nNot pushed."

    private fun alert(at: Long) = Alert("id$at", "stand-in", "t", Phase.Completed, "Login", "Shop", ended)
    private val ended = System.currentTimeMillis() / 1000 * 1000

    private val shown get() = shade.activeNotifications.singleOrNull { it.tag == "stand-in/t" }?.notification
    private val Notification.said get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    private suspend fun waitFor(text: String) {
        repeat(200) {
            if (shown?.said?.contains(text) == true) return
            delay(10)
        }
        throw AssertionError("shows ${shown?.said}")
    }

    @Test
    fun `the reply is shown at once and one sentence replaces it silently`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val mac = StandInMac()
        mac.turn("t", "completed", ended, reply)
        val host = phone.join(mac)
        var asked = ""
        var sentence = CompletableDeferred<String?>()
        val notices = Notices(app, graph) { _, whole -> asked = whole; sentence.await() }.also { it.makeChannels() }

        val first = scope.async { notices.post(host, alert(1)) }
        waitFor("Fixed the empty-password crash")
        assertEquals("the whole reply is what the sentence is made of", reply, asked)
        val actions = shown!!.actions.map { it.title.toString() }
        sentence.complete("Fixed the login crash; tests pass, not pushed.")
        first.await()
        assertEquals("Fixed the login crash; tests pass, not pushed.", shown!!.said)
        assertEquals("the buttons stay", actions, shown!!.actions.map { it.title.toString() })
        assertTrue("without a sound", shown!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)

        // Swiped away while the sentence was written: it does not come back.
        sentence = CompletableDeferred()
        val second = scope.async { notices.post(host, alert(2)) }
        waitFor("Fixed the empty-password crash")
        notices.clear("stand-in", "t")
        sentence.complete("Too late.")
        second.await()
        assertNull(shown)

        // Followed by a newer one: the older sentence does not touch it.
        sentence = CompletableDeferred()
        val old = sentence
        val third = scope.async { notices.post(host, alert(3)) }
        waitFor("Fixed the empty-password crash")
        sentence = CompletableDeferred<String?>().also { it.complete(null) }
        notices.post(host, alert(4))
        old.complete("About the turn before.")
        third.await()
        assertTrue("no sentence, so the reply stays: ${shown!!.said}", "Fixed the empty-password crash" in shown!!.said)
    }
}
