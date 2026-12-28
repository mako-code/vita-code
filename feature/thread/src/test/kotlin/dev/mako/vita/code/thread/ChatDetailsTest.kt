package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Ask
import dev.mako.vita.code.ui.menu.Entry
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Page
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.ModelSwitch
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.ServerModel
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.code.ui.sign.AgentSign
import dev.mako.vita.protocol.WorkflowRun
import dev.mako.vita.protocol.WorkflowSnapshot
import dev.mako.vita.protocol.WorkflowSummary
import dev.mako.vita.protocol.buildThreadFeed
import dev.mako.vita.protocol.handoffTo
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the details of a chat decide before anything is drawn. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ChatDetailsTest {
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))

    private fun steps(write: Script.() -> Unit): List<Line> =
        buildThreadFeed(Script().apply { turn("Check it"); write() }.state()).filterIsInstance<FeedEntry.Group>().flatMap { it.activities }.map { Line.Step("step:${it.id}", it) }

    @Test fun `handoffs identify the selected instance even when two accounts use the same model`() {
        val work = ServerProvider("work", driver = "codex", displayName = "Work")
        val own = work.copy(instanceId = "own", auth = ServerProvider.Auth(label = "Personal"))
        val providers = ServerConfig(listOf(work, own))
        val from = handoffSide(providers, "own", "gpt-5")
        val to = handoffSide(providers, "work", "gpt-5")
        assertEquals(from.name, to.name)
        assertEquals(AgentSign.Hexagon, from.sign)
        assertEquals("Personal", from.account)
        assertEquals("Work", to.account)
        assertNull(handoffSide(providers, "gone", "gpt-5").account)
    }

    @Test fun `a switch to the same model names the account even when both sign-ins say ChatGPT`() {
        val auth = ServerProvider.Auth(label = "ChatGPT")
        val own = ServerProvider("codex", driver = "codex", displayName = "Codex", auth = auth, models = listOf(ServerModel("astra", "GPT-6.3-Astra")))
        val work = own.copy(instanceId = "work", displayName = "Work CLI")
        val config = ServerConfig(listOf(own, work))
        val before = ModelSelection("codex", "astra")
        val after = before.copy(instanceId = "work", options = Json.parseToJsonElement("""[{"id":"reasoningEffort","value":"high"}]"""))
        assertEquals("Now with Work CLI", switchLabel(config, ModelSwitch(before, after)))
        assertEquals("Codex", handoffSide(config, before.instanceId, before.model).account)
        assertEquals("Work CLI", handoffSide(config, after.instanceId, after.model).account)
        assertEquals("Effort changed for GPT-6.3-Astra", switchLabel(config, ModelSwitch(before, after.copy(instanceId = "codex"))))
        val other = after.copy(options = Json.parseToJsonElement("""{"fastMode":false,"reasoningEffort":"high"}"""))
        assertNull(switchLabel(config, ModelSwitch(after, other)))
    }

    @Test fun `the next message names the destination before sending and skips rolled back switches`() {
        val own = ServerProvider("codex", driver = "codex", displayName = "Codex")
        val work = own.copy(instanceId = "work", displayName = "Work CLI", models = listOf(ServerModel("astra", "GPT-6.3-Astra")))
        val config = ServerConfig(listOf(own, work))
        val failed = Run("r1", 1, "failed", requestedAt = 1, startedAt = 2, modelSelection = ModelSelection("codex", "astra"))
        val target = ModelSelection("work", "astra")
        val undone = failed.copy(id = "r2", status = "rolled_back", modelSelection = target)
        val error = TurnItem("e", "error", "t", "r1", ordinal = 2, status = "failed", updatedAt = 3)
        val state = ThreadState(runs = listOf(failed, undone), items = listOf(error))
        val switch = checkNotNull(state.handoffTo(target, config.providers))
        assertEquals("Work CLI", handoffTarget(config, switch))
        assertEquals("Work CLI · GPT-6.3-Astra", handoffTarget(config, switch.copy(from = ModelSelection("codex", "other"))))
        assertNull(state.handoffTo(checkNotNull(failed.modelSelection), config.providers))
        assertNull(state.copy(items = emptyList()).handoffTo(target, config.providers))
        assertNull(state.handoffTo(target, config.providers.map { it.copy(continuation = "shared") }))
        assertNull(state.handoffTo(target, listOf(own, work.copy(auth = ServerProvider.Auth(status = "unauthenticated")))))
        assertNull(state.handoffTo(target, listOf(own)))
    }

    @Test fun `a failure belongs to the account that ran the turn even after switching`() {
        val own = ServerProvider("codex", driver = "codex", displayName = "Codex")
        val work = own.copy(instanceId = "work", displayName = "Work CLI")
        val config = ServerConfig(listOf(own, work))
        val failed = Run("r1", 1, "failed", requestedAt = 1, modelSelection = ModelSelection("codex", "astra"))
        val next = Run("r2", 2, "completed", requestedAt = 2, providerInstanceId = "work")
        val state = ThreadState(runs = listOf(failed, next))
        val error = TurnItem("e", "error", "t", "r1", ordinal = 2, status = "failed", updatedAt = 2)
        assertEquals("Codex", failureAccount(config, state, error))
        assertEquals("Work CLI", failureAccount(config, state, error.copy(providerInstanceId = "work")))
        assertNull(failureAccount(config, state, error.copy(runId = "gone")))
        assertNull(failureAccount(ServerConfig(listOf(own)), state, error))
    }

    @Test fun `a check that passes again shares one row and keeps every whole command`() {
        val lines = steps { repeat(3) { ran("cd app && ./gradlew test", "Run the tests") } }
        val row = groupInspections(lines, Opened()).single() as Line.Inspections
        assertEquals(3, row.times)
        assertEquals(List(3) { "cd app && ./gradlew test" }, row.members.map { it.entry.command })
        assertEquals("opened, the rows are all there", listOf(row.copy(open = true)) + lines, groupInspections(lines, Opened(steps = setOf(row.key))))
    }

    @Test fun `another target, a failure and running work keep rows of their own`() {
        val other = steps { ran("cd a && make test"); ran("cd b && make test") }
        assertEquals(other, groupInspections(other, Opened()))
        val failed = steps { ran("make test"); ran("make test", status = "failed", exit = 1); ran("make test") }
        assertEquals(failed, groupInspections(failed, Opened()))
        val running = steps { ran("make test"); ran("make test", status = "running") }
        assertEquals(running, groupInspections(running, Opened()))
    }

    @Test fun `looking around and a repeated check do not mix`() {
        val shown = groupInspections(steps { read("/a/One.kt"); read("/a/Two.kt"); ran("make test"); ran("make test") }, Opened()).map { it as Line.Inspections }
        assertEquals(listOf(null, 2), shown.map { it.times })
    }

    @Test fun `an answer shows the line that was looked for`() {
        val reply = "# It is fixed\n\nThe list keeps its place.\n\n- The cache was stale."
        assertEquals("It is fixed", replyLine(reply, ""))
        assertEquals("- The cache was stale.", replyLine(reply, "CACHE"))
        assertEquals("It is fixed", replyLine(reply, "nowhere"))
    }

    @Test fun `bookmarks of a turn stand together with the request first`() {
        val turns = mapOf("a2" to "r2", "a1" to "r1", "q2" to "r2")
        assertEquals(listOf(listOf("q2", "a2"), listOf("a1"), listOf("old")), marksByTurn(listOf("a2", "a1", "q2", "old"), turns::get) { it.startsWith("q") })
    }

    @Test fun `branches of one question stand below it once`() {
        assertEquals(listOf("Why?" to listOf("a", "c"), null to listOf("b")), bySharedRequest(listOf("a", "b", "c")) { if (it == "b") null else "Why?" })
    }

    @Test fun `stop and delete stand apart from what goes somewhere`() {
        fun act(name: String) = Act(name) { }
        fun page(name: String, icon: String) = Page(name, icon = icon) { emptyList() }
        val menu = Menu(
            MenuHead("Chat"),
            groups = listOf(
                listOf(act("Now"), page("Pull requests", Icons.PullRequest)),
                listOf(page("Organize", Icons.Organize), page("Share", Icons.Share), page("Alerts", Icons.Bell), page("More", Icons.More)),
                listOf(Ask("Stop", "?", "Stop", danger = false, icon = Icons.StopAgent) { }, Ask("Delete", "?", "Delete", icon = Icons.Trash) { }),
            ),
        )
        fun names(groups: List<List<Entry>>) = groups.map { group -> group.map { it.name } }
        assertEquals(
            listOf(listOf("Now", "Pull requests"), listOf("Git", "Organize", "Share", "Alerts", "More"), listOf("Stop"), listOf("Delete")),
            names(menu.arranged(page("Git", Icons.Branch)).groups),
        )
        assertEquals("nothing is lost", menu.groups.flatten().toSet(), menu.arranged().groups.flatten().toSet())
    }

    @Test fun `a move names the first thing in its way`() {
        assertEquals(R.string.thread_detail_move_offline, moveCondition("pending", online = false, may = false, running = true))
        assertEquals(R.string.thread_detail_move_turn, moveCondition("pending", online = true, may = true, running = true))
        assertEquals(R.string.thread_detail_move_access, moveCondition("failed", online = true, may = false, running = false))
        assertNull(moveCondition("failed", online = true, may = true, running = false))
    }

    @Test fun `the current step stands out and a failed one is never folded away`() {
        fun list(vararg status: String) = taskParts(status.mapIndexed { at, one -> PlanStep("$at", "Step $at", one) }, live = true)
        val parts = list("completed", "failed", "completed", "running", "pending")
        assertEquals("3", parts.current?.id)
        assertEquals(listOf("0", "2"), parts.done.map { it.id })
        assertEquals(listOf("1", "4"), parts.rest.map { it.id })
        assertEquals("what comes next, not what failed", "1", list("failed", "pending").current?.id)
        assertNull(list("completed", "failed").current)
        val stopped = taskParts(listOf(
            PlanStep("1", "Build", "completed"), PlanStep("2", "Test", "cancelled"), PlanStep("3", "Publish", "pending"),
        ), live = false)
        assertNull(stopped.current)
        assertEquals(listOf("2", "3"), stopped.rest.map { it.id })
    }

    @Test fun `a run counts its own steps and leads to the first that failed`() {
        val rail = Rail(above = true, below = true)
        fun line(key: String, tone: StepTone, opens: String? = key, steps: Int = 1) = TimelineLine(key, rail, tone, key, opens = opens, steps = steps)
        val lines = listOf(
            line("quick", StepTone.Done, steps = 3), line("together", StepTone.Failed, opens = null), line("a", StepTone.Done),
            line("b", StepTone.Failed), line("c", StepTone.Failed), line("d", StepTone.Working), line("end", StepTone.Ended, opens = null),
        )
        assertEquals(RunProgress(done = 4, open = 1, failed = 2, failure = 3), progressOf(lines))
        assertNull(progressOf(lines.take(3)).failure)
    }

    @Test fun `each workflow shows the run that began last`() {
        fun run(id: String, workflow: String, at: Long, status: String = "completed") = WorkflowRun(id, workflow, title = id, status = status, startedAt = at, updatedAt = at, endedAt = at)
        val shown = definitionsOf(
            WorkflowSnapshot(
                listOf(WorkflowSummary("idle"), WorkflowSummary("nightly"), WorkflowSummary("release")),
                listOf(run("skipped", "release", 9, "skipped"), run("new", "release", 5), run("night", "nightly", 3), run("old", "release", 1), run("gone", "retired", 8)),
            ),
        )
        assertEquals(listOf("release" to "new", "nightly" to "night", "idle" to null), shown.map { it.name to it.latest?.run?.runId })
        assertTrue(definitionsOf(WorkflowSnapshot()).isEmpty())
    }
}
