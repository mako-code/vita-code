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
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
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
    private val mac = StandInMac()

    @After fun close() {
        scope.cancel()
        try { phone.end() } finally { mac.close() }
    }

    private val shown get() = shade.activeNotifications.singleOrNull { it.tag == "stand-in/t" }?.notification
    private val Notification.said get() = extras.getCharSequence(Notification.EXTRA_TEXT).toString()

    /** One request for a sentence about [reply]. Each has an answer of its own, so none can take that of another. */
    private class Asked(val reply: String) { val sentence = CompletableDeferred<String?>() }

    private val requests = Channel<Asked>(Channel.UNLIMITED)

    /** The next request. A sentence is asked for only once the reply is out, so by then the shade has to show it. */
    private suspend fun asked(): Asked = withTimeout(10_000) { requests.receive() }.also {
        assertEquals("the whole reply is what the sentence is made of", reply, it.reply)
        assertTrue("the reply is out first: ${shown?.said}", shown?.said?.contains("Fixed the empty-password crash") == true)
    }

    @Test
    fun `the reply is shown at once and one sentence replaces it silently`() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        mac.turn("t", "completed", ended, reply)
        val host = phone.join(mac)
        val notices = Notices(app, graph) { _, whole -> Asked(whole).also { requests.send(it) }.sentence.await() }.also { it.makeChannels() }

        val first = scope.async { notices.post(host, alert(1)) }
        val one = asked()
        val actions = shown!!.actions.map { it.title.toString() }
        one.sentence.complete("Fixed the login crash; tests pass, not pushed.")
        first.await()
        assertEquals("Fixed the login crash; tests pass, not pushed.", shown!!.said)
        assertEquals("the buttons stay", actions, shown!!.actions.map { it.title.toString() })
        assertTrue("without a sound", shown!!.flags and Notification.FLAG_ONLY_ALERT_ONCE != 0)

        // Swiped away while the sentence was written: it does not come back.
        val second = scope.async { notices.post(host, alert(2)) }
        val late = asked()
        notices.clear("stand-in", "t")
        assertNull(shown)
        late.sentence.complete("Too late.")
        second.await()
        assertNull(shown)

        // Followed by a newer one: the older sentence does not touch it.
        val third = scope.async { notices.post(host, alert(3)) }
        val old = asked()
        val fourth = scope.async { notices.post(host, alert(4)) }
        val new = asked()
        old.sentence.complete("About the turn before.")
        third.await()
        assertTrue("the older sentence stays away: ${shown!!.said}", "Fixed the empty-password crash" in shown!!.said)
        new.sentence.complete(null)
        fourth.await()
        assertTrue("no sentence, so the reply stays: ${shown!!.said}", "Fixed the empty-password crash" in shown!!.said)
    }
}
