package dev.mako.vita.protocol

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentTreeTest {
    private fun shell(id: String, parent: String?, status: String = "completed", activity: String? = null, at: Long = 10, source: String? = null) = ThreadShell(
        id, "p", id, ModelSelection("codex", "gpt-5.4"), lineage = Lineage(parent, parent?.let { "subagent" }), status = status, activityRunStatus = activity,
        latestRunId = "r-$id", createdAt = at, creationSource = source,
    )

    private fun agent(id: String, status: String, child: String? = null, run: String? = "run", at: Long = 1, origin: String = "app_owned", parentNode: String? = null) =
        Subagent(id, status, title = id, childThreadId = child, runId = run, startedAt = at, updatedAt = at, threadId = "t", origin = origin, parentNodeId = parentNode)

    private val run = Run("run", 1, "running", requestedAt = 0, startedAt = 0)

    @Test
    fun `nests grandchildren and puts busy branches first`() {
        val tree = agentTree(
            "t", listOf(run), listOf(agent("a", "completed", "ta", at = 50), agent("b", "completed", "tb", at = 5)),
            listOf(shell("ta", "t"), shell("tb", "t"), shell("tc", "tb", "running", "running")), complete = true,
        )
        assertEquals(listOf("thread:tb" to 0, "thread:tc" to 1, "thread:ta" to 0), tree.lines.map { it.key to it.depth })
        assertEquals(1, tree.running)
        assertTrue(tree.lines[0].subtreeActive)
        assertEquals(AgentStop.Thread("tc"), tree.lines[1].stop)
        assertNull("an active descendant protects its parent", tree.lines.first().removable)
        assertNull("a running child stays put", tree.lines[1].removable)
        assertEquals("ta", tree.lines.last().removable?.id)
    }

    @Test
    fun `a parked worker neither holds the turn open nor becomes removable`() {
        val task = agent("a", "idle", "child", origin = "provider_native").copy(parked = true)
        val child = shell("child", "t", "idle", source = "provider")
        fun tree(row: ThreadShell) = agentTree("t", listOf(run), listOf(task), listOf(row), complete = true)
        val ready = tree(child)
        assertEquals(0, ready.running)
        assertNull(ready.lines.single().stop)
        assertNull(ready.lines.single().removable)
        val live = tree(child.copy(activityRunStatus = "running", activityRunStartedAt = 12))
        assertEquals(1, live.running)
        val done = tree(child.copy(status = "completed", latestRunStartedAt = 12, latestRunCompletedAt = 24))
        assertEquals("child", done.lines.single().removable?.id)
        assertEquals(false, done.lines.single().subagent?.parked)
    }

    @Test
    fun `drops finished children only once the whole family is known`() {
        val agents = listOf(agent("a", "completed", "gone"), agent("b", "running", "starting"))
        assertEquals(2, agentTree("t", listOf(run), agents, emptyList(), complete = false).lines.size)
        assertEquals(listOf("thread:starting"), agentTree("t", listOf(run), agents, emptyList(), complete = true).lines.map { it.key })
    }

    @Test
    fun `deleted and archived children never appear even when their last event was active`() {
        val agents = listOf(agent("a", "completed", "a"), agent("b", "running", "b"), agent("c", "completed", "c"))
        val shells = listOf(shell("a", "t").copy(archivedAt = 12), shell("b", "t").copy(deletedAt = 13), shell("d", "t").copy(deletedAt = 14))
        val partial = agentTree("t", listOf(run), agents, shells, complete = false)
        assertEquals(listOf("thread:c"), partial.lines.map { it.key })
        assertEquals(0, partial.running)
        assertTrue(agentTree("t", listOf(run), agents, shells, complete = true).lines.isEmpty())
    }

    @Test
    fun `only an idle child of this parent can be removed and a stale snapshot cannot bring it back`() {
        val agents = listOf(agent("a", "completed", "a"))
        fun child(row: ThreadShell) = agentTree("t", listOf(run), agents, listOf(row), complete = true).lines.first().removable
        val row = shell("a", "t")
        assertEquals(row, child(row))
        assertNull(child(row.copy(runningSubagentCount = 1)))
        assertNull(child(row.copy(activeRunId = "r")))
        assertNull(child(row.copy(lineage = Lineage("t", "fork"))))
        assertNull(child(row.copy(lineage = Lineage("another", "subagent"))))
        assertTrue(agentTree("t", listOf(run), agents, listOf(row), complete = true, removed = setOf("a")).lines.isEmpty())
    }

    @Test
    fun `leaves out work of a turn that was rolled back`() {
        val undone = run.copy(status = "rolled_back")
        assertTrue(agentTree("t", listOf(undone), listOf(agent("a", "completed", "ta")), listOf(shell("ta", "t")), complete = true).lines.isEmpty())
    }

    @Test
    fun `a child the user sent on is working again`() {
        val tree = agentTree("t", listOf(run), listOf(agent("a", "completed", "ta").copy(result = "Old", completedAt = 2)), listOf(shell("ta", "t", "running", "running")), complete = true)
        assertEquals("running", tree.lines.single().status)
        assertNull(tree.lines.single().subagent!!.result)
    }

    @Test
    fun `a newer ending on the provider child closes its card and clears the stop action`() {
        val live = agent("a", "running", "c", at = 10, origin = "provider_native").copy(
            progress = "Testing", driver = "claudeAgent", nativeTaskRef = buildJsonObject { put("nativeId", "n"); put("strength", "strong") },
        )
        val ended = shell("c", "t", "completed", at = 1, source = "provider").copy(latestRunId = null, updatedAt = 30)
        fun tree(child: ThreadShell, task: Subagent = live) = agentTree("t", listOf(run), listOf(task), listOf(child), true)
        val finished = tree(ended)
        assertEquals(0, finished.running)
        with(finished.lines.single()) {
            assertEquals("completed", status)
            assertNull(subagent!!.progress)
            assertNull(stop)
            assertNull(completedAt) // A thread update is not an exact finish time.
        }
        assertEquals("failed", tree(ended.copy(status = "failed")).lines.single().status)
        for (inconclusive in listOf(
            ended.copy(updatedAt = 9), ended.copy(updatedAt = 10), ended.copy(status = "idle"),
            ended.copy(activeRunId = "r"), ended.copy(activityRunStatus = "running"),
            ended.copy(lineage = Lineage("other", "subagent")), ended.copy(creationSource = "user"),
        )) {
            assertEquals(1, tree(inconclusive).running)
        }
        assertEquals(1, tree(ended, live.copy(origin = "app_owned")).running)
        assertEquals(1, tree(ended, live.copy(updatedAt = 31)).running)
        assertEquals(1, tree(ended, live.copy(remoteChild = RemoteChild("other", "c", "Studio"))).running)
    }

    @Test
    fun `idle only means done when we saw this child finish after the latest assignment`() {
        val task = agent("a", "running", "c", at = 10, origin = "provider_native")
        val child = shell("c", "t", "idle", at = 25, source = "provider").copy(latestRunId = null)
        val root = ExecutionNode("root", rootNodeId = "root", kind = "root_turn", status = "completed", completedAt = 20)
        fun line(row: ThreadShell = child, last: ExecutionNode = root, record: Subagent = task) =
            agentTree("t", listOf(run), listOf(record), listOf(row), true, childOutcomes = mapOf("c" to last)).lines.single()
        assertEquals("completed", line().status)
        assertEquals(20L, line().completedAt)
        assertEquals("failed", line(last = root.copy(status = "failed")).status)
        assertEquals("running", line(child.copy(activityRunStatus = "running")).status)
        assertEquals("running", line(child.copy(latestRunId = "again")).status)
        assertEquals("running", line(last = root.copy(completedAt = null)).status)
        assertEquals("running", line(last = root.copy(status = "running")).status)
        assertEquals("running", line(record = task.copy(updatedAt = 21)).status)
        assertEquals("running", line(record = task.copy(startedAt = 22)).status)
    }

    @Test
    fun `native agents nest below their launcher and never offer a stop they cannot keep`() {
        val tree = agentTree("t", listOf(run), listOf(agent("a", "running", origin = "provider_native"), agent("b", "running", origin = "provider_native", parentNode = "a")), emptyList(), complete = true)
        assertEquals(listOf(0, 1), tree.lines.map { it.depth })
        assertTrue(tree.lines.all { it.stop == null })
        val strong = agent("a", "running", origin = "provider_native").copy(driver = "claudeAgent", nativeTaskRef = buildJsonObject { put("nativeId", "n"); put("strength", "strong") })
        assertEquals(AgentStop.Task("t", "a", "run", null), agentTree("t", listOf(run), listOf(strong), emptyList(), true).lines.single().stop)
        val copilot = strong.copy(driver = "githubCopilot")
        fun stop(subagent: Subagent) = agentTree("t", listOf(run), listOf(subagent), emptyList(), true).lines.single().stop
        assertEquals(AgentStop.Task("t", "a", "run", null), stop(copilot))
        assertNull(stop(copilot.copy(nativeTaskRef = buildJsonObject { put("nativeId", "n"); put("strength", "weak") })))
        assertNull(stop(copilot.copy(runId = null)))
        assertNull(stop(copilot.copy(status = "completed")))
        assertNull(stop(copilot.copy(driver = "anotherAgent")))
        assertEquals("GitHub Copilot", providerName("githubCopilot"))
    }

    @Test
    fun `survives launchers that point at each other`() {
        val agents = listOf(agent("a", "idle", origin = "provider_native", parentNode = "b"), agent("b", "idle", origin = "provider_native", parentNode = "a"))
        assertEquals(2, agentTree("t", listOf(run), agents, emptyList(), true).lines.size)
    }

    @Test
    fun `a follow-up keeps previous agents in history without counting them as active`() {
        val agents = listOf(agent("a", "running", "ta"), agent("b", "completed", "tb"), agent("c", "completed", "tc"))
        val live = agentTree("t", listOf(run), agents, emptyList(), complete = false)
        assertEquals(1, live.running)
        assertEquals(3, live.lines.size)

        val done = agents.map { it.copy(status = "completed") }
        val followUp = listOf(run.copy(status = "completed"), Run("next", 2, "running", requestedAt = 9, startedAt = 9))
        val history = agentTree("t", followUp, done, emptyList(), complete = false)
        assertEquals(0, history.running)
        assertEquals(3, history.lines.size)
        assertTrue(history.lines.all { it.status == "completed" })
    }

    @Test
    fun `finds everything below a thread that waits for the user`() {
        fun asking(id: String, parent: String, kind: String) = shell(id, parent, "running", "running").copy(pendingRuntimeRequest = PendingRequest("q-$id", kind, 1))
        val here = listOf(shell("ta", "t"), asking("tb", "ta", "command"), asking("tc", "t", "user_input"), asking("other", "x", "command")).associateBy { it.id }
        val there = listOf(shell("far", null, "running", "running").copy(lineage = Lineage(), delegatedFrom = ThreadRef("m", "t"), pendingRuntimeRequest = PendingRequest("q", "user_input", 1))).associateBy { it.id }
        val asks = childAsks(mapOf("m" to here, "n" to there), "m", "t")
        assertEquals(setOf("m:tb", "m:tc", "n:far"), asks.map { it.key }.toSet())
        assertEquals("3 subagents need you", childAsksTitle(asks))
        assertEquals("Subagent needs approval", childAsksTitle(asks.filter { it.approval }))
    }

    @Test
    fun `a workflow opens on the phase at work`() {
        fun phase(key: String, vararg statuses: String) = WorkflowPhase(
            key, key, statuses.map { RuntimeSubagent(key + it, RuntimeSubagent.Kind.WorkflowAgent, it, null, it, 0, 0) }, 0,
            if ("running" in statuses) WorkflowPhase.Tone.Working else WorkflowPhase.Tone.Completed,
        )
        val phases = listOf(phase("0", "completed"), phase("1", "running"), phase("2"))
        assertEquals("1", nextWorkflowPhase(phases, null))
        assertNull(nextWorkflowPhase(phases, "1"))
        assertEquals("0", nextWorkflowPhase(phases, "1", "0"))
        assertNull(nextWorkflowPhase(phases, "0", "0"))
    }
}
