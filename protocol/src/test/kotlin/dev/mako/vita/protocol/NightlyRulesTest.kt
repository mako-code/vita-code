package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NightlyRulesTest {
    private fun config(vararg agents: String, more: String = "") = ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[${agents.joinToString()}]$more}""").obj()!!)
    private fun agent(status: String, more: String = "") = """{"instanceId":"a","driver":"codex","enabled":true,"installed":true,"version":"1","auth":{"status":"authenticated"},"models":[{"slug":"m"}],"status":"$status"$more}"""

    @Test
    fun `knows whether a computer can start a thread, and when it can't tell yet`() {
        assertNull("not connected", agentReady(false, config(agent("ready")), "p"))
        assertNull(agentReady(true, null, "p"))
        assertEquals(true, agentReady(true, config(agent("ready")), "p"))
        assertEquals(false, agentReady(true, config(), "p"))
        assertEquals(false, agentReady(true, config(agent("error")), "p"))
        assertEquals("a warning about something else", true, agentReady(true, config(agent("warning")), "p"))
        assertEquals(false, agentReady(true, config(agent("ready").replace("authenticated", "unauthenticated")), "p"))
        assertNull("the first check is on its way", agentReady(true, config(agent("warning").replace("\"installed\":true", "\"installed\":false")), "p"))
        assertEquals(false, agentReady(true, config(agent("ready"), more = ""","managedPolicy":{"limits":{"providers":{"allowedDrivers":["claudeAgent"]}}}"""), "p"))
        val off = ""","settings":{"projectSettingsOverrides":{"p":{"providerInstances":{"a":{"enabled":false}}}}}"""
        assertEquals("off for this project only", listOf(false, true), listOf("p", "q").map { agentReady(true, config(agent("ready"), more = off), it) })
        assertEquals("one backend is enough", true, agentReady(true, config(agent("warning", ""","subProviders":[{"name":"x"},{"name":"y","unavailableReason":"no key"}]""").replace("{\"slug\":\"m\"}", "{\"slug\":\"m\",\"subProvider\":\"x\"}")), "p"))
    }

    @Test
    fun `moves only to a computer that is known to be able`() {
        fun member(host: String, archived: Long? = null) = ProjectMember(host, ProjectShell("p", "Shop", workspaceRoot = "/$host/shop", createdAt = 1, archivedAt = archived))
        val all = listOf(member("a"), member("b"), member("c"), member("d", archived = 2))
        fun at(vararg ready: Pair<String, Boolean?>) = withAgent(all[0], all) { ready.toMap()[it.environmentId] }.environmentId
        assertEquals("a", at("a" to true, "b" to true))
        assertEquals("not known yet", "a", at("a" to null, "b" to true))
        assertEquals("c", at("a" to false, "b" to null, "c" to true))
        assertEquals("a", at("a" to false, "b" to false, "d" to true))
    }

    @Test
    fun `accents don't matter in models and folders`() {
        val apart = "Cafe\u0301"
        fun model(name: String) = CatalogModel("i", "slug-$name", name, null, null, "P", "d", default = false, legacy = false, hidden = false, custom = false, audio = false, aliases = emptyList(), options = null, favorite = false)
        for (name in listOf("Café", apart)) for (query in listOf("cafe", "Café", apart)) {
            assertEquals("$query in $name", 1, searchModels(listOf(model(name), model("Other")), query).size)
            assertEquals("@$query in $name", 1, mentionModels(listOf(model(name), model("Other")), query).size)
        }
        val folders = listOf("Übungen", "my-café", apart, ".cache", "Pictures")
        fun found(typed: String) = matchingFolders(folders, typed) { it }
        assertEquals(listOf(apart, "my-café"), found("cafe"))
        assertEquals(listOf("Übungen"), found("ubu"))
        assertEquals(listOf("Pictures"), found("pct"))
        assertEquals(listOf(".cache"), found(".c"))
        assertEquals(4, found("").size)
        assertEquals("/Users/sam/" to "caf", splitTypedPath("/Users/sam/caf"))
        assertEquals("C:\\Users\\" to "", splitTypedPath("C:\\Users\\"))
    }

    @Test
    fun `pages of a repository clone it, and other pages stay as they are`() {
        for (page in listOf("tags", "branches", "compare/main...dev", "discussions/4", "blame/main/a.kt", "raw/main/a.kt", "releases/tag/v1?x=1#y", "pulls", "?tab=readme-ov-file#readme"))
            assertEquals(page, "https://github.com/o/r", cloneUrl("https://github.com/o/r/$page"))
        for (page in listOf("https://github.com/orgs/acme/discussions", "https://github.com/pulls/review-requested?query=foo", "https://github.com/o/r/commit-list")) assertEquals(page, page, cloneUrl(page))
        assertEquals("https://github.com/o/r.git", cloneUrl("https://github.com/o/r.git?ref=main"))
        assertEquals("https://token@acme.ghe.com:8443/o/r", cloneUrl("https://token@acme.ghe.com:8443/o/r/releases/tag/v1?x=1#y"))
        assertTrue(cloneUrl("https://gitlab.com/users/team/repo") == "https://gitlab.com/users/team/repo")
    }

    @Test
    fun `a model shortens its name without losing it`() {
        fun chip(name: String, short: String? = null) = modelChipName(CatalogModel("i", "s", name, short, null, "P", "codex", default = false, legacy = false, hidden = false, custom = false, audio = false, aliases = emptyList(), options = null, favorite = false))
        assertEquals("Opus 5.6", chip("Claude Opus 5.6"))
        assertEquals("Opus 5.6", chip("Claude Opus 5.6", "Claude Opus 5.6"))
        assertEquals("GPT-6.3 Astra", chip("GPT-6.3 Astra"))
        assertEquals("GPT-6.3 Astra", chip("GPT-6.3 Astra", "6.3 Astra"))
        assertEquals("o5", chip("o5"))
    }
}
