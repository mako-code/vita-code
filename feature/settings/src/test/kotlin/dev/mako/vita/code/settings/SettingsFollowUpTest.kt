package dev.mako.vita.code.settings

import dev.mako.vita.code.data.UsageStore
import dev.mako.vita.code.data.UsageAsk
import dev.mako.vita.code.data.MachineUsage
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.RuntimeModeChoice
import dev.mako.vita.protocol.ServerPolicy
import java.time.LocalDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What Settings, Usage and Updates say when something failed, is limited or is out of date. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2000dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsFollowUpTest {
    @Before fun nowhere() {
        Nowhere.opened.clear()
        Nowhere.backs = 0
    }

    private class StandInUpdates(state: AppUpdateState) : AppUpdates {
        var seen = 0
        override val state = MutableStateFlow(state)
        override fun check() = Unit
        override fun download() = Unit
        override fun install() = Unit
        override fun confirmed(intent: Intent, launched: Boolean) = Unit
        override fun seen() {
            seen++
            state.value = state.value.copy(updated = false)
        }
    }

    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun SemanticsNode.state() = config.getOrNull(SemanticsProperties.StateDescription)
    private fun StrandPage.named(name: String) = nodes().first { name in it.texts() }
    private fun StrandPage.click(node: SemanticsNode) {
        node.config[SemanticsActions.OnClick].action!!()
        turn(30)
    }

    @Test
    fun `usage says when a refresh failed, and stops once the numbers are read again`() = StandInMac().use { mac ->
        mac.answers["server.refreshProviders"] = { json("{}") }
        mac.answers["server.getUsageSummary"] = { throw Refusal("UsageError", "The files cannot be read") }
        lateinit var host: EnvironmentConnection
        fun read() = MachineUsage(
            summary(mac.id, listOf(bucket(LocalDate.now().toString(), "claude", "claude-opus-5-6", "/Users/sam/.claude/projects", 50))),
            UsageAsk.Recent.window(), readAt = System.currentTimeMillis(),
        )
        val page = StrandPage(prepare = {
            host = follows(mac)
            UsageStore.of(this).set("_answers", mapOf((mac.id to UsageAsk.Recent) to read()))
        }) { Usage() }
        try {
            val stale = page.root.resources.getString(R.string.settings_limits_stale, StandInMac.Label)
            val store = UsageStore.of(page.graph)
            page.ready()
            assertFalse("${page.spoken()}", page.says(stale))
            runBlocking { store.load(host, UsageAsk.Recent, force = true) }
            page.await("the old numbers are called old") { page.says(stale) }
            store.set("_answers", store.answers.value + ((mac.id to UsageAsk.Recent) to read()))
            page.await("the new ones are not") { !page.says(stale) }
        } finally {
            page.end()
        }
    }

    @Test
    fun `limits that could not be checked again are said on the main page of usage`() {
        // Nothing answers behind these computers, so the check that the page makes by itself fails.
        val page = StrandPage(prepare = { office() }) { Usage() }
        try {
            page.ready()
            page.await("a notice that names both") { page.says(page.root.resources.getString(R.string.settings_limits_stale, listed(listOf("Tower Mac", "Studio")))) }
            assertTrue("the numbers stay", page.says("% left"))
        } finally {
            page.end()
        }
    }

    @Test @Config(sdk = [35], qualifiers = "en-rUS-w1000dp-h800dp-mdpi")
    fun `beside a page, Back clears the search first and then leaves`() {
        val page = StrandPage(prepare = { twoComputers() }) { Settings(null) }
        try {
            page.ready()
            fun field() = page.nodes().first { SemanticsActions.SetText in it.config }
            fun typed() = field().config.getOrNull(SemanticsProperties.EditableText)?.text.orEmpty()
            field().config[SemanticsActions.SetText].action!!(AnnotatedString("quiet hours"))
            page.turn(30)
            assertEquals("quiet hours", typed())
            page.back()
            assertEquals("", typed())
            assertEquals("it is still there", 0, Nowhere.backs)
            page.back()
            assertEquals(1, Nowhere.backs)
        } finally {
            page.end()
        }
    }

    @Test
    fun `a limit that leaves one choice names the organization, and the row is disabled`() {
        val page = StrandPage(prepare = {
            settledMac()
            val mac = environments.connections.value!!.single()
            val config = mac.config.value!!
            mac.set("_config", config.copy(
                settings = JsonObject(config.settings + json("""{"defaultRuntimeMode":"approval-required"}""")),
                policy = ServerPolicy("Acme", null, emptyList(), json("""{"maxRuntimeMode":"approval-required"}""")),
            ))
        }) { Settings(SettingsPages.Agents) }
        try {
            page.ready()
            val row = page.named("What agents may do")
            assertTrue("${row.texts()}", row.texts().any { "Acme" in it })
            assertEquals(RuntimeModeChoice.of("approval-required").label, row.state())
            assertTrue("TalkBack says that it cannot be changed", SemanticsProperties.Disabled in row.config)
            assertFalse(SemanticsActions.OnClick in row.config)
        } finally {
            page.end()
        }
    }

    private fun neverChecked(words: String) {
        val updates = StandInUpdates(AppUpdateState("1.0.0"))
        val page = StrandPage { CompositionLocalProvider(LocalUpdates provides updates) { UpdatesPage {} } }
        try {
            page.ready()
            assertEquals(words, page.named(page.root.resources.getString(R.string.vita_last_checked)).state())
        } finally {
            page.end()
        }
    }

    @Test @Config(sdk = [35], qualifiers = "ja-w411dp-h891dp-mdpi")
    fun `never having checked is said in Japanese`() = neverChecked("まだ確認していません")

    @Test @Config(sdk = [35], qualifiers = "ko-w411dp-h891dp-mdpi")
    fun `never having checked is said in Korean`() = neverChecked("아직 확인 안 함")

    @Test
    fun `a newer update comes before the one that was installed`() {
        val updates = StandInUpdates(AppUpdateState("1.1.0", available = "1.2.0", updated = true, checked = true))
        val page = StrandPage { CompositionLocalProvider(LocalUpdates provides updates) { Column { UpdatesRow(chosen = false) } } }
        try {
            page.ready()
            assertEquals("Update available", page.named("Updates").state())
            updates.state.value = updates.state.value.copy(available = null)
            page.turn(10)
            assertEquals("Updated to 1.1.0", page.named("Updates").state())
            assertEquals("the row alone is not the page", 0, updates.seen)
        } finally {
            page.end()
        }
    }

    @Test
    fun `the page of updates has been seen however it was opened`() {
        val updates = StandInUpdates(AppUpdateState("1.1.0", updated = true, notes = listOf("Something new")))
        val page = StrandPage { CompositionLocalProvider(LocalUpdates provides updates) { UpdatesPage {} } }
        try {
            page.ready()
            assertEquals(1, updates.seen)
            assertTrue("what is new stays to be read", page.says("Something new"))
        } finally {
            page.end()
        }
    }

    @Test
    fun `all computers is a choice in the filter of usage, and a second tap changes nothing`() {
        val page = StrandPage(prepare = { office() }) { UsageFilter() }
        try {
            page.ready()
            val computers = UsageStore.of(page.graph).computers
            fun all() = page.named("All computers")
            assertEquals(Role.RadioButton, all().config.getOrNull(SemanticsProperties.Role))
            assertEquals(true, all().config.getOrNull(SemanticsProperties.Selected))
            assertNull("it is not on or off", all().state())
            page.click(all())
            assertNull(computers.value)
            page.click(page.named("Studio"))
            assertEquals(setOf("mac"), computers.value)
            assertNull(all().config.getOrNull(SemanticsProperties.Selected))
            page.click(all())
            assertNull(computers.value)
        } finally {
            page.end()
        }
    }

    @Test
    fun `all connected computers is a choice in the settings, and a second tap changes nothing`() {
        val page = StrandPage(prepare = { twoComputers() }) { ScopeChoices(rememberSettingsScope()) }
        try {
            page.ready()
            val scope = SettingsScope.of(page.graph)
            fun all() = page.named("All connected computers")
            assertEquals(Role.RadioButton, all().config.getOrNull(SemanticsProperties.Role))
            assertEquals(true, all().config.getOrNull(SemanticsProperties.Selected))
            page.click(all())
            assertNull(scope.state.value.selectedIds)
            page.click(page.named("Laptop"))
            page.await("one is left") { scope.state.value.selectedIds == setOf("mac") }
            page.click(all())
            page.await("all of them again") { scope.state.value.selectedIds == null }
        } finally {
            page.end()
        }
    }

    private fun costLink(part: String) {
        val list = LazyListState()
        val page = StrandPage(prepare = { office() }) { UsageContent(PaddingValues(), UsageView.Cost, list) }
        try {
            page.ready(); page.turn(30)
            val first = list.layoutInfo.visibleItemsInfo.first()
            assertEquals(part, first.key)
            assertEquals("it begins at the top of the page", 0, first.offset)
        } finally {
            page.end()
        }
    }

    @Test @Config(sdk = [35], qualifiers = "en-rUS-w1000dp-h500dp-mdpi")
    fun `an old link to the cost leads to the columns on a wide screen`() = costLink("columns")

    @Test @Config(sdk = [35], qualifiers = "en-rUS-w411dp-h500dp-mdpi")
    fun `an old link to the cost leads to what was used on a phone`() = costLink("used")

    @Test
    fun `usage is found and opened from the search while its tab is hidden`() {
        val page = StrandPage(prepare = { twoComputers(); prefs[DevicePrefs.hiddenTabs] = setOf(HomeTab.Usage) }) { Settings(null) }
        try {
            page.ready()
            page.nodes().first { SemanticsActions.SetText in it.config }.config[SemanticsActions.SetText].action!!(AnnotatedString("usage"))
            page.turn(30)
            // The switch of its tab has the same name, and a value.
            val rows = page.nodes().filter { "Usage" in it.texts() && SemanticsActions.OnClick in it.config }
            assertTrue("the switch of the tab stays", rows.any { it.state() == "Off" })
            page.click(rows.single { it.state() == null })
            assertEquals(Route.Settings(SettingsPages.Usage), Nowhere.opened.single())
        } finally {
            page.end()
        }
    }
}
