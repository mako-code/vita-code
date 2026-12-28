package dev.mako.vita.protocol

import java.time.Instant
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkSubagentTest {
    private fun at(iso: String) = Instant.parse(iso).toEpochMilli()
    private val start = at("2026-08-01T10:00:00Z")
    private val end = at("2026-08-01T10:00:09Z")

    private fun coordinator(workflow: SubagentWorkflow?, status: String = "running", completedAt: Long? = null) = Subagent(
        id = "coordinator", status = status, title = "probe", prompt = "export const meta = …", model = "claude-opus-5[1m]",
        startedAt = start, completedAt = completedAt, updatedAt = start + 5_000, workflow = workflow,
    )

    private fun member(index: Int = 1, state: String = "running", label: String = "alpha:one", phaseIndex: Int = 1, phaseTitle: String = "Alpha") =
        SubagentWorkflow.Agent(index = index, label = label, state = state, phaseIndex = phaseIndex, phaseTitle = phaseTitle)

    @Test
    fun `prefers progress for live work and the result for finished work`() {
        val result = "Found two\n  problems"
        assertEquals("Reading files", subagentDetailPreview("running", result, "Reading files"))
        assertEquals("Found two problems", subagentDetailPreview("completed", result, "Reading files"))
        assertEquals("Last progress", subagentDetailPreview("failed", " ", "Last progress"))
        assertNull(subagentDetailPreview("pending"))
    }

    @Test
    fun `cuts long text without splitting a character`() {
        fun preview(prefix: Int, grapheme: String) = subagentDetailPreview("running", progress = "a".repeat(prefix) + grapheme + "x".repeat(9))
        assertEquals("a".repeat(278) + "…", preview(278, "🇺🇸"))
        assertEquals("a".repeat(276) + "…", preview(276, "👩‍💻"))
        assertEquals("a".repeat(279) + "…", preview(279, "e\u0301"))
        assertEquals("x".repeat(75) + "...", promptTitle("x".repeat(75) + "🇺🇸 and more"))
        assertEquals("x".repeat(72) + "...", promptTitle("x".repeat(72) + "👨‍👩‍👧 and more"))
    }

    @Test
    fun `drops Markdown and keeps the words`() {
        val result = "Summary.\n\n## Follow-up\n**Result:** fixed *all* of `snake_case`\n- see [docs](https://a.dev)"
        val text = "Summary. Follow-up Result: fixed all of snake_case see docs"
        assertEquals(text, subagentCardDetail(result))
        assertEquals(text, subagentCardPreview("completed", result))
        assertEquals("Reading files", subagentCardPreview("running", progress = "_Reading_ files"))
        for (literal in listOf(
            "The parser treats # as a comment marker.",
            "Issue #12: 2 * 3 * 4 = 24 and a*b*c",
            "Matched src/**/*.ts and test/**/*.ts, then *.ts,*.js",
            "Renamed my_var_name in __init__.py and _private_ones",
        )) {
            assertEquals(literal, subagentCardDetail(literal))
            assertEquals(literal, subagentCardPreview("completed", literal))
        }
        assertEquals("Added __init__.py under src/**/*.ts", subagentCardDetail("**Added** `__init__.py` under `src/**/*.ts`"))
    }

    @Test
    fun `hides the placeholder a child task ends with`() {
        val result = "Child task ended with status completed"
        assertNull(subagentCardDetail(result))
        assertNull(subagentCardPreview("completed", result))
    }

    @Test
    fun `titles and counts read as words`() {
        assertEquals("Code Review", formatSubagentDisplayTitle("Subagent: /root/plan/code_review"))
        assertEquals("fix it", formatSubagentDisplayTitle("fix it"))
        assertEquals(SubagentGroupSummary("Kicked off 2 subagents", active = true, failed = true), subagentGroupSummary(listOf("running", "failed")))
        assertEquals("1 working · 2 done · 1 stopped", summarizeSubagentStatuses(listOf("completed", "running", "cancelled", "completed")))
    }

    @Test
    fun `a member keeps its own end, state and model`() {
        val workflow = SubagentWorkflow(
            agents = listOf(
                member(state = "completed").copy(
                    model = "claude-opus-5[1m]", effort = "xhigh", speed = "standard", startedAt = start, durationMs = 1500,
                    completedAt = start + 4_432, totalTokens = 71_141, toolCalls = 3, prompt = "Reply with exactly: A1", result = "A1",
                ),
                member(2, "failed").copy(stopped = true, result = "Stopped"),
                member(3, "failed").copy(result = "Boom"),
                member(4, "completed").copy(cached = true),
            ),
        )
        val (_, settled, stopped, failed, reused) = projectedSubagentsToRuntime(listOf(coordinator(workflow, "completed", end)))
        assertEquals("cancelled" to null, stopped.status to stopped.error)
        assertEquals("failed" to "Boom", failed.status to failed.error)
        assertEquals(Triple(true, false, null), Triple(reused.cached, failed.cached, reused.usage))
        assertEquals(start + 4_432, settled.completedAt)
        assertEquals(SubagentUsage(71_141, 3, 1500), settled.usage)
        assertEquals(
            ModelSelection("claudeAgent", "claude-opus-5[1m]", workJson("""[{"id":"effort","value":"xhigh"},{"id":"fastMode","value":false}]""")),
            workflowMemberModelSelection(settled, "claudeAgent"),
        )
        assertNull(workflowMemberModelSelection(stopped, "claudeAgent"))
    }

    @Test
    fun `unfinished members end with their workflow`() {
        val workflow = SubagentWorkflow(agents = listOf(member(), member(2, "queued"), member(3, "completed").copy(startedAt = start, durationMs = 1500)))
        val members = deriveWorkflowGroups(projectedSubagentsToRuntime(listOf(coordinator(workflow, "completed", end)))).single().phases.flatMap { it.members }
        assertEquals(listOf("completed", "completed", "completed"), members.map { it.status })
        assertEquals(listOf(end, end, start + 1_500), members.map { it.completedAt })
    }

    @Test
    fun `members are grouped by phase`() {
        val workflow = SubagentWorkflow(
            name = "probe-wf",
            phases = listOf(SubagentWorkflow.Phase(1, "Alpha"), SubagentWorkflow.Phase(2, "Beta")),
            agents = listOf(member(state = "completed"), member(2, "failed"), member(3, phaseIndex = 2), member(4, "queued", phaseIndex = 2)),
        )
        val group = deriveWorkflowGroups(projectedSubagentsToRuntime(listOf(coordinator(workflow)))).single()
        assertEquals(
            listOf("Alpha" to SubagentWorkflowGroup.PhaseState.Done, "Beta" to SubagentWorkflowGroup.PhaseState.Running),
            group.phases.map { it.title to it.state },
        )
        assertEquals(listOf(2, 0), group.phases.map { it.settledCount })
        assertEquals(emptyList<RuntimeSubagent>(), group.unphasedMembers)
    }

    @Test
    fun `a model outside the catalog takes the name of its selection`() {
        val model = CatalogModel(
            "antigravity", "gemini-4-neon", "Gemini Neon", null, null, "Antigravity", "antigravity",
            default = false, legacy = false, hidden = false, custom = false, audio = false, aliases = emptyList(), options = null, favorite = false,
        )
        val provider = CatalogProvider(
            "antigravity", "Antigravity", "antigravity", null, listOf(model), null, null, emptyList(), emptyMap(), null, null, emptyList(), emptyList(),
        )
        val metadata = resolveSubagentMetadata("gemini-4-neon-high", ModelSelection("antigravity", "gemini-4-neon"), provider)
        assertEquals("Neon" to "gemini-4-neon", metadata.modelLabel to metadata.modelSlug)
        assertEquals("gemini-4-neon-high", resolveSubagentMetadata("gemini-4-neon-high", provider = provider).modelSlug)
        assertEquals("Claude Opus 4.6", resolveSubagentMetadata("claude-opus-4-6").modelLabel)
        assertEquals("GPT-5.3-Codex", resolveSubagentMetadata("gpt-5.3-codex").modelLabel)
        assertEquals("Not reported", resolveSubagentMetadata(null).modelLabel)
    }

    private val script = "// probe\nexport const meta = { name: \"probe-wf\" };\nconst GROUPS = [];"
    private val childThread =
        workJson("""{"id":"child","creationSource":"provider","lineage":{"parentThreadId":"parent","relationshipToParent":"subagent","rootThreadId":"parent"}}""") as JsonObject

    @Test
    fun `a workflow's thread opens with its plan and members`() {
        val workflow = SubagentWorkflow("probe-wf", phases = listOf(SubagentWorkflow.Phase(1, "Alpha")), agents = listOf(member().copy(childThreadId = "member-1")))
        val row = coordinator(workflow).copy(title = "Run the alpha workflow", childThreadId = "child", driver = "claudeAgent")
        val opening = resolveWorkflowOpening(childThread, listOf(WorkflowMessage("message-1", "user", script, true)), listOf(row))!!
        assertEquals(listOf("message-1", script, "probe-wf", "Run the alpha workflow"), listOf(opening.messageId, opening.script, opening.name, opening.description))
        assertEquals(listOf(Triple("alpha:one", "running", "member-1")), opening.group!!.phases.single().members.map { Triple(it.title, it.status, it.childThreadId) })
        assertEquals(WorkflowOpeningHeadline("probe-wf", "Run the alpha workflow", "1 agent · 1 working"), workflowOpeningHeadline(opening))
    }

    @Test
    fun `other threads do not open a workflow`() {
        val brief = listOf(WorkflowMessage("message-1", "user", "Audit the last five commits."))
        assertNull(resolveWorkflowOpening(childThread, brief, listOf(coordinator(null).copy(childThreadId = "child"))))
        val listed = JsonObject(childThread + ("lineage" to workJson("""{"parentThreadId":null,"relationshipToParent":null}""")))
        assertNull(resolveWorkflowOpening(listed, listOf(WorkflowMessage("message-1", "user", script)), null))
        assertEquals("parent", workflowOpeningParentThreadId(childThread, listOf(WorkflowMessage("m", "user", script))))
        assertFalse(isWorkflowScriptMessage("user", "Explain `export const meta`."))
        assertFalse(isWorkflowScriptMessage("assistant", script))
        assertFalse(isWorkflowScriptMessage("user", script, workflowScript = false))
        assertTrue(isWorkflowScriptMessage("user", "// a\r// b\u2028/* c\n * d */\r\n$script"))
        assertFalse(isWorkflowScriptMessage("user", "// export const meta = {}"))
        assertFalse(isWorkflowScriptMessage("user", ("/".repeat(40) + "\n").repeat(40) + "const x = 1;"))
        assertFalse(isWorkflowScriptMessage("user", "/**/".repeat(200) + "const x = 1;"))
    }

    @Test
    fun `a wake joins only the turn that launched its subagent`() {
        val matcher = createSubagentWakeMatcher()
        matcher.record(workItem("subagent").copy(subagentId = "task", childThreadId = "child"), "run-1")
        fun notice(source: String) = workItem("notification").copy(outcome = "completed", source = workJson(source))
        val delegated = notice("""{"kind":"delegated_task","taskIds":["task"]}""")
        assertTrue(matcher.matches(delegated, "run-1"))
        assertFalse(matcher.matches(delegated, "run-2"))
        assertFalse(matcher.matches(delegated.copy(outcome = "updated"), "run-1"))
        val child = notice("""{"kind":"subagent","childThreadId":"child"}""")
        assertTrue(matcher.matches(child, "run-1"))
        assertFalse(matcher.matches(child.copy(sourceRunId = "run-2"), "run-1"))
        val remote = workItem("subagent", "running").copy(remoteChild = RemoteChild("env", "far"))
        val ordinary = listOf(remote, remote, workItem("subagent", "waiting"), workItem("subagent"))
        assertEquals(FeedEntry.AgentCount(2, 3), countSubagentTurnItems(ordinary))
        val jobs = listOf(remote.copy(status = "completed"), remote, workItem("subagent", "running").copy(subagentId = "phones"))
        val workflows = mapOf("phones" to FeedEntry.AgentCount(2, 4), "other-run" to FeedEntry.AgentCount(2, 3))
        assertEquals(FeedEntry.AgentCount(3, 5), countSubagentTurnItems(jobs, workflows))
    }
}
