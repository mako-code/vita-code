package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.AcpDriver
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentDraftTest {
    @Test fun `a ChatGPT subscription has an independent id and managed Codex but an existing CLI stays separate`() {
        val chat = AgentDraft("codex", " Personal ", managed = true)
        val new = chat.newId(emptySet())
        assertTrue(new.matches(Regex("codex_[a-f0-9-]{36}")))
        assertEquals(json("""{"displayName":"ChatGPT - Personal","driver":"codex","enabled":true,"config":{"enabled":true,"setupMode":"managed"}}"""), chat.instance())
        val cli = AgentDraft("codex", "Work", folder = " ~/.codex-work ", launch = "--flag")
        assertEquals("codex_work_2", cli.newId(setOf("codex", "codex_work")))
        assertEquals(json("""{"driver":"codex","displayName":"Work","enabled":true,"config":{"homePath":"~/.codex-work","setupMode":"existing","launchArgs":"--flag"}}"""), cli.instance())
        val long = AgentDraft("claudeAgent", "2x".repeat(67))
        assertTrue(long.newId(emptySet()).length <= 64)
        assertEquals("pi_2", AgentDraft("pi", "Pi").newId(setOf("pi")))
    }

    @Test fun `a local agent runs a specific program with exact arguments and no registry identity`() {
        val local = AgentDraft(AcpDriver, "Sky")
        assertEquals(AgentProblem.Command, local.problem())
        val typed = local.copy(command = " /opt/bin/sky ", arguments = listOf("two words", "", "x=y", "a\nb"), variables = listOf(ToolVariable(3, "KEY", " a secret ")))
        val request = typed.instance()
        assertEquals(json("""{"source":"local","commandPath":"/opt/bin/sky","commandArgs":["two words","","x=y","a\nb"]}"""), request["config"])
        assertEquals(json("""{"name":"KEY","value":" a secret ","sensitive":true}"""), request["environment"].arr()!!.single())
        assertFalse(typed.toString().contains("secret"))
        assertEquals(AgentProblem.Color, typed.copy(accent = "red").problem())
        assertEquals("#ABCDEF", typed.copy(accent = "#ABCDEF").instance()["accentColor"].str())
    }

    @Test fun `round trips unknown fields and stored secrets, changing only the field that was edited`() {
        val stored = json("""{"driver":"opencode","enabled":true,"displayName":"Sky","other":1,
            "config":{"serverUrl":"https://host.test","customModels":[{"id":"private"}],"serverPassword":{"valueRedacted":true}},
            "environment":[{"name":"PASS","value":"","sensitive":true,"valueRedacted":true},
              {"name":"REFERENCE","secret":{"type":"future","name":"key"},"sensitive":true,"value":""},
              {"name":"COLOR","sensitive":false,"value":"blue","future":true}]}""")
        val edited = AgentDraft.edit(ServerProvider("sky", "opencode"), stored)!!
        assertEquals(stored, edited.instance())
        val (password, reference, color) = edited.variables
        assertTrue(password.keeps && reference.keeps && !color.keeps)
        assertEquals(AgentProblem.Retained, edited.copy(variables = listOf(password.copy(name = "NEW"))).problem())
        val result = edited.copy(variables = listOf(reference, color, password.copy(value = "new"))).instance()
        assertEquals(stored["environment"].arr()!![1], result["environment"].arr()!!.first())
        assertEquals(stored["config"], result["config"])
        assertEquals(json("""{"name":"PASS","sensitive":true,"value":"new"}"""), result["environment"].arr()!!.last())
        assertNull(AgentDraft.edit(ServerProvider("sky", "opencode"), json("""{"driver":"opencode","config":"new format"}""")))
        assertNull(AgentDraft.edit(ServerProvider("sky", "codex"), stored))
    }

    @Test fun `invalid names and duplicate variables cannot be saved`() {
        val local = AgentDraft(AcpDriver, "Sky", command = "agent")
        assertEquals(AgentProblem.Name, local.copy(name = "  ").problem())
        for (key in listOf("1a", "has space", "bad=pair", "x".repeat(129))) {
            assertEquals(AgentProblem.Variable, local.copy(variables = listOf(ToolVariable(0, key, "a"))).problem())
        }
        assertEquals(AgentProblem.Twice, local.copy(variables = listOf(ToolVariable(0, "A", "a"), ToolVariable(1, " A ", "b"))).problem())
        assertEquals(AgentProblem.Value, local.copy(variables = listOf(ToolVariable(0, "TOKEN"))).problem())
        assertEquals(AgentProblem.Address, AgentDraft("opencode", "Work", endpoint = "file:///local").problem())
        assertNull(AgentDraft("opencode", "Work", endpoint = "https://my.host").problem())
    }

    @Test fun `a single project override reset keeps unrelated choices and drops an empty entry`() {
        val settings = json("""{"projectSettingsOverrides":{"p":{"other":3,"providerInstances":{"agent":{"enabled":true,"keep":1},"other":{"enabled":false}}},"elsewhere":{"notes":true}}}""")
        val patch = settings.agentProjectPatch("p", "agent", null)
        assertEquals(json("""{"projectSettingsOverrides":{"p":{"other":3,"providerInstances":{"agent":{"keep":1},"other":{"enabled":false}}}}}"""), patch)
        val empty = json("{}")
        val disabled = empty.agentProjectPatch("p", "agent", false)
        assertEquals(json("""{"projectSettingsOverrides":{"p":{"providerInstances":{"agent":{"enabled":false}}}}}"""), disabled)
        assertEquals(json("""{"projectSettingsOverrides":{"p":null}}"""), disabled.agentProjectPatch("p", "agent", null))
        assertEquals(json("""{"config":{"enabled":true,"keep":1},"enabled":true}"""),
            json("""{"config":{"enabled":false,"keep":1},"enabled":false}""").withProviderEnabled(true))
    }

    @Test fun `a sensitive value returned by an older host never appears in the form or a later write`() {
        val old = json("""{"driver":"pi","environment":[{"name":"ACCESS","value":"unexpected","sensitive":true}]}""")
        val edited = AgentDraft.edit(ServerProvider("sky", "pi"), old)!!
        assertTrue(edited.variables.single().keeps)
        assertEquals("", edited.variables.single().value)
        val sent = edited.copy(name = "New name").instance()
        assertFalse("unexpected" in sent.toString())
        assertEquals(json("""{"name":"ACCESS","value":"","sensitive":true,"valueRedacted":true}"""), sent["environment"].arr()!!.single())
    }

    @Test fun `an invalid reference can never become a literal environment variable`() {
        val store = SecretStore("studio", "work", "Team", "office")
        val key = ToolVariable(1, "KEY", "op://Work/Agent/field", store = store)
        val agent = AgentDraft(AcpDriver, "Sky", command = "sky", variables = listOf(key))
        assertEquals(json("""{"name":"KEY","sensitive":true,"value":{"provider":"work","reference":"op://Work/Agent/field"}}"""),
            agent.instance()["environment"].arr()!!.single())
        assertFalse(agent.sourcesAvailable(emptyList()))
        assertFalse("op://" in agent.toString())
        assertFalse("Work" in key.toString())
        for (invalid in listOf(key.copy(secret = false), key.copy(value = "wrong"), key.copy(value = "", savedAs = "KEY"))) {
            val draft = agent.copy(variables = listOf(invalid))
            assertEquals(AgentProblem.Reference, draft.problem())
            assertThrows(IllegalArgumentException::class.java) { draft.instance() }
        }
    }
}
