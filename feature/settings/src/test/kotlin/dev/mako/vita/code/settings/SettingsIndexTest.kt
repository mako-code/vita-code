package dev.mako.vita.code.settings

import dev.mako.vita.code.data.WritingHelp
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w360dp-h720dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsIndexTest {
    @Test fun `find installed accounts, tool names, project pages and the updater without indexing secrets`() = ToolMac().use { computer ->
        computer.mac.config = json("""{
            "settings":{"mcpServers":{"LarchPilot":{"headers":{"Authorization":"OrchidHiddenValue"}}}},
            "providers":[{"driver":"githubCopilot","instanceId":"work","displayName":"Marzipan",
              "auth":{"status":"authenticated","email":"private-email@example.test"},"setup":{"canAuthenticate":true}}]
        }""")
        val stage = ToolStage("/${SettingsPages.Providers}", computer)
        try {
            val text = stage.page.root.resources
            val scope = SettingsScope.of(stage.page.graph)
            stage.until("the connected machine") { scope.state.value.offered.isNotEmpty() }
            val state = scope.state.value
            fun search(state: ScopeState, updates: Boolean) = SettingsIndex(state, text, text, WritingHelp(), aloud = false, updates)
            val index = search(state, true)
            assertTrue(index.search("Automatically on Wi-Fi").updates)
            assertTrue(index.search("releases on GitHub").updates)
            assertFalse(search(state, false).search("releases on GitHub").updates)
            assertTrue(index.search("chat bubbles").spots.any { it.spot == Spot.ChatBubbles })
            assertTrue(index.search("Marzipan").pages.contains(Entry.Accounts))
            assertTrue(index.search("LarchPilot").pages.contains(Entry.Tools))
            assertFalse(index.search("OrchidHiddenValue").pages.contains(Entry.Tools))
            assertFalse(index.search("private-email").pages.contains(Entry.Accounts))
            assertTrue(index.search("check for updates").updates)
            assertEquals("Shop", index.search("shop").projects.single().label)
            val limited = search(state.copy(machines = state.machines.map { it.copy(granted = emptySet()) }), false)
            assertFalse(limited.search("Marzipan").pages.contains(Entry.Accounts))
            assertFalse(limited.search("LarchPilot").pages.contains(Entry.Tools))
            assertFalse(limited.search("check for updates").updates)
        } finally {
            stage.end()
        }
    }
}
