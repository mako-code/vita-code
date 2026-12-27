package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.protocol.FoldTurns
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** When finished turns fold, chosen on the page about chats. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldTurnsSettingTest {
    private fun StrandPage.nodes() = semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false)
    private fun StrandPage.words() = nodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }
    private fun StrandPage.tap(words: String) {
        nodes().last { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == words } }
            .let { found -> generateSequence(found) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick)?.action != null } }.config[SemanticsActions.OnClick].action!!()
        turn(60)
    }

    @Test
    fun `it is a row with its value, and unfolds into its choices`() {
        lateinit var chosen: () -> FoldTurns
        lateinit var bubbles: () -> Boolean
        val page = StrandPage(prepare = {
            settledMac()
            chosen = { prefs[DevicePrefs.foldTurns] }
            bubbles = { prefs[DevicePrefs.chatBubbles] }
        }) { Settings(SettingsPages.Chat) }
        page.ready(); page.turn(60)
        assertTrue(bubbles())
        page.tap("Chat bubbles")
        assertEquals(false, bubbles())
        page.tap("Chat bubbles")
        assertTrue(bubbles())
        assertEquals("nobody chose anything yet", FoldTurns.Hour, chosen())
        assertTrue("${page.words()}", "Fold finished turns" in page.words() && page.nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription).orEmpty().startsWith("After an hour") } && "After a week" !in page.words())
        if (System.getenv("VITA_PICTURES") != null) page.shot("setting-1-row")
        page.tap("Fold finished turns")
        assertTrue("${page.words()}", page.words().containsAll(listOf("Never", "When the next one begins", "After an hour", "After a day", "After a week")))
        if (System.getenv("VITA_PICTURES") != null) page.shot("setting-2-choices")
        page.tap("After a week"); assertEquals(FoldTurns.Week, chosen())
        page.tap("Never"); assertEquals(FoldTurns.Never, chosen())
        page.end()
    }
}
