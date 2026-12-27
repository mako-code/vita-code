package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h820dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ClaudeAccountTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val method = "server.updateSettings"

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    private fun config(folder: String) = json("""{"settings":{
        "providerInstances":{"office":{"driver":"claudeAgent","displayName":"Office","enabled":true,
            "config":{"homePath":"$folder","extra":3}}}
    },"providers":[{"driver":"claudeAgent","instanceId":"office","displayName":"Office"}]}""")

    private fun open(): ToolStage {
        mac.config = config("/office")
        return ToolStage("/${SettingsPages.Providers}", computer).also {
            screen = it
            it.until("the account") { it.row("Office") != null }
            // The account row includes its folder. A separate model list carries the same account name.
            it.nodes().single { row ->
                "/office" in row.config.getOrNull(SemanticsProperties.StateDescription).orEmpty()
            }.config[SemanticsActions.OnClick].action!!()
            it.page.turn(50)
        }
    }

    private fun ToolStage.edit() {
        checkNotNull(page.menu).groups.flatten().filterIsInstance<Act>().single { it.name == "Edit" }.run()
        until("the editor") { says("Edit the Claude account") }
        type("Name, such as Work", "Local name")
    }

    private fun ToolStage.replace() {
        mac.config = config("/elsewhere")
        until("new settings") {
            page.graph.environments.connections.value?.single()?.config?.value?.settings == mac.config["settings"]
        }
    }

    @Test fun `a local rename cannot overwrite a folder changed while the editor is open`() = with(open()) {
        edit()
        replace()
        touch("Save")
        until("stale form or write") { says("settings changed") || heard(method).isNotEmpty() }
        assertTrue(heard(method).isEmpty())
    }

    @Test fun `removal asks again if the account was replaced`() = with(open()) {
        val removal = checkNotNull(page.menu).groups.flatten().filterIsInstance<Ask>().single()
        replace()
        removal.run()
        until("stale confirmation or write") { says("settings changed") || heard(method).isNotEmpty() }
        assertTrue(heard(method).isEmpty())
    }

    @Test fun `renaming an unchanged account keeps unrelated provider settings`() = with(open()) {
        edit()
        touch("Save")
        until("rename") { heard(method).isNotEmpty() }
        val update = heard(method).single()["providerInstanceMutation"].obj()!!
        assertEquals(JsonPrimitive("office"), update["instanceId"])
        val instance = update["instance"].obj()!!
        assertEquals(JsonPrimitive("Local name"), instance["displayName"])
        assertEquals(json("""{"homePath":"/office","extra":3}"""), instance["config"])
    }
}
