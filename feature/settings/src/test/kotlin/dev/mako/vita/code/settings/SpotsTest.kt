package dev.mako.vita.code.settings

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.ThreadRowLayout
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SpotsTest {
    /** A setting that is listed but has no row would be found by the search and lead nowhere. */
    @Test
    fun `every setting is reached at its row`() {
        var aim by mutableStateOf(Aim(Spot.entries.first()))
        val page = StrandPage(prepare = { settledMac(cleanup = true); prefs[DevicePrefs.threadRowLayout] = ThreadRowLayout.Default.stored(); PushOffer.of(this).let { it.desk.value = StandInDesk(it) } }) { key(aim) { CompositionLocalProvider(LocalAim provides aim) { NamedPage(aim.spot.page + if (aim.spot.page == SettingsPages.Computer) "mac" else "", "mac") {} } } }
        page.ready()
        val lost = Spot.entries.filter { spot ->
            aim = Aim(spot)
            var tries = 0
            while (!aim.found && tries++ < 12) page.turn(4)
            !aim.found
        }
        page.end()
        // Which computer steps in is only a question where there are two, and it links with others only when they answer.
        assertEquals(listOf(Spot.MachineLinked, Spot.HelpOtherwise), lost)
    }

    @Test
    fun `links of earlier pages lead to the rows that took their place`() {
        val rows = mapOf(
            "worktrees" to Spot.Workspace, "navigation-tabs" to Spot.PullsTab, "project-grouping" to Spot.Grouping, "keyboard" to Spot.ReturnKey, "follow-ups" to Spot.FollowUp, "microphone" to Spot.Microphones,
            "threads" to Spot.Permissions, "new-threads" to Spot.Permissions, "thread-preferences" to Spot.Permissions, "agent-behavior" to Spot.Permissions, "maintenance" to Spot.Scope, "language" to Spot.Chosen,
        )
        for ((link, spot) in rows) assertEquals(link, spot to spot.page, SettingsPages.spot(link) to SettingsPages.named(link))
        for (link in listOf("general", "organization", "thread-rows", "thread-list")) assertEquals(link, SettingsPages.ThreadList, SettingsPages.named(link))
    }

    @Test
    fun `a row is found on the page it is on now, whatever page a link names`() {
        assertEquals(SettingsPages.Appearance, SettingsPages.named(Spot.CodeSize.link))
        assertEquals(SettingsPages.Agents, SettingsPages.named("threads#Permissions"))
        assertEquals(SettingsPages.ThreadList, SettingsPages.named("threads#SettleMerged"))
        assertEquals(Spot.Reports, SettingsPages.spot("maintenance#Feedback"))
        assertEquals("one computer stays that computer", "environments/mac", SettingsPages.named("environments/mac#MachinePin"))
        assertEquals("a name nobody knows does not hide its page", SettingsPages.Chat, SettingsPages.named("chat#Gone"))
    }
}
