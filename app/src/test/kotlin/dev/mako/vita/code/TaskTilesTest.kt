package dev.mako.vita.code

import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.system.NewThreadTile
import dev.mako.vita.code.system.SpeakThreadTile
import dev.mako.vita.code.watch.Notices
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The tiles in Android's Quick Settings. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class TaskTilesTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Test fun `settings name the tiles that the app has`() {
        // Settings know them by name only, since they live in the app.
        for (name in listOf("dev.mako.vita.code.system.NewThreadTile", "dev.mako.vita.code.system.SpeakThreadTile")) {
            val service = app.packageManager.getServiceInfo(ComponentName(app, name), PackageManager.GET_META_DATA)
            assertEquals("only Android may use it", android.Manifest.permission.BIND_QUICK_SETTINGS_TILE, service.permission)
            assertTrue(service.exported)
            assertTrue("it has a sign and a name", service.iconResource != 0 && service.loadLabel(app.packageManager).isNotBlank())
            assertTrue(TileService::class.java.isAssignableFrom(Class.forName(name)))
        }
    }

    private fun touch(kind: Class<out NewThreadTile>, locked: Boolean): String? {
        val tile = Robolectric.buildService(kind).create().get()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(locked)
        (shadowOf(tile) as org.robolectric.shadows.ShadowTileService).setLocked(locked)
        tile.onStartListening()
        assertEquals(Tile.STATE_INACTIVE, tile.qsTile.state)
        tile.onClick()
        return shadowOf(app).nextStartedActivity?.dataString
    }

    @Test fun `a touch opens the message box`() {
        assertEquals("vitacode://new", touch(NewThreadTile::class.java, locked = false))
        assertEquals("vitacode://new", touch(SpeakThreadTile::class.java, locked = false))
    }

    @Test fun `on a locked phone the start is left to Android, which asks for the unlock`() {
        assertEquals("vitacode://new", touch(NewThreadTile::class.java, locked = true))
    }
}

/** Whoever has quietened the alerts of the app before keeps that for the finished ones, which have a channel of their own now. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33], application = android.app.Application::class)
class FinishedChannelTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After fun end() = scope.cancel()

    @Test fun `finished tasks start with what was chosen for all alerts, once`() {
        val shade = app.getSystemService(NotificationManager::class.java)
        // The app before had one channel, and somebody has silenced it.
        shade.createNotificationChannel(NotificationChannel("agent-alerts", "Alerts", NotificationManager.IMPORTANCE_LOW).apply { setSound(null, null); enableVibration(false) })
        val notices = Notices(app, Graph(app, scope))
        notices.makeChannels()
        val finished = shade.getNotificationChannel("agent-finished")
        assertEquals(NotificationManager.IMPORTANCE_LOW, finished.importance)
        assertNull(finished.sound)
        assertEquals(false, finished.shouldVibrate())
        finished.importance = NotificationManager.IMPORTANCE_DEFAULT
        shade.createNotificationChannel(finished)
        notices.makeChannels()
        assertTrue("both are there", shade.getNotificationChannel("agent-alerts") != null && shade.getNotificationChannel("agent-finished") != null)
    }
}
