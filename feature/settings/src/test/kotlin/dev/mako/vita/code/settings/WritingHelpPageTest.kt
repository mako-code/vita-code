package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the page says about who writes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1600dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WritingHelpPageTest {
    /** One computer that says it can do [capabilities], with a small model for T3's own texts. */
    private fun Graph.mac(capabilities: String) {
        settledMac()
        val mac = environments.connections.value!!.single()
        val agents = ServerConfig.of(WireJson.parseToJsonElement(
            """{"settings":{"defaultModelSelection":{"instanceId":"claudeAgent","model":"claude-opus-5-6"},"textGenerationModelSelection":{"instanceId":"codex","model":"gpt-6-luna"}},"providers":[
            {"instanceId":"codex","driver":"codex","displayName":"Codex","enabled":true,"installed":true,"auth":{"status":"authenticated"},"models":[{"slug":"gpt-6-luna","name":"GPT-6-Luna","isDefault":true},{"slug":"gpt-6-mini","name":"GPT-6-Mini"}]},
            {"instanceId":"claudeAgent","driver":"claudeAgent","displayName":"Claude","enabled":true,"installed":true,"auth":{"status":"authenticated"},"models":[{"slug":"claude-opus-5-6","name":"Claude Opus 5.6","isDefault":true},{"slug":"claude-haiku-5-5","name":"Claude Haiku 5.5"}]}]}""",
        ).obj()!!)
        val config = mac.config.value!!
        mac.set("_config", config.copy(settings = JsonObject(config.settings + agents.settings), providers = agents.providers))
        mac.set("_descriptor", dev.mako.vita.protocol.EnvironmentDescriptor(environmentId = "mac", label = "Tower Mac", capabilities = WireJson.parseToJsonElement(capabilities).obj()!!))
    }

    private fun page(name: String, capabilities: String, dark: Boolean = true, font: Float = 1f, link: String = SettingsPages.Help, more: Graph.() -> Unit = {}): List<String> {
        val page = StrandPage(dark, font, false, { mac(capabilities); more() }) { Settings(link) }
        page.ready(); page.turn(60)
        if (System.getenv("VITA_PICTURES") != null) page.shot("writing-$name")
        return page.semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } }.also { page.end() }
    }

    @Test
    fun `a notification link remembers the requested switch while helpers are off`() {
        val page = StrandPage(prepare = {
            mac("""{"freshContext":true,"sideChats":true}""")
            prefs[DevicePrefs.writingHelp] = prefs[DevicePrefs.writingHelp].copy(on = false)
        }) { Settings(Spot.HelpSummary.link) }
        try {
            page.ready()
            assertTrue(page.spoken().toString(), page.says("Notification summaries"))
            page.press("Enable helpers")
            page.ready()
            assertTrue(page.graph.prefs[DevicePrefs.writingHelp].on)
            assertTrue(page.spoken().toString(), page.says("Notification summaries"))
            assertFalse("navigating should not opt anyone in", page.graph.prefs[DevicePrefs.writingHelp].allows(SmartFeature.Summary))
            page.press("Notification summaries")
            assertTrue("the requested switch is usable", page.graph.prefs[DevicePrefs.writingHelp].allows(SmartFeature.Summary))
        } finally { page.end() }
    }

    @Test
    fun `the picker stores the same key the writer reads and offers all eligible Codex models`() {
        val page = StrandPage(prepare = { mac("""{"freshContext":true,"sideChats":true}""") }) { Settings(SettingsPages.Help) }
        try {
            page.ready()
            fun picker() {
                val row = page.nodes().single { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == "Model" } }
                row.config[SemanticsActions.OnClick].action!!()
            }
            picker()
            page.turn(20)
            page.press("Claude Opus 5.6")
            page.turn(20)
            assertEquals("claudeAgent/claude-opus-5-6", page.graph.prefs[DevicePrefs.writingHelp].model)
            picker()
            page.turn(20)
            if (System.getenv("VITA_PICTURES") != null) page.shot("writing-codex")
            assertTrue(page.spoken().toString(), page.says("GPT-6-Mini"))
            page.press("GPT-6-Mini")
            page.turn(20)
            assertEquals("codex/gpt-6-mini", page.graph.prefs[DevicePrefs.writingHelp].model)
            assertTrue(page.spoken().toString(), page.says("Codex may keep"))
        } finally {
            page.end()
        }
    }

    @Test
    fun `it names the model that writes, and what another one changes`() {
        val now = page("now", """{"freshContext":true,"sideChats":true}""")
        assertTrue("$now", now.any { "Written by GPT-6-Luna, the text model of T3 on this computer." in it } && now.any { "an agent writes in a side chat" in it })
        assertTrue("$now", now.any { "Every minute" in it })
        // An old T3 writes neither of the two that run by themselves.
        val old = page("old", "{}")
        assertTrue("$old", old.count { "Needs a newer T3 on your computer." in it } == 2 && old.none { "text model of T3" in it })
        assertTrue("$old", old.any { "has no side chats. Each text you ask for makes a thread there, which is deleted afterwards." in it })
        assertTrue("$now", now.none { "has no side chats" in it })
        // With a model picked by hand, T3's own still writes what runs often.
        val picked = page("picked", """{"freshContext":true,"sideChats":true}""") { prefs[DevicePrefs.writingHelp] = prefs[DevicePrefs.writingHelp].copy(model = "claudeAgent/claude-opus-5-6") }
        assertTrue("$picked", picked.any { "Written by GPT-6-Luna" in it && "Claude writes Polish" in it })
        assertFalse("nothing of what waits for an OK: $now", now.any { "English" in it || "prompts" in it })
        page("each", """{"freshContext":true,"sideChats":true}""", link = SettingsPages.HelpEach)
    }

    @Test @Config(sdk = [35], qualifiers = "de-w320dp-h1600dp-420dpi")
    fun `also in German, light and large`() {
        assertTrue(page("de", """{"freshContext":true,"sideChats":true}""", dark = false, font = 1.5f).any { "dem Textmodell von T3 auf diesem Computer." in it })
    }
}
