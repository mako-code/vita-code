package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject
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

internal fun JsonObject.withKeyAccount(enabled: Boolean) = JsonObject(this +
    json("""{"featureFlags":{"secretProviders":$enabled},"secretReferences":true}""") +
    ("settings" to JsonObject(get("settings").obj().orEmpty() + json("""
        {"secretProviders":{"team":{"kind":"one_password","label":"Team vault","config":{"account":"office"}}}}
    """))))

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h920dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ServiceSheetTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val change = "server.updateSettings"
    private val list = "server.listTextGeneratorModels"
    private val quota = "Add a quota source"
    private val writing = "Add a text generator"
    private val url = "https://quota.example.test/path"
    private val source = """{"office":{"kind":"http","url":"$url","managementKey":"••••••","label":"Office","enabled":true,"other":2}}"""
    private val model = """{"writer":{"kind":"openaiCompatible","baseUrl":"https://text.test/v1","label":"Writer","enabled":true,"apiKey":"••••••"}}"""
    private fun config(sources: String, generators: String = "{}") = json("""{
        "settings":{"usageLimitSources":$sources,"textGenerators":$generators,"speechPostProcessingModelSelection":null},
        "environment":{"capabilities":{"textGeneratorUpdates":true}},"providers":[]}""")
    private fun open(sources: String = "{}", generators: String = "{}", font: Float = 1f, dark: Boolean = true, vault: Boolean? = null): ToolStage {
        mac.config = config(sources, generators).let { if (vault == null) it else it.withKeyAccount(vault) }
        mac.answers[change] = { json("{}") }
        mac.answers[list] = { json("""{"models":[{"id":"lab/edit","name":"Small editor"}]}""") }
        return ToolStage("/${SettingsPages.Providers}", computer, font = font, dark = dark).also { screen = it }
    }

    private fun ToolStage.start(add: String) {
        until("an entry for $add") { row(add) != null }
        touch(add)
    }
    private fun ToolStage.confirm(label: String, host: String) {
        touch(label)
        until("destination named") { says("Connect to $host?") }
        assertTrue(heard(change).isEmpty())
        touch(label)
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `a quota hub needs a key, a destination review and a single scoped patch`() = with(open()) {
        start(quota)
        touch("CLIProxyAPI hub")
        type("Display name (optional)", "Lab")
        type("Address", url)
        touch("Add")
        assertTrue(says("Enter the management key"))
        type("Management key", "typed-key")
        assertFalse(says("typed-key"))
        page.shot("quota-hub")
        confirm("Add", "quota.example.test")
        until("saved") { Nowhere.raised == null }
        assertEquals(json("""{"patch":{"usageLimitSources":{"cliproxy-quota.example.test":{"kind":"cliproxy","url":"$url",
            "managementKey":"typed-key","label":"Lab","enabled":true}}}}"""), heard(change).single())
        assertTrue(heard(list).isEmpty())
    }

    @Test fun `moving a quota URL requires affirmative removal or replacement of the key`() = with(open(source, font = 1.5f)) {
        start("Office")
        touch("Edit")
        type("Address", "$url/other")
        touch("Save")
        assertTrue(says("tied to the old address") && heard(change).isEmpty())
        page.shot("quota-key-change")
        touch("Remove saved key")
        confirm("Save", "quota.example.test")
        until("saved") { Nowhere.raised == null }
        val update = heard(change).single()["patch"].obj()!!["usageLimitSources"].obj()!!["office"].obj()!!
        assertEquals("", update["managementKey"].str())
        assertEquals("$url/other", update["url"].str())
        assertEquals("2", update["other"].toString())
    }

    @Test fun `a source removed in another client is never brought back from our open form`() = with(open(source)) {
        start("Office")
        touch("Edit")
        type("Display name (optional)", "Team")
        mac.config = config("{}")
        until("source gone") { row("Office") == null }
        confirm("Save", "quota.example.test")
        until("stale") { says("Couldn’t save on Studio Mac") }
        assertTrue(heard(change).isEmpty())
    }

    @Test fun `disable and remove use different patches and preserve the saved key when toggled`() = with(open(source)) {
        start("Office")
        touch("Active")
        until("toggled") { heard(change).isNotEmpty() && Nowhere.raised == null }
        val next = heard(change).single()["patch"].obj()!!["usageLimitSources"].obj()!!["office"].obj()!!
        assertFalse(next["enabled"].bool()!!)
        assertEquals("••••••", next["managementKey"].str())
        start("Office")
        touch("Remove")
        assertEquals(1, heard(change).size)
        touch("Remove")
        until("removed") { heard(change).size == 2 }
        assertEquals(json("""{"patch":{"usageLimitSources":{"office":null}}}"""), heard(change).last())
    }

    @Test fun `an API lists models only after consent, without sending a test prompt, then saves`() = with(open(dark = false)) {
        start(writing)
        touch("OpenRouter")
        type("API key (optional)", "fixture-key")
        assertTrue(heard(list).isEmpty())
        page.shot("writing-service")
        confirm("Add", "openrouter.ai")
        until("saved") { Nowhere.raised == null }
        val check = heard(list).single()
        assertTrue("test" !in check && "prompt" !in check)
        val id = check["id"].str()!!
        assertEquals(check["config"], heard(change).single()["patch"].obj()!!["textGenerators"].obj()!![id])
        assertEquals("https://openrouter.ai/api/v1", check["config"].obj()!!["baseUrl"].str())
    }

    @Test fun `aliases can be edited without sending a key or incurring a request and use guarded update`() = with(open(generators = model)) {
        start("Writer")
        touch("Edit")
        type("Display name (optional)", "Rewriter")
        confirm("Save", "text.test")
        until("saved") { Nowhere.raised == null }
        assertTrue(heard(list).isEmpty())
        val update = heard(change).single()["patch"].obj()!!["textGenerators"].obj()!!["writer"].obj()!!["update"].obj()!!
        assertEquals("Rewriter", update["label"].str())
        assertEquals("••••••", update["apiKey"].str())
    }

    @Test fun `a service error never leaks its body, saves the configuration or costs a prompt`() = with(open()) {
        mac.answers[list] = { throw Refusal("Error", "private-error") }
        start(writing)
        touch("Anthropic")
        confirm("Add", "api.anthropic.com")
        until("safe failure") { says("Couldn’t load the models") && row("Try again") != null }
        assertTrue(heard(change).isEmpty() && !says("private-error"))
        assertTrue("test" !in heard(list).single())
    }

    @Test fun `the shared cleanup model changes only after confirmation`() = with(open(generators = model)) {
        start("Writer")
        touch("Choose a text cleanup model")
        until("API catalog") { row("Small editor") != null }
        touch("Small editor")
        until("shared change") { row("Save") != null }
        assertTrue(heard(change).isEmpty())
        touch("Save")
        until("saved") { heard(change).isNotEmpty() }
        assertEquals(json("""{"speechPostProcessingModelSelection":{"instanceId":"writer","model":"lab/edit"}}"""), heard(change).single()["patch"])
    }

    @Test fun `read-only connections cannot add or edit services`() {
        mac.scopes = mac.scopes - Scope.SettingsWrite.wire
        with(open(source, model)) {
            until("visible") { says("Office") && says("Writer") }
            for (name in listOf("Office", "Writer", writing, quota)) assertNull(row(name))
            assertTrue(heard(change).isEmpty() && heard(list).isEmpty())
        }
    }

    @Test fun `a quota key can be checked without sending a literal to the service`() = with(open(vault = true)) {
        start(quota)
        touch("CLIProxyAPI hub")
        type("Address", url)
        until("the configured 1Password account") { row("Team vault") != null }
        touch("Team vault")
        val key = "Reference to the Team vault key"
        until("the selected provider") { field(key) != null }
        type(key, "not a reference")
        touch("Add")
        assertTrue(says("op://vault/item/field") && heard(change).isEmpty())
        val check = "server.checkSecretSource"
        mac.answers[check] = { json("""{"_tag":"Resolved"}""") }
        val path = "op://Team/Usage/Token"
        type(key, path)
        assertTrue(heard(check).isEmpty())
        touch("Check reference")
        until("checked") { says("Reference found") }
        confirm("Add", "quota.example.test")
        until("posted") { heard(change).isNotEmpty() }
        val saved = heard(change).single()["patch"].obj()!!["usageLimitSources"].obj()!!.values.single().obj()!!
        assertEquals(json("""{"provider":"team","reference":"$path"}"""), saved["managementKey"])
    }

    @Test fun `a setting alone cannot enable a disabled secret manager`() = with(open(vault = false)) {
        start(quota)
        touch("CLIProxyAPI hub")
        until("typed") { field("Management key") != null }
        assertFalse(says("Team vault"))
        type("Address", url)
        type("Management key", "op://Team/Usage/Token")
        touch("Add")
        assertTrue(says("That isn’t an API key.") && heard(change).isEmpty())
    }
}
