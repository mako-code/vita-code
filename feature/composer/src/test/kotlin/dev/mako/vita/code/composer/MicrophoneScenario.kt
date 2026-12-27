package dev.mako.vita.code.composer

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.window.Dialog
import org.junit.Assert.assertEquals
import org.junit.Test
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** The camera is a window of its own. */
internal class MicrophoneInWindowTest : CardTest() {
    @Test
    fun `a microphone that is refused for good is said there too`() = with(stage) {
        shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        val said = ArrayList<String>()
        show { Dialog({}) { val microphone = rememberMicrophoneAccess { message, _, _ -> said += message }; LaunchedEffect(Unit) { microphone {} } } }
        fun asked() = shadowOf(activity).lastRequestedPermission
        until("Android is asked") { asked() != null }
        activity.onRequestPermissionsResult(asked().requestCode, asked().requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED)); turn(300)
        assertEquals(listOf("Vita Code can’t use the microphone."), said)
    }
}
