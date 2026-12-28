package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

@Config(qualifiers = "w891dp-h411dp-land-420dpi")
internal class LimitCardBugsTest : StandInTest() {
    @Test
    fun `a narrow warning keeps the limit and the account above the draft`() = with(stage) {
        val account = "Shared application development team CLI"
        var opened = false
        show {
            Box(Modifier.width(260.dp)) {
                FoldsAway(true, "$account reached its limit", account, { opened = true }) {}
            }
        }
        assertTrue(whole("Usage limit reached"))
        assertTrue(place(account).top >= place("Usage limit reached").bottom)
        tap(account)
        assertTrue(opened)
    }

    @Test
    fun `a long recovery error leaves all the limit buttons reachable`() = with(stage) {
        var snoozed = false
        show {
            DockCard {
                val answering = Answering(rememberCoroutineScope(), "host")
                answering.problem = (1..30).joinToString("\n") { "Attempt $it failed" }
                LimitCard(UsageLimit("r", "2030-03-03T13:00:00Z", false, false), "Provider", true, answering, {}, { snoozed = it }) {}
            }
        }
        readCard()
        assertTrue(whole("Resume when it resets"))
        assertTrue(whole("See usage") && whole("Snooze until then"))
        tap("Snooze until then")
        assertTrue(snoozed)
    }
}
