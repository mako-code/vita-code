package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/** Events as `packages/contracts/src/server.ts` describes them. Each one names its content in its own way. */
class ServerConfigTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!
    @Test
    fun `default model honors migration, cleared overrides and unavailable accounts`() {
        val project = ProjectShell("p", "Shop", workspaceRoot = "/project", createdAt = 0L,
            defaultModelSelection = ModelSelection("work", "old"))
        val computer = ModelSelection("work", "general")
        val own = ModelSelection("work", "specific")
        fun resolve(folded: Boolean, overrideValue: String = ""): ModelSelection? {
            val config = ServerConfig.of(json("""{
                "settings":{"projectSettingsFolded":$folded, "defaultModelSelection":{"instanceId":"work","model":"general"},
                "projectSettingsOverrides":{"p":{$overrideValue}}},
                "providers":[{"instanceId":"work","driver":"codex","models":[{"slug":"specific"},{"slug":"general"},{"slug":"old"}]}]
            }"""))
            return config.defaultModel(project, ModelCatalog.of(config, "p", null))
        }
        val specific = """"defaultModelSelection":{"instanceId":"work","model":"specific"}"""
        assertEquals(project.defaultModelSelection, resolve(false))
        assertEquals(computer, resolve(true))
        assertEquals(own, resolve(false, specific))
        assertEquals(own, resolve(true, specific))
        assertNull(resolve(false, """"defaultModelSelection":null"""))
        assertEquals(computer, resolve(true, specific.replace("work", "removed")))
    }

    private val before = ServerConfig.of(json("""{"providers":[],"settings":{"a":1}}"""))

    private fun agent(id: String, version: Int, skill: String = "Reviews a change") = """{"instanceId":"$id","driver":"codex","version":"$version","models":[{"slug":"m","capabilities":{"optionDescriptors":[{"id":"effort","type":"select","options":[{"id":"low"}]}]}}],
        "slashCommands":[{"name":"compact"}],"skills":[{"name":"review","description":"$skill","path":"/s","enabled":true}],"workspaceSnapshots":[{"cwd":"/w","slashCommands":[{"name":"compact"}],"skills":[{"name":"review","description":"$skill","path":"/s","enabled":true}]}]}"""
    private fun statuses(vararg agents: String) = json("""{"version":1,"type":"providerStatuses","payload":{"providers":[${agents.joinToString()}]}}""")

    @Test
    fun `the accounts of a hub arrive, and a new snapshot keeps them`() {
        val config = applyConfigEvent(before, json("""{"version":1,"type":"usageLimitSourcesUpdated","payload":{"sources":[{"id":"hub","kind":"cliproxy","label":"Hub","checkedAt":"2026-12-22T16:00:00.000Z","accounts":[]}]}}"""))
        assertEquals("Hub", config?.hubs?.single()?.label)
        assertEquals("Hub", applyConfigEvent(config, json("""{"version":1,"type":"snapshot","config":{"providers":[]}}"""))?.hubs?.single()?.label)
    }

    @Test
    fun `a busy computer says so, and a snapshot that does not know leaves it at that`() {
        val pressure = applyPressureEvent(null, json("""{"version":1,"type":"hostPressureUpdated","payload":{"cpu":"severe"}}"""))
        assertEquals("severe", pressure?.cpu)
        assertSame(pressure, applyPressureEvent(pressure, json("""{"version":1,"type":"snapshot","config":{"providers":[]}}""")))
        assertEquals("none", applyPressureEvent(pressure, json("""{"version":1,"type":"snapshot","config":{"hostPressure":{"cpu":"none"}}}"""))?.cpu)
        val mac = applyPressureEvent(pressure, json("""{"version":1,"type":"hostPressureUpdated","payload":{"cpu":"severe","macOSMemory":{"since":5}}}"""))
        assertNotSame("only what macOS says about its memory is new", pressure, mac)
        assertEquals(false, pressure == mac)
    }

    @Test
    fun `agents and settings are replaced`() {
        assertEquals("codex", applyConfigEvent(before, json("""{"version":1,"type":"providerStatuses","payload":{"providers":[{"instanceId":"codex"}]}}"""))?.providers?.single()?.instanceId)
        assertEquals("2", applyConfigEvent(before, json("""{"version":1,"type":"settingsUpdated","payload":{"settings":{"a":2}}}"""))?.settings?.get("a").toString())
        assertNull("nothing can change before the first snapshot", applyConfigEvent(null, statuses(agent("a", 1))))
    }

    @Test
    fun `an agent that comes without its lists keeps those it had`() {
        val first = applyConfigEvent(before, statuses(agent("a", 1), agent("b", 1)))!!
        fun deltas(vararg agents: String) = json("""{"version":1,"type":"providerStatusDeltas","payload":{"providers":[${agents.joinToString()}]}}""")
        val next = applyConfigEvent(first, deltas("""{"instanceId":"b","driver":"codex","version":"1","slashCommands":[]}""", """{"instanceId":"a","driver":"codex","version":"2"}""", """{"instanceId":"c","driver":"codex"}""", agent("d", 1)))!!
        assertEquals("in the order they came, without one that nobody knows the lists of", listOf("b", "a", "d"), next.providers.map { it.instanceId })
        val (b, a) = next.providers
        assertEquals("2", a.version)
        assertSame(first.providers[0].models, a.models)
        assertSame(first.providers[0].skills, a.skills)
        assertEquals("one that is empty now is", emptyList<AgentCommand>(), b.commands)
        assertSame(first.providers[1].skills, b.skills)
        assertEquals("an update that comes whole leaves nothing over", emptyList<AgentSkill>(), applyConfigEvent(first, statuses("""{"instanceId":"a"}"""))!!.providers.single().skills)
    }

    @Test
    fun `a look that found nothing new only changes when it was`() {
        val limits = """{"checkedAt":"2026-12-22T16:00:00.000Z","windows":[]}"""
        val first = listOf(
            json("""{"version":1,"type":"providerStatuses","payload":{"providers":[{"instanceId":"a","usageLimits":$limits},{"instanceId":"b","usageLimits":$limits}]}}"""),
            json("""{"version":1,"type":"usageLimitSourcesUpdated","payload":{"sources":[{"id":"hub","kind":"cliproxy","label":"Hub","checkedAt":"2026-12-22T16:00:00.000Z","accounts":[{"id":"x","driver":"codex","usageLimits":$limits},{"id":"y","driver":"codex","usageLimits":$limits}]}]}}"""),
        ).fold(before as ServerConfig?, ::applyConfigEvent)!!
        assertEquals("2026-12-22T16:00:00.000Z", first.providers[0].limits?.checkedAt)
        val later = "2026-12-22T17:00:00.000Z"
        val next = applyConfigEvent(first, json("""{"version":1,"type":"checkStampsUpdated","payload":{"providers":[{"instanceId":"a","checkedAt":"$later","usageLimitsCheckedAt":"$later"}],"usageLimitSources":[{"id":"hub","checkedAt":"$later","accounts":[{"index":1,"id":"y","checkedAt":"$later"}]}]}}"""))!!
        assertEquals(listOf(later, "2026-12-22T16:00:00.000Z"), next.providers.map { it.limits?.checkedAt })
        assertEquals(later, next.hubs.single().checkedAt)
        assertEquals(listOf("2026-12-22T16:00:00.000Z", later), next.hubs.single().accounts.map { it.limits.checkedAt })
        assertSame("a stamp nobody shows is no news", next, applyConfigEvent(next, json("""{"version":1,"type":"checkStampsUpdated","payload":{"providers":[{"instanceId":"a","checkedAt":"2026-12-22T18:00:00.000Z"}]}}""")))
    }

    @Test
    fun `what a server says again stays the same object`() {
        val first = applyConfigEvent(before, statuses(agent("a", 1), agent("b", 1)))!!
        assertSame("the same news is no news", first, applyConfigEvent(first, statuses(agent("a", 1), agent("b", 1))))
        val next = applyConfigEvent(first, statuses(agent("a", 2), agent("b", 1)))!!
        assertEquals("2", next.providers[0].version)
        assertSame(first.providers[0].skills, next.providers[0].skills)
        assertSame(first.providers[0].models, next.providers[0].models)
        assertSame(first.providers[0].folders[0], next.providers[0].folders[0])
        assertSame(first.providers[1], next.providers[1])
        assertSame(first.settings, next.settings)
        assertSame("a folder with the same skills has the same list", next.providers[0].skills, next.providers[0].folders[0].skills)
        assertEquals("Finds bugs", applyConfigEvent(next, statuses(agent("a", 2, "Finds bugs")))!!.providers.single().skills.single().description)
    }

    @Test
    fun `a task written before the settings were known works where new tasks do, unless its place was chosen`() {
        val project = ProjectShell("p", "P", workspaceRoot = "/w/p", repositoryIdentity = RepositoryIdentity("k"), createdAt = 1)
        val place = TaskPlace("e", "p")
        fun config(own: String = "{}") = ServerConfig.of(json("""{"newProjectsRoot":"/new","settings":{"defaultThreadEnvMode":"worktree","newWorktreesStartFromOrigin":true,"projectSettingsOverrides":{"p":$own}}}"""))
        assertEquals(place.copy(newWorktree = true, fromRemote = true), config().settled(place, project, true))
        assertEquals(place, config("""{"defaultThreadEnvMode":"local"}""").settled(place, project, true))
        assertEquals("nothing to branch from yet", place, config().settled(place, project.copy(workspaceRoot = "/new/p"), false))
        assertEquals("no repository", place, config().settled(place, project.copy(repositoryIdentity = null), true))
        assertEquals("nothing is said", place.copy(newWorktree = true), before.settled(place.copy(newWorktree = true), project, true))
        for (chosen in listOf(place.copy(branch = "dev", branchChosen = true), place.copy(worktreePath = "/w/tree"), place.copy(pullRequest = "https://github.com/o/r/pull/7"))) assertEquals(chosen, config().settled(chosen, project, true))
    }
}
