package dev.mako.vita.code.thread

import org.robolectric.annotation.Config
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.junit.runner.RunWith
import org.junit.Before
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import java.io.File
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.Language
import android.app.Application
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.WorkflowNode
import dev.mako.vita.protocol.WorkflowQuestion
import dev.mako.vita.protocol.WorkflowRow
import dev.mako.vita.protocol.WorkflowRun
import dev.mako.vita.protocol.WorkflowStep
import dev.mako.vita.protocol.pausedAt
import dev.mako.vita.protocol.workflowFeed
import dev.mako.vita.protocol.workflowTimeline
import org.junit.Assert.assertEquals
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class WorkflowTimelineTest {
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))

    private fun step(name: String, kind: String, from: Long, to: Long?, status: String = if (to == null) "running" else "completed", result: String? = null, detail: String? = null) =
        WorkflowStep(name, kind, status, detail = detail, result = result?.let(WireJson::parseToJsonElement), startedAt = from * 1_000, endedAt = to?.times(1_000))

    private fun node(status: String, ended: Long? = null, questions: List<String> = emptyList(), detail: String? = null) = WorkflowNode(
        WorkflowRun("r", "release", title = "Release", status = status, detail = detail, startedAt = 0, updatedAt = 60_000, endedAt = ended?.times(1_000)),
        questions = questions.map { WorkflowQuestion("r", it, askedAt = 0) },
    )

    private fun lines(node: WorkflowNode, session: String?, vararg steps: WorkflowStep): List<TimelineLine> {
        val rows: List<WorkflowRow> = workflowFeed(workflowTimeline(node.run, steps.toList(), emptyList(), 60_000))
        return timelineOf(node, rows, session, rows.pausedAt(node.run.status))
    }

    @Test
    fun `tells who answered and whose answer it was`() {
        val answer = """{"choice":"Ship","answeredBy":"Pixel","answeredBySession":"mine"}"""
        val steps = arrayOf(step("ask", "ask", 0, 2, result = answer), step("gone", "ask", 3, 4, result = """{"withdrawn":{"by":"release"}}"""))
        assertEquals(listOf("You answered Ship", "Withdrawn by release"), lines(node("running"), "mine", *steps).map { it.aside })
        assertEquals("Pixel answered Ship", lines(node("running"), "other", *steps)[0].aside)
    }

    @Test
    fun `a question stands under its step, and by itself without one`() {
        val shown = lines(node("waiting", questions = listOf("ship", "other")), null, step("build", "agent", 0, 5), step("ship", "ask", 5, null))
        assertEquals(listOf(null, "ship", "other"), shown.map { it.question?.name })
        assertEquals(listOf(StepTone.Done, StepTone.Input, StepTone.Input), shown.map { it.tone })
        assertEquals(listOf(false, true, true), shown.map { it.rail.above })
        assertEquals(true, shown.last().rail.below)
    }

    @Test
    fun `parallel steps leave the stem and come back to it`() {
        val shown = lines(node("completed", ended = 9), null, step("a", "agent", 0, 5), step("b", "agent", 0, 6), step("c", "agent", 1, 4), step("d", "agent", 7, 9))
        assertEquals(listOf(null, Rail.Branch.First, Rail.Branch.Middle, Rail.Branch.Last, null), shown.map { it.rail.branch })
        assertEquals("3 in parallel", shown[0].name)
        assertEquals("6s", shown[0].time)
        assertEquals(false, shown.last().rail.below)
    }

    @Test
    fun `a pause stands at the step that failed, else on its own`() {
        val failed = lines(node("paused"), null, step("build", "agent", 0, 5, "failed", detail = "exit 1. More words."))
        assertEquals(listOf("exit 1." to true), failed.map { it.aside to it.pause })
        assertEquals(listOf("Paused" to true), lines(node("paused"), null).map { it.name to it.pause })
        assertEquals("Cancelled" to "superseded", lines(node("cancelled", ended = 1, detail = "superseded"), null).last().let { it.name to it.aside })
    }
}
