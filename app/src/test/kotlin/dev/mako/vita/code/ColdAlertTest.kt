package dev.mako.vita.code

import android.Manifest
import android.app.NotificationManager
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** An alert is touched after Android has ended the screens. Only the address in it is left. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ColdAlertTest {
    @Test
    fun `an alert starts the app on its thread`() = StandInMac().use { mac ->
        mac.thread("a", """{"title":"Task a","status":"running","activeRunId":"r1","activityRunStatus":"running"}""")
        with(Phone()) {
            join(mac)
            // The same steps as Phone.recreate(), with the alert's address in place of the app's icon.
            val screen = Phone::class.java.getDeclaredField("controller").apply { isAccessible = true }
            (screen.get(this) as ActivityController<*>).pause().stop().destroy()
            screen.set(this, Robolectric.buildActivity(MainActivity::class.java, view("vitacode://threads/${mac.id}/a")).setup())
            turn(300)
            until("the thread") { app.watch.openThread == mac.id to "a" }
            end()
        }
    }
}

/** On its own, since only the first phone of a process draws anything. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class AlertDoorTest {
    @Test
    fun `an alert opens its thread, also over another page`() = StandInMac().use { mac ->
        val shade = RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)
        fun alert(thread: String) = shade.activeNotifications.firstOrNull { it.tag == "${mac.id}/$thread" }?.notification
        fun target(thread: String) = shadowOf(alert(thread)!!.contentIntent).savedIntent
        mac.asking("a", null)
        mac.asking("b", null)
        with(Phone()) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            graph.prefs[AlertPrefs.alerts] = true
            join(mac)
            leave()
            mac.asking("a", "q1", mapOf("q1" to "Run npm test?"))
            mac.asking("b", "q2", mapOf("q2" to "Push to main?"))
            until("both ask") { alert("a") != null && alert("b") != null }
            val toA = target("a")
            val toB = target("b")
            come()
            // Android tells the process that a screen is back. The one played here does not after a restart.
            app.watch.inFront = true
            follow("vitacode://settings")
            receive(toB)
            until("thread b") { app.watch.openThread == mac.id to "b" }
            until("its alert is gone") { alert("b") == null }
            assertNotNull("the other one stays", alert("a"))
            receive(toA)
            until("thread a") { app.watch.openThread == mac.id to "a" }
            until("nothing is left to tell") { alert("a") == null }
            end()
        }
    }
}

/** On its own for the same reason. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class UnseenAlertTest {
    @Test
    fun `whoever comes back for something else leaves the alert of the chat that was open last`() = StandInMac().use { mac ->
        val shade = RuntimeEnvironment.getApplication().getSystemService(NotificationManager::class.java)
        fun alert(thread: String) = shade.activeNotifications.firstOrNull { it.tag == "${mac.id}/$thread" }?.notification
        mac.asking("a", null)
        mac.asking("b", null)
        with(Phone()) {
            shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
            graph.prefs[AlertPrefs.alerts] = true
            join(mac)
            fun open(thread: String) = until("thread $thread") { app.watch.openThread == mac.id to thread }
            follow("vitacode://threads/${mac.id}/a"); open("a")
            leave()
            mac.asking("a", "q1", mapOf("q1" to "Run npm test?"))
            mac.asking("b", "q2", mapOf("q2" to "Push to main?"))
            until("both ask") { alert("a") != null && alert("b") != null }
            come(shadowOf(alert("b")!!.contentIntent).savedIntent)
            open("b")
            until("its alert is gone") { alert("b") == null }
            turn(500)
            assertNotNull("nobody has seen the other one", alert("a"))

            // Back in the app without a link, the chat in front has been seen.
            follow("vitacode://threads/${mac.id}/a"); open("a")
            until("read") { alert("a") == null }
            leave()
            mac.asking("a", "q3", mapOf("q3" to "Run npm build?"))
            until("it asks again") { alert("a") != null }
            come()
            until("seen in the chat") { alert("a") == null }

            // Swiped away, and opened from its icon: that shows the lists.
            leave()
            mac.asking("a", "q4", mapOf("q4" to "Run npm start?"))
            until("it asks once more") { alert("a") != null }
            recreate()
            app.watch.inFront = true
            turn(800)
            assertNotNull("the lists do not show what it asks", alert("a"))
            end()
        }
    }
}
