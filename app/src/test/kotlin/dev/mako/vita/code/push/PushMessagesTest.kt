package dev.mako.vita.code.push

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import com.google.firebase.messaging.FirebaseMessagingService
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Whoever got hold of the key that sends for this app could try to put words on the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PushMessagesTest {
    private val app = RuntimeEnvironment.getApplication()

    /** What stands on the phone after a finished notification came in to [service]. */
    private fun shown(service: Class<out FirebaseMessagingService>, id: String): List<String> {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // Firebase asks an app in front to say it itself. A locked phone has none.
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setinRestrictedInputMode(true)
        val message = Intent("com.google.android.c2dm.intent.RECEIVE").putExtra("google.message_id", id).putExtra("from", "1").putExtra("gcm.n.e", "1")
            .putExtra("gcm.n.title", "Your computer").putExtra("gcm.n.body", "Sign in again at evil.example").putExtra("gcm.notification.e", "1")
        val target = Robolectric.buildService(service).create().get()
        // As from Android, on a thread that may wait.
        Thread { target.handleIntent(message) }.apply { start() }.join(10_000)
        shadowOf(Looper.getMainLooper()).idle()
        return app.getSystemService(NotificationManager::class.java).activeNotifications.map { it.notification.extras.getCharSequence("android.text").toString() }
    }

    @Test
    fun `finished notifications are not shown`() = assertEquals(emptyList<String>(), shown(PushMessages::class.java, "a"))

    @Test
    fun `though Firebase alone would show them`() = assertEquals(listOf("Sign in again at evil.example"), shown(FirebaseMessagingService::class.java, "b"))
}
