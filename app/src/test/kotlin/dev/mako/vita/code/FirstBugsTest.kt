package dev.mako.vita.code

import android.Manifest
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.connect.R as ConnectR
import dev.mako.vita.code.first.NoticesPage
import dev.mako.vita.code.first.rememberFirstLight
import dev.mako.vita.code.settings.R as SettingsR
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.theme.VitaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w891dp-h411dp-land-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstBugsTest {
    private fun Phone.showNotices(modifier: Modifier = Modifier, replay: Boolean = false, onDone: () -> Unit) {
        activity.setContent {
            CompositionLocalProvider(LocalGraph provides graph) {
                VitaTheme(graph.prefs) {
                    Box(modifier) { NoticesPage(rememberFirstLight(false), replay, onDone = onDone) }
                }
            }
        }
        turn(500)
    }

    @Test
    fun `the notification question and its last button are reachable in split screen`() = withTestPhone {
        var done = false
        shadowOf(activity.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        showNotices(Modifier.height(180.dp)) { done = true }
        assertTrue(places(activity.getString(R.string.first_notices)).isNotEmpty())
        assertTrue(hears(activity.getString(ConnectR.string.connect_held_back)))
        views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
            .firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollBy)?.action }(0f, 10_000f)
        turn(900)
        val later = activity.getString(R.string.first_not_now)
        assertTrue(places(activity.getString(ConnectR.string.connect_open_android)).isNotEmpty())
        assertTrue(places(later).isNotEmpty())
        tap(later)
        assertTrue(done)
        assertFalse(graph.prefs[AlertPrefs.alerts] || graph.prefs[AlertPrefs.quiet])
    }

    @Test
    fun `replay waits for Android to allow notifications and for the user to save`() = withTestPhone {
        val manager = shadowOf(activity.getSystemService(NotificationManager::class.java))
        manager.setNotificationsEnabled(false)
        graph.prefs[AlertPrefs.alerts] = true
        var done = false
        showNotices(replay = true) { done = true }
        val save = activity.getString(SettingsR.string.settings_save)
        assertFalse(hears(save))
        tap(activity.getString(R.string.first_notices_done))
        tap(activity.getString(ConnectR.string.connect_open_android))
        val settings = shadowOf(activity).nextStartedActivity
        assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, settings.action)
        assertEquals(app.packageName, settings.getStringExtra(Settings.EXTRA_APP_PACKAGE))
        leave()
        manager.setNotificationsEnabled(true)
        come()
        assertTrue(hears(save))
        assertFalse(hears(activity.getString(ConnectR.string.connect_held_back)))
        assertFalse(done || graph.prefs[AlertPrefs.onlyWhenNeeded])
        tap(save)
        assertTrue(done && graph.prefs[AlertPrefs.onlyWhenNeeded])
    }

    @Test fun `ongoing activity can be enabled without routine completion or approval alerts`() = withTestPhone {
        shadowOf(activity.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        var done = false
        showNotices { done = true }
        tap(word(R.string.first_notices_needed))
        tap(word(R.string.first_notices_done))
        assertTrue("failure alerts remain", hears(word(ConnectR.string.connect_when_done_about)))
        tap(word(R.string.first_notices_on))
        val prefs = graph.prefs
        assertTrue(done && prefs[AlertPrefs.alerts] && prefs[AlertPrefs.ongoing])
        assertTrue(prefs[AlertPrefs.onlyWhenNeeded])
        assertFalse(prefs[AlertPrefs.whenNeeded])
    }

    @Test fun `the failure only option is explicit before requesting permission`() = withTestPhone {
        shadowOf(activity.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        var done = false
        showNotices { done = true }
        tap(word(R.string.first_notices_needed))
        tap(word(R.string.first_notices_done))
        tap(word(ConnectR.string.connect_ongoing))
        val prefs = graph.prefs
        assertFalse(prefs[AlertPrefs.alerts] || done)
        tap(word(R.string.first_notices_failures))
        assertTrue(done && prefs[AlertPrefs.alerts] && prefs[AlertPrefs.onlyWhenNeeded])
        assertFalse(prefs[AlertPrefs.whenNeeded] || prefs[AlertPrefs.ongoing])
    }

    @Test fun `the alert setup saves completion, quiet hours and background choices only after confirmation`() = withTestPhone {
        shadowOf(activity.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        var done = false
        showNotices { done = true }
        val prefs = graph.prefs
        tap(word(ConnectR.string.connect_main_session))
        tap(word(ConnectR.string.connect_ongoing))
        tap(word(ConnectR.string.connect_picture))
        tap(word(ConnectR.string.connect_always))
        assertFalse(done || prefs[AlertPrefs.alerts] || prefs[AlertPrefs.mainSession] || prefs[AlertPrefs.quiet])
        assertTrue(prefs[AlertPrefs.ongoing] && prefs[AlertPrefs.picture] && prefs[AlertPrefs.keep] == Keep.WhileWorking)
        tap(word(R.string.first_notices_on))
        assertTrue(done && prefs[AlertPrefs.alerts] && prefs[AlertPrefs.mainSession] && prefs[AlertPrefs.quiet])
        assertFalse(prefs[AlertPrefs.ongoing] || prefs[AlertPrefs.picture])
        assertEquals(Keep.Always, prefs[AlertPrefs.keep])
    }

    @Test @Config(sdk = [33])
    fun `turning off alerts in replay needs no Android permission and preserves alert choices`() = withTestPhone {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val prefs = graph.prefs
        prefs[AlertPrefs.alerts] = true
        prefs[AlertPrefs.mainSession] = true
        var done = false
        showNotices(replay = true) { done = true }
        tap(word(ConnectR.string.connect_alerts))
        assertTrue(prefs[AlertPrefs.alerts])
        tap(word(SettingsR.string.settings_save))
        assertTrue(done && prefs[AlertPrefs.mainSession])
        assertFalse(prefs[AlertPrefs.alerts])
        assertEquals(null, shadowOf(activity).lastRequestedPermission)
    }

    @Test @Config(sdk = [33])
    fun `denying the permission during replay leaves the saved choices alone`() = withTestPhone {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        graph.prefs[AlertPrefs.alerts] = true
        var done = false
        showNotices(replay = true) { done = true }
        tap(activity.getString(R.string.first_notices_done))
        tap(activity.getString(R.string.first_notices_on))
        val request = shadowOf(activity).lastRequestedPermission
        assertEquals(Manifest.permission.POST_NOTIFICATIONS, request.requestedPermissions.single())
        activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
        turn()
        assertTrue(hears(activity.getString(ConnectR.string.connect_held_back)))
        assertFalse(done)
        tap(activity.getString(R.string.first_not_now))
        assertTrue(done && graph.prefs[AlertPrefs.alerts])
        assertFalse(graph.prefs[AlertPrefs.onlyWhenNeeded])
    }
}
