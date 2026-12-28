package dev.mako.vita.code.settings

import android.os.LocaleList
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.protocol.RuntimeModeChoice
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Whether somebody who knows nothing of the arrangement finds a setting, and knows what a change does before it is made. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstLevelTest {
    private fun StrandPage.nodes(): List<SemanticsNode> = semantics.semanticsOwner.getAllSemanticsNodes(true).filter { it.layoutInfo.isPlaced }
    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun StrandPage.row(name: String) = nodes().firstOrNull { it.texts().firstOrNull() == name && it.config.getOrNull(SemanticsActions.OnClick) != null }
    private fun StrandPage.value(name: String) = row(name)?.config?.getOrNull(SemanticsProperties.StateDescription)
    private fun StrandPage.says(words: String) = nodes().any { node -> node.texts().any { words in it } }
    private fun StrandPage.touch(name: String) {
        checkNotNull(row(name)) { "$name is not there" }.config[SemanticsActions.OnClick].action!!()
        turn(60)
    }
    private fun open(link: String?, prepare: Graph.() -> Unit = { twoComputers() }) = StrandPage(prepare = prepare) { Settings(link) }.also { it.ready(); it.turn(30) }

    private fun allInSight(names: List<String>) {
        val page = open(null)
        page.shot("settings-index-${names.first()}")
        val rows = names.map { name -> checkNotNull(page.row(name)) { "$name is out of sight" } }
        assertTrue("the last one ends at ${rows.last().boundsInRoot.bottom} of ${page.root.height}", rows.last().boundsInRoot.bottom <= page.root.height)
        for (row in rows) assertEquals("${row.texts()} says what is in it", 2, row.texts().size)
        page.end()
    }

    @Test fun `nine entries on one screen, each with what is in it`() =
        allInSight(listOf("Computers", "Agents", "Chat", "Threads", "Helpers", "Projects and Git", "Notifications", "Appearance and language", "About"))

    @Test @Config(sdk = [35], qualifiers = "de-w360dp-h800dp-420dpi")
    fun `also on a smaller phone in German`() = allInSight(listOf("Computer", "Agenten", "Chat", "Threads", "Assistenten", "Projekte und Git", "Benachrichtigungen", "Aussehen und Sprache"))

    private fun search(page: StrandPage, words: String) {
        page.nodes().first { it.config.getOrNull(SemanticsActions.SetText) != null }.config[SemanticsActions.SetText].action!!(AnnotatedString(words))
        page.turn(30)
    }

    @Test fun `names of earlier versions still find their setting`() {
        val page = open(null)
        for ((old, now) in listOf(
            "steer" to "While the agent works", "permissions" to "What agents may do", "current checkout" to "Where agents work", "feel the answer" to "Vibrate while an answer arrives", "agent feedback" to "Problem reports to T3",
            "settle by itself" to "After merging", "working section" to "Order", "quiet hours" to "Quiet hours", "only when i" to "When an agent is done", "limits show" to "Limits show", "labs" to "Experiments", "maintenance" to "Computers", "share pull requests" to "Share pull requests",
        )) {
            search(page, old)
            assertTrue("“$old” finds “$now”", page.row(now) != null)
        }
        page.end()
    }

    @Test @Config(sdk = [35], qualifiers = "de-w411dp-h891dp-420dpi")
    fun `a German phone finds settings by German and by English words`() {
        val page = open(null)
        for (words in listOf("Was Agenten dürfen", "what agents may do", "Berechtigungen", "permissions", "ask before everything")) {
            search(page, words)
            assertTrue("“$words”", page.row("Was Agenten dürfen") != null)
        }
        page.end()
    }

    @Test fun `it says to which computers a change goes, and that they differ`() {
        val page = open(SettingsPages.Agents)
        assertEquals("Both computers", page.value("Applies to"))
        assertTrue(page.value("What agents may do").orEmpty().startsWith("Mixed"))
        SettingsScope.of(page.graph).toggle("laptop")
        page.ready()
        assertEquals("Tower Mac", page.value("Applies to"))
        assertTrue(page.value("What agents may do").orEmpty().startsWith(RuntimeModeChoice.of("full-access").label))
        page.end()
    }

    @Test fun `every permission is explained before it is touched`() {
        val page = open(SettingsPages.Agents) { settledMac() }
        assertFalse(page.says(RuntimeModeChoice.of("approval-required").detail))
        page.touch("What agents may do")
        for (choice in RuntimeModeChoice.all) assertEquals(listOf(choice.label, choice.detail), page.row(choice.label)?.texts())
        assertEquals("only the one in use is chosen", listOf("Full access"), RuntimeModeChoice.all.map { it.label }.filter { page.row(it)?.config?.getOrNull(SemanticsProperties.Selected) == true })
        page.end()
    }

    @Test fun `what few people need waits until it is asked for`() {
        val page = open(SettingsPages.Chat) { settledMac() }
        assertEquals(null, page.row("Return on a keyboard"))
        page.end()
        val found = open(Spot.ReturnKey.link) { settledMac() }
        assertTrue("the search unfolds it", found.row("Return on a keyboard") != null)
        assertTrue("and its choices", found.says("Shift and Return starts a new line."))
        found.end()
    }

    @Test fun `computers that settle differently are not shown as if they were the same`() {
        val page = open(Spot.SettleInactive.link)
        assertEquals("On", page.value("After merging"))
        assertEquals("Mixed", page.value("After days without activity"))
        assertTrue(page.says("Tower Mac: After merging  ·  After 14 days") && page.says("After 3 days"))
        page.end()
    }

    @Test fun `the standard rows can be left and come back to without losing one's own`() {
        val page = open(Spot.RowLines.link) { settledMac() }
        fun stored() = page.graph.prefs[DevicePrefs.threadRowLayout]
        assertFalse("the chips would show a layout that is not in use", page.says("Same height"))
        page.choose("My own")
        assertTrue(page.says("Same height"))
        assertEquals(ThreadRowLayout.Default.stored(), stored())
        val own = ThreadRowLayout.Default.addSpacer(dev.mako.vita.code.data.RowLine.Top).stored()
        page.graph.prefs[DevicePrefs.threadRowLayout] = own
        page.turn(20)
        page.choose("Standard")
        assertEquals(emptyMap<String, List<String>>(), stored())
        page.choose("My own")
        assertEquals(own, stored())
        page.end()
    }

    private fun StrandPage.choose(name: String) {
        nodes().first { (name in it.texts() || name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()) && it.config.getOrNull(SemanticsActions.OnClick) != null }.config[SemanticsActions.OnClick].action!!()
        turn(60)
    }

    @Test fun `notifications say what they can do while they are off`() {
        val page = open(SettingsPages.Notifications) { settledMac() }
        for (name in listOf("When an agent needs me", "When an agent is done", "Quiet hours")) assertTrue(name, page.row(name)?.config?.contains(SemanticsProperties.Disabled) == true)
        page.end()
    }

    @Test fun `links to one computer, one license and the thread list open`() {
        for ((link, words) in listOf("environments/mac" to "Remove from this phone", "open-source-licenses/okhttp" to "Open source licenses", "thread-list" to "Swipes", "projects/gone" to "No checkout here")) {
            val page = open(link) { settledMac() }
            assertFalse("$link leads nowhere", page.says("This page is not here"))
            if (link != "environments/mac") assertTrue("$link shows “$words”", page.says(words))
            page.end()
        }
    }

    @Test fun `a hidden Threads place of an earlier version counts for nothing`() {
        val page = open(Spot.PullsTab.link) { settledMac(); prefs[DevicePrefs.hiddenTabs] = setOf(HomeTab.Threads) }
        assertEquals("On", page.value("Pull requests"))
        assertEquals("there is nothing to bring back", null, page.row("Show all places"))
        page.end()
    }

    @Test fun `each language is written in itself`() {
        for ((tag, name) in Languages) assertEquals(name.lowercase(), Locale.forLanguageTag(if (tag == "zh") "zh-Hans" else tag).let { it.getDisplayName(it) }.lowercase().let { own -> if (tag == "zh") "中文（简体）" else own })
    }
}
