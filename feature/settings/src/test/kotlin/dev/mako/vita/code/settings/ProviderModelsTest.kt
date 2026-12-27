package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class ProviderModelsTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val method = "server.updateSettings"

    private fun open(font: Float = 1f, readOnly: Boolean = false): ToolStage {
        if (readOnly) mac.scopes = mac.scopes - "settings:write"
        mac.config = json("""{"settings":{
            "providerModelPreferences":{"work":{"hiddenModels":["other"]}},
            "favorites":[{"provider":"work","model":"small"}],
            "providerInstances":{"work":{"driver":"codex","enabled":true,"config":{"homePath":"untouched"}}}
        },"providers":[{"driver":"codex","instanceId":"work","displayName":"Office",
            "models":[{"slug":"large","name":"Large model"},{"slug":"small","name":"Fast model"},{"slug":"other"}]}]}""")
        return ToolStage("/${SettingsPages.Providers}", computer, font = font).also {
            screen = it
            it.until("model settings even for an account without a sign-in button") { it.row("Office") != null }
            it.touch("Office")
            it.until("models") { it.says("Large model") }
        }
    }

    private fun ToolStage.actions() = checkNotNull(page.menu).groups.flatten().filterIsInstance<Act>()

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `hiding a single model sends the least possible change to the right account`() = with(open()) {
        assertTrue(says("Fast model"))
        page.shot("provider-models")
        touch("Large model")
        actions().single { it.name == "Hide" }.run()
        until("a change") { heard(method).isNotEmpty() }
        assertEquals(json("""{"patch":{"setModelsHidden":[{"provider":"work","model":"large","hidden":true}]}}"""), heard(method).single())
    }

    @Test fun `a refused model change stays on screen and can be retried without exposing the server error`() {
        mac.answers[method] = { throw Refusal("ServerSettingsError", "private server detail") }
        with(open()) {
            touch("other")
            actions().single { it.name == "Show" }.run()
            until("failed") { says("Couldn’t save the model changes") }
            assertFalse(says("private server detail"))
            assertTrue(says("Hidden"))
            touch("other")
            actions().single { it.name == "Show" }.run()
            until("again") { heard(method).size == 2 }
        }
    }

    @Test fun `read only accounts explain why the models cannot change and offer no inactive menus`() = with(open(readOnly = true)) {
        assertTrue(says("This phone may not change settings"))
        assertNull(row("Large model"))
        assertNull(row("Add a model"))
        assertTrue(heard(method).isEmpty())
    }

    @Test fun `a different account cannot inherit an open model form`() = with(open()) {
        touch("Add a model")
        type("Model ID", "custom")
        val settings = mac.config["settings"].obj()!!
        val before = settings["providerInstances"].obj()!!["work"].obj()!!
        val replacement = JsonObject(before + ("displayName" to JsonPrimitive("New account")))
        val changed = JsonObject(settings + ("providerInstances" to JsonObject(mapOf("work" to replacement))))
        mac.config = JsonObject(mac.config + ("settings" to changed))
        until("the server update") {
            page.graph.environments.connections.value?.single()?.config?.value?.settings == changed
        }
        touch("Add")
        until("stale form warning") { says("settings changed") }
        assertTrue(heard(method).isEmpty())
    }

    @Test fun `adding rejects an existing ID and preserves unrelated account settings`() = with(open(font = 1.3f)) {
        touch("Add a model")
        until("the ID") { field("Model ID") != null }
        type("Model ID", " large ")
        assertTrue(says("This model is already listed"))
        assertTrue(heard(method).isEmpty())
        type("Model ID", "org/model-v1")
        type("Display name (optional)", "My model")
        page.shot("provider-custom")
        touch("Add")
        until("a change") { heard(method).isNotEmpty() }
        val call = heard(method).single()
        assertEquals(json("""{"operation":"upsert","instanceId":"work","instance":{"driver":"codex","enabled":true,
            "config":{"homePath":"untouched","customModels":[{"slug":"org/model-v1","name":"My model"}]}}}"""),
            call["providerInstanceMutation"].obj())
    }
}
