package dev.mako.vita.code.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.ShellCache
import dev.mako.vita.code.data.SwipeAction
import dev.mako.vita.code.data.SwipeActions
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.data.WritingHelp
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Whoever reads the name of a setting on its page finds it by typing that name. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h5200dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchTest {
    /** Names that stand in a row and are no settings, and why nobody looks for them here. */
    private val exceptions = mapOf(
        "Tower Mac" to "a computer, which the list itself finds by its name",
        "Move the checkout to the new payment service" to "a sample", "Why does the search test fail on Tuesdays?" to "a sample", "Add dark mode to the emails" to "a sample",
        "Claude" to "an account", "Codex" to "an account",
        "Runs on Tower Mac, with your account" to "describes the selected computer", "No computer can help now" to "says how it is", "Not yet" to "says how it is",
        "Couldn’t look for code hosts" to "says what failed", "Couldn’t check the MCP servers" to "says what failed", "Couldn’t read your agents’ settings" to "says what failed",
        "Add a computer" to "a page", "Tour" to "goes somewhere else",
        "Laptop" to "a computer", "Off" to "a choice", "Local network" to "a way to a computer", "Tailscale" to "a way to a computer", "Check again" to "belongs to the rows above it", "Dismiss" to "puts the note above it away",
        "Remove this color" to "belongs to the colors above it",
        "Show all places" to "takes back what the rows above it say", "Reset the layout" to "takes back what the rows above it say", "Reset swipes" to "takes back what the rows above it say",
        "Back to its natural shape" to "takes back what the rows above it say",
    )

    private fun Graph.everything() {
        settledMac(cleanup = true)
        prefs[DevicePrefs.writingHelp] = WritingHelp(on = true).let { help -> dev.mako.vita.code.data.SmartFeature.entries.fold(help) { all, feature -> all.with(feature) { it.copy(on = true) } } }
        prefs[DevicePrefs.dictation] = true
        // What only shows once something else is set.
        prefs[DevicePrefs.hiddenTabs] = setOf(HomeTab.Issues)
        prefs[DevicePrefs.swipeActions] = SwipeActions().withFull(SwipeAction.Pin)
        prefs[DevicePrefs.threadRowLayout] = ThreadRowLayout.Default.copy(sameHeight = !ThreadRowLayout.Default.sameHeight).stored()
        prefs[WavePrefs.waves] = WaveSettings(WaveChoice(WaveSet.Own, height = 16))
    }

    /** The names of all rows, by the type that only they have. */
    private fun StrandPage.names(): List<String> {
        val nodes = semantics.semanticsOwner.getAllSemanticsNodes(false).filter { it.layoutInfo.isPlaced }
        fun style(node: androidx.compose.ui.semantics.SemanticsNode) = ArrayList<TextLayoutResult>().also { node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(it) }.firstOrNull()?.layoutInput?.style
        return nodes.filter { node -> style(node)?.let { it.fontSize.value == 16f && (it.fontWeight?.weight ?: 400) == 500 } == true }.map { it.config[SemanticsProperties.Text].joinToString("") { text -> text.text } }.distinct()
    }

    @Test
    fun `every name on a page is found`() {
        var link by mutableStateOf(SettingsPages.Appearance)
        val page = StrandPage(prepare = { everything() }) { androidx.compose.runtime.key(link) { Settings(link) } }
        page.ready()
        val state = SettingsScope.of(page.graph).state.value
        val text = page.root.resources
        val index = SettingsIndex(state, text, text, page.graph.prefs[DevicePrefs.writingHelp], aloud = true, updates = true)
        // Storage only offers clearing actions for data actually on this phone.
        ShellCache.folder(page.root.context).apply { mkdirs() }.resolve("mac.json").writeText("{}")
        PictureFiles.copies(page.root.context).apply { mkdirs() }.resolve("sample.png").writeBytes(byteArrayOf(1))
        val lost = ArrayList<String>()
        val advanced = Spot.entries.filter { it.section == Advanced }.map { it.link }
        for (next in Spot.entries.map { it.page }.distinct() - SettingsPages.Computer - SettingsPages.Usage + advanced + listOf("environments/mac", SettingsPages.Storage, SettingsPages.HelpEach)) {
            link = next
            page.ready()
            if (next == SettingsPages.Storage) {
                val deadline = System.nanoTime() + 5_000_000_000L
                while (text.getString(R.string.settings_storage_clear_all) !in page.names() && System.nanoTime() < deadline) page.turn(2)
                org.junit.Assert.assertTrue(text.getString(R.string.settings_storage_clear_all) in page.names())
            }
            val names = page.names()
            // The tasks of a made-up computer never come.
            if (names.isEmpty() && next != SettingsPages.Tasks) lost += "$next shows nothing"
            for (name in names) {
                if (name in exceptions) continue
                val result = index.search(name)
                if (result.spots.isEmpty() && result.pages.isEmpty() && result.machines.isEmpty() && !result.updates) lost += "$next: $name"
            }
        }
        page.end()
        assertEquals(lost.joinToString("\n"), 0, lost.size)
    }

    @Test
    fun `what is found opens its page at that row`() {
        for (spot in listOf(Spot.HelpPace, Spot.RowSpace, Spot.AloudSample, Spot.ClaudeAdd)) {
            assertEquals(spot, SettingsPages.spot(spot.link))
            val page = StrandPage(prepare = { everything() }) { Settings(spot.link) }
            page.ready(); page.turn(20)
            assertEquals("$spot is on its page", true, page.root.resources.getString(spot.title) in page.names())
            page.end()
        }
    }
}
