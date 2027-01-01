package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.WorkflowNode
import dev.mako.vita.protocol.WorkflowRow
import dev.mako.vita.protocol.WorkflowRun
import dev.mako.vita.protocol.WorkflowStep
import dev.mako.vita.protocol.WorkflowSubject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkflowInvestigationTest {
    private val run = WorkflowRun("r", "release", title = "Release", status = "paused", result = JsonPrimitive("unrelated"), startedAt = 1, updatedAt = 10)
    private val step = WorkflowStep("compile", "agent", "failed", detail = "Exit 17", threadId = "t",
        result = json("""{"stderr":"Module missing","private":"other data"}"""), startedAt = 2, endedAt = 9)

    private fun ThreadStage.openStep(selected: WorkflowStep) {
        val machine = host.connection
        val access = checkNotNull(machine.chatAccess.value)
        val view = WorkflowRunView(WorkflowNode(run), listOf(WorkflowRow.Beat(selected, 2, 9)))
        sheet { close -> WorkflowStepSheet(selected.name, view, access, machine, { null }, close) }
    }

    @Test fun `a failed step prepares a separate editable draft in the linked project without sending`() {
        val stage = ThreadStage()
        try {
            val shell = Script.shell()
            val extra = ProjectShell("q", "Another", workspaceRoot = "/somewhere", createdAt = 1)
            stage.show(shell.copy(projects = shell.projects + ("q" to extra)), Script.working().state())
            val machine = stage.host.connection
            val line = PlayedLine(machine)
            val existing = stage.graph.drafts.open(Drafts.task())
            existing.setText("Already typing")
            stage.openStep(step.copy(result = json("""{"stderr":"Resolving dependencies\n514 files indexed\nModule missing\nsrc/release.ts · line 42\nCompilation failed","private":"other data"}""")))
            val action = say(R.string.thread_workflow_investigate)
            assertTrue(stage.sees(action))
            stage.tap(action)
            val draftAction = say(R.string.thread_workflow_open_draft)
            assertTrue(stage.sees(draftAction))
            assertTrue(stage.opened.isEmpty())
            stage.tap(say(R.string.thread_back))
            assertTrue(stage.sees(action))
            assertTrue(stage.opened.isEmpty())
            stage.tap(action)
            assertTrue(stage.sees(say(R.string.thread_workflow_include, 5, 6)))
            stage.tap("514 files indexed")
            assertTrue(stage.sees(say(R.string.thread_workflow_include, 4, 6)))
            stage.tap("Resolving dependencies")
            assertTrue(stage.sees(say(R.string.thread_workflow_include, 5, 6)))
            stage.shot("workflow-evidence")
            stage.tap(draftAction)
            assertTrue(stage.waitFor { stage.opened.lastOrNull() is Route.NewThread })
            val route = stage.opened.last() as Route.NewThread
            val id = checkNotNull(route.draftId)
            assertEquals(Route.NewThread(machine.id, "p", draftId = id), route)
            val draft = stage.graph.drafts.open(Drafts.task(id))
            assertEquals(TaskPlace(machine.id, "p"), draft.place)
            for (part in listOf("release", "compile", "Exit 17", "Resolving dependencies", "Module missing")) assertTrue(part, part in draft.string)
            assertFalse("other data" in draft.string || "unrelated" in draft.string || "514 files indexed" in draft.string)
            draft.setText("Reworded by me")
            assertEquals("Reworded by me", draft.string)
            assertEquals("Already typing", existing.string)
            assertTrue(line.asked.none { it.method.startsWith("workflows.") || it.method in listOf("orchestration.dispatchCommand", "orchestration.launchThread") })
        } finally {
            stage.end()
        }
    }

    @Test fun `a foreign thread cannot resolve here and a project picker cannot bypass revoked access`() {
        val stage = ThreadStage()
        try {
            val shell = Script.shell()
            val archived = ProjectShell("a", "Archived project", workspaceRoot = "/old", createdAt = 1, archivedAt = 2)
            stage.show(shell.copy(projects = shell.projects + ("a" to archived)), Script.working().state())
            val machine = stage.host.connection
            val foreign = step.copy(environmentId = "abroad")
            assertEquals(null, shell.investigationProject(machine.id, run, foreign))
            val subject = WorkflowSubject("thread", address = json("""{"threadId":"t"}"""))
            assertEquals("p", shell.investigationProject(machine.id, run.copy(subject = subject), foreign))
            stage.openStep(foreign)
            val action = say(R.string.thread_workflow_investigate)
            assertTrue(stage.sees(action))
            stage.tap(action)
            stage.tap(say(R.string.thread_workflow_open_draft))
            assertTrue(stage.sees(say(R.string.thread_workflow_project)))
            assertFalse("Archived project" in stage.words())
            stage.permissions(Scope.entries.mapTo(HashSet()) { it.wire } - Scope.OrchestrationOperate.wire)
            stage.turn(200)
            stage.tap("Pocket")
            stage.turn(500)
            assertTrue(stage.opened.isEmpty())
            assertFalse(action in stage.words())
        } finally {
            stage.end()
        }
    }

    @Test fun `output is limited to complete diagnostic lines without credentials, answers or payloads`() {
        val stage = ThreadStage()
        try {
            val data = buildJsonObject {
                put("stderr", "begin\n" + "repeat\n".repeat(4_000) + "bad import\nexport ACCESS_TOKEN=private1\n" +
                    "Authorization: Bearer private2\npassword: private3\nhttps://host.test/path?auth=private4\n" +
                    "ghp_abcdefghijklmnopqrstuvwxyzABCDEFGHIJ\n\u001b[31mBad type\u001b[0m")
                put("other", "private5")
                put("output", "a".repeat(50_000))
            }
            val evidence = WorkflowEvidence(run, step.copy(detail = "Exit 17\n" + "at build.ts\n".repeat(4_000), result = data))
            val draft = evidence.draft()
            assertTrue("Bad type" in draft && "bad import" in draft && "Exit 17" in draft)
            assertTrue(evidence.lines.none { "begin" in it || "private" in it || "ghp_" in it || "host.test" in it })
            assertTrue(draft.lines().size <= 7 && draft.length < 3_000)
            val answer = WorkflowEvidence(run, step.copy(kind = "ask", detail = "private answer", said = "private answer", result = JsonPrimitive("private answer")))
            assertTrue(answer.lines.isEmpty())
            assertFalse("private answer" in answer.draft())
            val many = WorkflowEvidence(run, step.copy(result = JsonPrimitive((1..80).joinToString("\n") { "line #$it" })))
            assertEquals(24, many.lines.size)
            assertEquals(24, many.lines.distinct().size)
            assertEquals(7, many.draft((-1..100).toSet()).lines().size)
            assertEquals(1, many.draft(emptySet()).lines().size)
            assertEquals(listOf("> Exit 17", "> line #80"), many.draft(setOf(23, 0, -1, 24)).lines().drop(1))
        } finally {
            stage.end()
        }
    }
}
