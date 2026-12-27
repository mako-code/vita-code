package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.UsageAccessRequest
import dev.mako.vita.protocol.UsageSummary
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
class UsagePermissionTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val update = "server.updateSettings"
    private val request = UsageAccessRequest("work", "codex", "codex")

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    private fun config(value: String?, name: String = "Work") = json("""{"settings":{
        "providerInstances":{"work":{"driver":"codex","enabled":true,"displayName":"$name",
            "config":{"custom":15}${if (value == null) "" else ""","usageAccess":"$value""""}}}
    },"providers":[{"driver":"codex","instanceId":"work","displayName":"$name","enabled":true}]}""")

    private fun open(value: String? = "denied"): ToolStage {
        mac.config = config(value)
        return ToolStage("/${SettingsPages.Providers}", computer).also {
            screen = it
            it.until("provider settings") { it.says("Models") }
        }
    }

    private fun ToolStage.toggle() {
        nodes().single { row -> row.config.getOrNull(SemanticsProperties.Role) == Role.Switch }
            .config[SemanticsActions.OnClick].action!!()
        page.turn(120)
    }

    @Test fun `a scan cannot ask to share usage for a different agent with a recycled ID`() = with(open(null)) {
        val machine = SettingsScope.of(page.graph).state.value.available.single()
        val old = request.copy(driver = "grok")
        val summary = UsageSummary(accessRequests = listOf(old, request, request))
        assertTrue(machine.openUsageRequests(UsageSummary(accessRequests = listOf(old))).isEmpty())
        assertEquals(listOf(request.instanceId), machine.openUsageRequests(summary).map { it.id })
    }

    @Test fun `changing an earlier refusal is explicit and preserves the whole account`() = with(open()) {
        assertTrue(says("Show in Usage"))
        page.shot("permission-usage")
        toggle()
        touch("Cancel")
        assertTrue(heard(update).isEmpty())
        toggle()
        touch("Allow")
        until("one answer") { heard(update).isNotEmpty() }
        val change = heard(update).single()["providerInstanceMutation"].obj()!!
        assertEquals(JsonPrimitive("work"), change["instanceId"])
        assertEquals(config("allowed")["settings"].obj()!!["providerInstances"].obj()!!["work"], change["instance"])
    }

    @Test fun `permission is not transferred to a replacement account`() = with(open()) {
        toggle()
        mac.config = config("denied", "Other")
        until("replacement") { page.graph.environments.connections.value?.single()?.config?.value?.settings == mac.config["settings"] }
        touch("Allow")
        until("warning") { says("settings changed") }
        assertTrue(heard(update).isEmpty())
    }

    @Test fun `an earlier grant can be withdrawn`() = with(open("allowed")) {
        toggle()
        touch("Don’t allow")
        until("revoked") { heard(update).isNotEmpty() }
        val instance = heard(update).single()["providerInstanceMutation"].obj()!!["instance"].obj()!!
        assertEquals(JsonPrimitive("denied"), instance["usageAccess"])
    }
}
