package dev.mako.vita.code.live.browser

import dev.mako.vita.code.live.LiveIcons
import dev.mako.vita.protocol.PreviewNav
import dev.mako.vita.protocol.PreviewTab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TabChoiceBugsTest {
    @Test
    fun `the current tab shows the tabs icon and the selection mark`() {
        val tab = PreviewTab("t", "1", PreviewNav("Success", "https://example.org", "Home"))
        val choice = tabChoice(tab, "1") {}
        assertEquals(LiveIcons.Tabs, choice.icon)
        assertTrue(choice.chosen)
    }
}
