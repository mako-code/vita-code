package dev.mako.vita.code.settings

import android.Manifest
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h1400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RelayPageBugsTest {
    @Test fun `a blocked camera leads to the app settings`() {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.CAMERA)
        lateinit var activity: ComponentActivity
        val page = StrandPage {
            activity = LocalActivity.current as ComponentActivity
            RelayPage(null, null)
        }
        try {
            page.ready()
            page.press("Scan code")
            page.turn(5)
            val request = shadowOf(activity).lastRequestedPermission
            activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
            page.turn(20)
            page.press("Open settings")
            val intent = shadowOf(activity).nextStartedActivity
            assertEquals(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, intent.action)
            assertEquals("package:${activity.packageName}", intent.dataString)
        } finally {
            page.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h1400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RelayScanBugsTest {
    @Test fun `a wrong code pauses reading and a relay code still works afterwards`() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
        var reading = false
        lateinit var scan: (String) -> Unit
        val page = StrandPage {
            RelayPage(null, null) { active, _, _, read -> reading = active; scan = read }
        }
        try {
            page.ready()
            page.press("Scan code")
            page.turn(10)
            scan("vitacode://settings")
            page.turn(10)
            assertFalse(reading)
            assertTrue(page.says("That code isn’t right."))
            page.turn(40)
            assertTrue(reading)
            assertFalse(page.says("That code isn’t right."))
            scan("https://relay.example.com")
            page.turn(10)
            assertTrue(page.says("Scan code"))
        } finally {
            page.end()
        }
    }
}
