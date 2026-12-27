package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.HelpWay
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.helpWay
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h1890dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CleanupModelTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val update = "server.updateSettings"
    private val selected = json("""{"instanceId":"personal","model":"gpt-6-mini"}""")

    private fun open(write: Boolean = true): ToolStage {
        if (!write) mac.scopes = mac.scopes - Scope.SettingsWrite.wire
        mac.config = json("""{
            "settings":{"speechPostProcessingModelSelection":null,"textGenerationModelSelection":{"instanceId":"personal","model":"regular"}},
            "providers":[
                {"driver":"codex","instanceId":"personal","displayName":"Codex","auth":{"status":"authenticated"},
                 "models":[{"slug":"regular","name":"Regular","isDefault":true},{"slug":"gpt-6-mini","name":"GPT-6-Mini"}]},
                {"driver":"codex","instanceId":"no-cleanup","supportsTextGeneration":false,"models":[{"slug":"no","name":"Unavailable for cleanup"}]}
            ]}""")
        mac.answers[update] = { request ->
            val settings = JsonObject(mac.config["settings"].obj()!! + request["patch"].obj()!!)
            mac.config = JsonObject(mac.config + ("settings" to settings))
            settings
        }
        return ToolStage("/${SettingsPages.Help}", computer, more = {
            prefs[DevicePrefs.writingHelp] = prefs[DevicePrefs.writingHelp].copy(model = "personal/gpt-6-mini")
        }).also { screen = it }
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `a matching Codex cleanup model requires separate confirmation and can be reset`() = with(open()) {
        val prefs = page.graph.prefs
        val state = SettingsScope.of(page.graph).state.value
        val text = page.root.resources
        val index = SettingsIndex(state, text, text, prefs[DevicePrefs.writingHelp], aloud = false, updates = true)
        assertTrue(index.search("Text cleanup model").spots.any { it.spot == Spot.HelpCleanup })
        val connection = page.graph.environments.connections.value!!.single()
        fun polish() = connection.helpWay(SmartFeature.Polish, prefs[DevicePrefs.writingHelp])
        assertEquals(HelpWay.SideChat, polish())
        touch("Text cleanup model")
        assertFalse(says("Unavailable for cleanup"))
        touch("GPT-6-Mini")
        assertTrue(says("everyone using this computer"))
        if (System.getenv("VITA_PICTURES") != null) page.shot("writing-cleanup-confirm")
        touch("Cancel")
        assertTrue(heard(update).isEmpty())
        touch("Text cleanup model")
        touch("GPT-6-Mini")
        touch("Save")
        until("the server confirms the model") { polish() == HelpWay.TextModel }
        assertEquals(JsonObject(mapOf("speechPostProcessingModelSelection" to selected)), heard(update).single()["patch"])
        assertEquals("personal/gpt-6-mini", prefs[DevicePrefs.writingHelp].model)
        touch("Text cleanup model")
        touch("Follow T3’s text model")
        touch("Save")
        until("the default takes over again") { polish() == HelpWay.SideChat }
        assertEquals(json("""{"speechPostProcessingModelSelection":null}"""), heard(update).last()["patch"])
    }

    @Test fun `read only access still permits a local pick but cannot change dictation`() = with(open(write = false)) {
        assertTrue(row("Text cleanup model")!!.config.contains(SemanticsProperties.Disabled))
        assertFalse(row("Model")!!.config.contains(SemanticsProperties.Disabled))
        assertTrue(heard(update).isEmpty())
    }

    @Test fun `a server change while the confirmation is open is preserved`() = with(open()) {
        touch("Text cleanup model")
        touch("GPT-6-Mini")
        val settings = JsonObject(mac.config["settings"].obj()!! + ("speechPostProcessingModelSelection" to selected))
        mac.config = JsonObject(mac.config + ("settings" to settings))
        until("the new selection") { !says("Codex may keep") }
        touch("Save")
        assertTrue(Nowhere.said.toString(), Nowhere.said.any { "settings changed" in it })
        assertTrue(heard(update).isEmpty())
    }

    @Test fun `a text-only API can be chosen from writing help without making it a chat agent`() = with(open()) {
        val list = "server.listTextGeneratorModels"
        mac.answers[list] = { json("""{"models":[{"id":"lab/edit","name":"Small editor"}]}""") }
        val generators = json("""{"textGenerators":{"writer":{"kind":"openaiCompatible","baseUrl":"https://text.test/v1","label":"Writer","enabled":true},
            "blocked":{"kind":"anthropic","baseUrl":"https://other.test/v1","label":"Inactive","enabled":false}}}""")
        val settings = JsonObject(mac.config["settings"].obj()!! + generators)
        mac.config = JsonObject(mac.config + ("settings" to settings))
        until("text services") { page.graph.environments.connections.value!!.single().config.value?.settings?.get("textGenerators") != null }
        page.turn(30)
        touch("Text cleanup model")
        assertFalse(says("Inactive"))
        touch("Writer")
        until("available models") { row("Small editor") != null }
        assertTrue("config" !in heard(list).single() && "test" !in heard(list).single())
        touch("Small editor")
        assertTrue(heard(update).isEmpty())
        touch("Save")
        until("cleanup saved") { heard(update).isNotEmpty() }
        assertEquals(json("""{"speechPostProcessingModelSelection":{"instanceId":"writer","model":"lab/edit"}}"""), heard(update).single()["patch"])
    }
}
