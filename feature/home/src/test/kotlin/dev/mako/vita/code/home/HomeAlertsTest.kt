package dev.mako.vita.code.home

import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.ThreadAlerts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.threadKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1050dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeAlertsTest {
    @Test
    fun `the phone remembers just this thread until alerts are restored`() = StandInMac().use { mac ->
        mac.thread("a", """{"title":"Build the report"}""")
        mac.thread("b", """{"title":"Review totals"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val pref = DevicePrefs.threadAlerts
            val key = threadKey(mac.id, "a")
            stage.until("both") { stage.sees("Review totals") }
            fun options() {
                stage.watch(600)
                stage.menu("Build the report")
                stage.press("Alerts")
                stage.watch(500)
            }
            options()
            stage.triage("alerts")
            stage.press("None")
            stage.until("muted") { stage.sees("Alerts off") }
            stage.triage("muted")
            assertEquals(mapOf(key to ThreadAlerts.None), stage.graph.prefs[pref])
            options()
            stage.press("Only when it needs you")
            stage.until("questions only") { stage.graph.prefs[pref][key] == ThreadAlerts.Needed }
            assertFalse(ThreadAlerts.Needed.allows(false))
            options()
            stage.press("All")
            stage.until("restored") { stage.graph.prefs[pref].isEmpty() && !stage.sees("Only when it needs you") }
        }
    }
}
