package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.protocol.Scope
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h820dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProviderActivityPageTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val method = "server.updateSettings"
    private val initial = """{"idleCompaction":"onReturn","compactIdleThreads":false,"autoUpdateProviders":false,
        "backgroundActivity":{"schemaVersion":1,"profile":"battery-saver","overrides":{}}}"""

    private fun open(write: Boolean = true): ToolStage {
        if (!write) mac.scopes = mac.scopes - Scope.SettingsWrite.wire
        mac.config = json("""{"settings":$initial,"providers":[]}""")
        return ToolStage("/${SettingsPages.Providers}", computer).also {
            screen = it
            it.until("activity settings") { it.says("Provider status checks") }
        }
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `a paired computer gets only the requested change`() = with(open()) {
        assertTrue(says("Compact idle chats"))
        page.shot("provider-activity")
        touch("Compact idle chats")
        page.menu!!.groups.flatten().filterIsInstance<Act>().single { it.name == "Never" }.run()
        until("compaction") { heard(method).isNotEmpty() }
        assertEquals(json("""{"patch":{"idleCompaction":"off"}}"""), heard(method).single())
    }

    @Test fun `the scope can be revoked while choosing an interval`() = with(open()) {
        touch("Provider status checks")
        val off = page.menu!!.groups.flatten().filterIsInstance<Act>().single { it.name == "Off" }
        val host = page.graph.environments.connections.value!!.single()
        val field = host.javaClass.getDeclaredField("_scopes").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val grants = field.get(host) as kotlinx.coroutines.flow.MutableStateFlow<Set<String>?>
        grants.value = grants.value!! - Scope.SettingsWrite.wire
        off.run()
        page.turn(100)
        assertTrue(heard(method).isEmpty())
    }

    @Test fun `read only computers still show what is set`() = with(open(false)) {
        assertNull(row("Provider status checks"))
        assertTrue(says("This phone may not change settings"))
        assertTrue(heard(method).isEmpty())
    }
}
