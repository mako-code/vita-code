package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which models stand in the card over the message box. */
class ShortlistTest {
    private fun agent(id: String, driver: String, models: String, more: String = "") =
        """{"instanceId":"$id","driver":"$driver","enabled":true,"installed":true,"auth":{"status":"authenticated"},"models":[${models.split(' ').joinToString { """{"slug":"$it","name":"$it"${if (it.endsWith("!")) ""","isDefault":true""" else ""}}""" }}]$more}"""

    private val agents = listOf(agent("claude", "claudeAgent", "opus! sonnet haiku"), agent("codex", "codex", "astra! sol terra"), agent("pi", "pi", "neon!"))

    private fun catalog(favorites: String, agents: List<String> = this.agents, settings: String = "", projectId: String? = null) = ModelCatalog.of(
        ServerConfig.of(WireJson.parseToJsonElement(
            """{"settings":{"favorites":[${favorites.split(' ').filter { it.isNotEmpty() }.joinToString { """{"provider":"${it.substringBefore(':')}","model":"${it.substringAfter(':')}"}""" }}]$settings},"providers":[${agents.joinToString()}]}""",
        ).obj()!!),
        projectId, null,
    )

    private fun ModelCatalog.offers(current: String?, boundTo: String? = null, used: Map<String, Int> = emptyMap(), starred: Map<String, Boolean> = emptyMap()) =
        shortlist(current?.let { ModelSelection(it.substringBefore(':'), it.substringAfter(':')) }, boundTo, used, starred).map { it.key }

    @Test
    fun `favorites under an earlier model name follow the alias without overriding a real model`() {
        val settings = WireJson.parseToJsonElement("""{"favorites":[
            {"provider":"one","model":"former"},{"provider":"two","model":"former"},{"provider":"one","model":"now"}]}""").obj()!!
        val current = ServerModel("now", aliases = listOf("former"))
        val one = ServerProvider("one", models = listOf(current))
        val two = ServerProvider("two", models = listOf(current, ServerModel("former")))
        val config = ServerConfig(listOf(one, two), settings)
        val catalog = ModelCatalog.of(config, null, null)
        assertEquals(listOf("one:now", "two:former"), catalog.offers(null))
        assertEquals(true, catalog.model(ModelSelection("one", "now"))?.favorite)
        assertEquals(false, catalog.model(ModelSelection("two", "now"))?.favorite)
    }

    @Test
    fun `favorites stay in the user's order`() {
        val used = mapOf("codex:terra" to 40, "claude:haiku" to 30)
        assertEquals(listOf("codex:sol", "claude:opus!", "pi:neon!"), catalog("codex:sol claude:opus! pi:neon!").offers("claude:opus!", used = used))
        assertEquals("one is enough", listOf("claude:opus!"), catalog("claude:opus!").offers("claude:opus!", used = used))
        val seven = "pi:neon! codex:terra codex:sol codex:astra! claude:haiku claude:sonnet claude:opus!"
        assertEquals("all of them", seven.split(' '), catalog(seven).offers("codex:sol"))
    }

    @Test
    fun `the model in use is seen even if it is no favorite`() {
        assertEquals(listOf("claude:haiku", "codex:sol", "claude:opus!"), catalog("codex:sol claude:opus!").offers("claude:haiku"))
        assertEquals("nothing is chosen yet", listOf("codex:sol"), catalog("codex:sol").offers(null))
    }

    @Test
    fun `without any favorite three stand there, the most used first`() {
        assertEquals(listOf("claude:opus!", "codex:astra!", "pi:neon!"), catalog("").offers("claude:opus!"))
        assertEquals(listOf("claude:opus!", "codex:terra", "claude:haiku"), catalog("").offers("claude:opus!", used = mapOf("claude:haiku" to 2, "codex:terra" to 9, "codex:sol" to 1)))
        assertEquals("one that is gone does not count", listOf("claude:opus!", "codex:astra!", "pi:neon!"), catalog("gone:x claude:retired").offers("claude:opus!"))
    }

    @Test
    fun `what this thread can't switch to is left out`() {
        val catalog = catalog("codex:sol claude:sonnet claude:opus!")
        assertEquals(listOf("claude:sonnet", "claude:opus!"), catalog.offers("claude:opus!", boundTo = "claude"))
        assertEquals("others do not come in its place", listOf("pi:neon!"), catalog.offers("pi:neon!", boundTo = "pi", used = mapOf("pi:neon!" to 3)))
    }

    @Test
    fun `a favorite whose agent has a problem stays, one that is switched off or hidden goes`() {
        val out = agents[1].replace("\"authenticated\"", "\"unauthenticated\"")
        val off = agents[2].replace("\"enabled\":true", "\"enabled\":false")
        val catalog = catalog("codex:sol pi:neon! claude:sonnet claude:opus!", listOf(agents[0], out, off), ""","providerModelPreferences":{"claude":{"hiddenModels":["sonnet"]}}""")
        assertEquals(listOf("codex:sol", "claude:opus!"), catalog.offers("claude:opus!"))
        val waits = catalog("codex:sol claude:opus!", listOf(agents[0], agent("codex", "codex", "sol", ""","updateRequiredModels":[{"slug":"sol","name":"Sol"}]""")))
        assertEquals("one that waits for an update stays too", listOf("codex:sol", "claude:opus!"), waits.offers("claude:opus!"))
    }

    @Test
    fun `a star counts before the computer has answered`() {
        val catalog = catalog("codex:sol claude:opus!")
        assertEquals(listOf("codex:sol", "claude:opus!", "pi:neon!"), catalog.offers("claude:opus!", starred = mapOf("pi:neon!" to true)))
        assertEquals(listOf("claude:opus!"), catalog.offers("claude:opus!", starred = mapOf("codex:sol" to false)))
        assertEquals("once it has, nothing moves", listOf("codex:sol", "claude:opus!"), catalog.offers("claude:opus!", starred = mapOf("codex:sol" to true)))
    }

    @Test
    fun `a favorite on managed Codex also offers the same model on the CLI`() {
        val work = agent("office", "codex", "astra! sol", ""","displayName":"Office"""")
        val chat = agent("chat", "codex", "astra!", ""","displayName":"ChatGPT - Office"""")
        val setup = ""","providerInstances":{"office":{"config":{"setupMode":"existing"}},"chat":{"config":{"setupMode":"managed"}}}"""
        val catalog = catalog("pi:neon! codex:astra! chat:astra!", agents + work + chat, setup)
        assertEquals(listOf("pi:neon!", "codex:astra!", "chat:astra!", "office:astra!"), catalog.offers("pi:neon!"))
        assertEquals(listOf("codex:astra!", "chat:astra!", "office:astra!"), catalog.offers("codex:astra!", boundTo = "codex"))
        assertEquals("Office · CLI", catalog.provider("office")?.name)
        assertEquals("ChatGPT - Office", catalog.provider("chat")?.name)
        assertEquals(false, catalog.model(ModelSelection("office", "astra!"))?.favorite)
    }

    @Test
    fun `other accounts obey project policy, sign-in, hidden models and continuation groups`() {
        fun sibling(id: String, group: String = "shared") = agent(id, "codex", "astra!", ""","continuation":{"groupKey":"$group"}""")
        val accounts = listOf(
            sibling("own"), sibling("available"), sibling("hidden"), sibling("off"), sibling("other", "different"),
            sibling("signed-out").replace("\"authenticated\"", "\"unauthenticated\""),
            agent("elsewhere", "codex", "astra!", ""","continuation":{"groupKey":"shared"},"updateRequiredModels":[{"slug":"astra!","name":"Astra"}]"""),
        )
        val settings = ""","providerModelPreferences":{"hidden":{"hiddenModels":["astra!"]}},"projectSettingsOverrides":{"p":{"providerInstances":{"off":{"enabled":false}}}}"""
        val allowed = catalog("own:astra!", accounts, settings, "p")
        assertEquals(listOf("own:astra!", "available:astra!"), allowed.offers("own:astra!", "own"))
        assertEquals(listOf("own:astra!", "available:astra!", "other:astra!"), allowed.offers("own:astra!"))
    }
}
