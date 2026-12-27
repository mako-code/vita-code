package dev.mako.vita.code.thread

import android.app.Application
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import dev.mako.vita.protocol.FeedEntry
import dev.mako.vita.protocol.TimelineRow
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.buildThreadFeed
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun group(item: TurnItem): FeedEntry.Group {
    val state = Script().state().copy(items = listOf(item), rows = listOf(TimelineRow(1, "local", "t", item.id, item)))
    return buildThreadFeed(state).filterIsInstance<FeedEntry.Group>().single()
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeedRowsBugsTest {
    @Test fun `opening a report reveals the end of its subject and the outcome`() {
        val stage = ThreadStage(font = 2f)
        try {
            stage.show(Script.shell(), Script().state())
            val subject = "First line\nSecond line\nThird line"
            val report = group(TurnItem("r", "feedback_request", "t", null, ordinal = 1, status = "completed", updatedAt = 1, feedbackStatus = "sent", preview = buildJsonObject { put("subject", subject) }))
            val open = mutableStateOf(false)
            stage.over = { SoloRow(stage.host, report, null, StepRail(), open.value, Modifier) { open.value = !open.value } }
            stage.turn(500)
            val title = stage.words().single { subject in it && it.endsWith("Sent") }
            val closed = stage.places(title).single().height
            stage.tap(title)
            assertTrue(stage.places(title).single().height > closed)
        } finally {
            stage.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ToolArgumentsBugsTest {
    @Test fun `a short tool argument can wrap beyond four lines`() {
        val stage = ThreadStage(font = 2f)
        try {
            stage.show(Script.shell(), Script().state())
            val value = "word ".repeat(24) + "end"
            val tool = group(TurnItem("a", "dynamic_tool", "t", null, ordinal = 1, status = "completed", updatedAt = 1, toolName = "Lookup", input = buildJsonObject { put("id", "1"); put("query", value) }))
            stage.over = { StepDetail(stage.host, tool.first, Modifier) }
            stage.turn(500)
            val line = stage.places("id  1").single().height
            assertTrue(stage.places("query  $value").single().height > 4 * line)
        } finally {
            stage.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StepFactsBugsTest {
    @Test fun `what a step changed and how long it took leave its file a line of its own in large text`() {
        val stage = ThreadStage(font = 2f)
        try {
            stage.show(Script.shell(), Script().state())
            val step = group(TurnItem("f", "file_change", "t", null, ordinal = 1, status = "completed", startedAt = 1, completedAt = 754_001, updatedAt = 754_001, fileName = "${Script.Folder}/home/ThreadListSettings.kt", additions = 1_234, deletions = 567)).first
            stage.over = { StepRow(stage.host, step, StepRail(), open = false, Modifier, onToggle = {}) }
            stage.turn(500)
            val name = stage.places(stage.words().single { "ThreadListSettings.kt" in it }).single()
            val added = stage.places("+1234").single()
            assertTrue("the name has ${name.width} of ${stage.root.width}", name.width > stage.root.width * 0.6f)
            assertTrue("$added is below $name", added.top >= name.bottom - 1f)
            assertTrue("nothing is cut off", listOf(added, stage.places("−567").single()).all { it.width > 0 && it.right <= stage.root.width })
        } finally {
            stage.end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h568dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PlanActionsBugsTest {
    @Test fun `save gets its own line when the plan buttons cannot fit side by side`() {
        val stage = ThreadStage(font = 1.8f)
        try {
            stage.show(Script.shell(), Script().state())
            val model = FeedModel(stage.host)
            stage.over = { Word("Save to workspace") {} }
            stage.turn(500)
            val full = stage.places("Save to workspace").single().width
            stage.over = { PlanActionsRow(stage.host, model, Line.PlanActions("plan", "p"), Modifier) }
            stage.turn(500)
            val save = stage.places("Save to workspace").single()
            assertTrue("Save has ${save.width} of $full pixels", save.width >= full)
        } finally {
            stage.end()
        }
    }
}
