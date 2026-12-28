package dev.mako.vita.code.thread

import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ExecutionNode
import dev.mako.vita.protocol.Lineage
import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TimelineRow
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.subagentStatusLabel
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-w320dp-h548dp-280dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProviderStepsTest {
    private val stage by lazy { ThreadStage(font = 1.8f) }

    @After fun close() = stage.end()

    @Test
    fun `a provider child can show and finish a checklist without a prompt or a run ID`() = with(stage) {
        val shell = Script.shell()
        val since = System.currentTimeMillis() - 600_000
        val node = ExecutionNode("root", rootNodeId = "root", kind = "root_turn", status = "running", startedAt = since)
        val plan = TurnItem("todo", "todo_list", "t", ordinal = 1, updatedAt = since + 400, status = "running",
            steps = listOf(PlanStep("a", "Index chats", "completed"), PlanStep("b", "Match words", "running")))
        val command = TurnItem("cmd", "command_execution", "t", ordinal = 2, updatedAt = since + 500,
            startedAt = since + 200, completedAt = since + 500, status = "completed")
        val child = ThreadState(
            sequence = 1, live = true, nodes = listOf(node), items = listOf(plan, command), rows = listOf(TimelineRow(1, "local", "t", command.id, command)),
            thread = buildJsonObject {
                put("id", "t")
                put("creationSource", "provider")
                put("lineage", buildJsonObject { put("relationshipToParent", "subagent") })
            },
        )
        show(shell.copy(threads = shell.threads.mapValues { (_, thread) ->
            thread.copy(creationSource = "provider", lineage = Lineage("parent", "subagent", "parent"))
        }), child)
        val duration = words().last { it.firstOrNull()?.isDigit() == true && 'm' in it }
        val timer = places(duration).last()
        val status = places(subagentStatusLabel("running")).last()
        assertTrue("Duration $timer beside $status", timer.height <= status.height + 1 && timer.width > timer.height)
        val first = say(R.string.thread_of_done, 1, 2)
        assertEquals(1, words().count { it == first })
        tap(first)
        assertTrue(host.stepsCard.shown)
        assertTrue(sees(say(R.string.thread_detail_current_step)))
        assertTrue(sees("Match words"))
        goBack()
        assertFalse(host.stepsCard.shown)
        host.openNow()
        turn(1_200)
        val now = say(R.string.thread_now)
        assertTrue(placesInPane(now, first).isNotEmpty())
        assertTrue(words().toString(), placesInPane(now, "Match words").size == 1)
        assertTrue(words().toString(), placesInPane(now, "Ran command").isEmpty())
        val finished = plan.copy(updatedAt = since + 600_000, steps = plan.steps.map { it.copy(status = "completed") })
        val end = finished.updatedAt
        val answer = Message("reply", "assistant", "Search finds the task.", createdAt = end, updatedAt = end)
        val item = TurnItem("last", "assistant_message", "t", ordinal = 3, updatedAt = end, startedAt = end,
            status = "completed", messageId = answer.id, text = answer.text)
        state(child.copy(
            items = listOf(finished, item), nodes = listOf(node.copy(status = "completed", completedAt = end)),
            messages = listOf(answer), rows = listOf(TimelineRow(1, "local", "t", item.id, item)),
        ))
        assertTrue(placesInPane(now, say(R.string.thread_of_done, 2, 2)).isNotEmpty())
        assertFalse(say(R.string.thread_detail_current_step) in words())
        assertTrue(placesInPane(now, answer.text).isNotEmpty())
        tap(answer.text, pane = now)
        assertFalse(host.nowCard.shown)
        tap(say(R.string.thread_open_parent))
        assertEquals("parent", (opened.last() as Route.Thread).threadId)
    }
}
