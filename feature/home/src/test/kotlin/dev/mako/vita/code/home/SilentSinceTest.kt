package dev.mako.vita.code.home

import dev.mako.vita.code.testing.StandInMac
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class SilentSinceTest {
    @Test
    fun `a computer is silent since its line dropped, not since Home was last seen`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"Errand one"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("the list") { stage.sees("Errand one") }
            stage.frame.covered = true
            stage.watch(2_500)
            val left = System.currentTimeMillis()
            mac.away = true
            stage.until("the computer is gone") { !stage.online }
            stage.watch(300)
            val noted = stage.graph.prefs[HomePrefs.lastOnline][mac.id] ?: 0
            assertTrue("${left - noted} ms too early", noted >= left)
        }
    }
}
