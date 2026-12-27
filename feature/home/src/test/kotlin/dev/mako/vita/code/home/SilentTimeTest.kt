package dev.mako.vita.code.home

import android.provider.Settings
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS")
class SilentTimeTest {
    @Test
    fun `an earlier day has the phone's own 12 or 24 hour clock`() {
        val app = RuntimeEnvironment.getApplication()
        Language.start(app, Prefs(File(app.filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))
        val since = LocalDateTime.of(2026, 12, 3, 21, 5).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun said(hours: Int): String {
            Settings.System.putString(app.contentResolver, Settings.System.TIME_12_24, "$hours")
            return silentSince(app, since).replace(Regex("\\s"), " ")
        }
        assertEquals("12/3/26, 21:05", said(24))
        assertEquals("12/3/26, 9:05 PM", said(12))
    }
}
