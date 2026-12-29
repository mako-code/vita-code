package dev.mako.vita.code.thread

import android.app.Application
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the timeline of a turn says while it runs and once agents came back. One test, since Compose keeps one dispatcher for each process. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TimelineTest {
    private val ThreadStage.steps: List<Line.Step> get() = lines().filterIsInstance<Line.Step>()

    private fun ThreadStage.lines(): List<Line> {
        val model = FeedModel(host)
        var lines = emptyList<Line>()
        kotlinx.coroutines.runBlocking {
            kotlinx.coroutines.withTimeout(10_000) {
                val job = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch { model.run(graph.context, colors) }
                lines = model.view.first { it.loaded }.lines
                job.cancel()
            }
        }
        return lines
    }

    @Test fun `one step glows and agents that came back share a line`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            assertEquals("Of three that run at once only the newest is lit", listOf(Going.Beside, Going.Beside, Going.Now), stage.steps.map { it.rail.going })
            assertTrue(stage.sees("Reading before.png"))
            assertTrue("The status line names the file alone", stage.sees("Editing ThreadList.kt"))

            // Everything that can be done with the thread is in one menu, and nothing opens a sheet of its own for that.
            stage.tap("Smooth chats list")
            assertTrue(stage.sees("smooth-list"))
            for (words in listOf("Settle", "Snooze", "Pin", "Rename", "Find", "Files", "Terminal", "Now", "Share", "More", "Delete", "Context", "38%", "smooth-list")) assertTrue("$words is in ${stage.words()}", words in stage.words())
            stage.tap("Snooze")
            assertTrue("the dial, as on a list", stage.sees("Tomorrow"))
            stage.goBack()
            assertTrue("Back leads to the menu", stage.sees("Settle"))
            stage.goBack()

            stage.show(Script.shell(), Script.working().apply { say("The list is smooth now, and I'm checking it once more."); ran("adb shell true", "Look again") }.state())
            assertTrue("What came before the agent's words is over", stage.steps.all { it.rail.going == Going.Over })

            val finished = Script.finished().state()
            stage.show(Script.shell(), finished)
            assertEquals(listOf(3), stage.lines().filterIsInstance<Line.Woken>().map { it.count })
            assertTrue(stage.sees("3 agents finished"))
            assertTrue(stage.words().none { it.startsWith("Subagent") || it == "Background activity updated" || "1ms" in it })
            stage.tap("3 agents finished")
            val names = listOf("Menus and rows", "The one bar", "Strands")
            if (stage.sees("Jump to latest")) stage.tap("Jump to latest")
            names.forEach { name ->
                val notice = finished.items.single { it.summary == "Subagent $name finished" }
                assertEquals(listOf(name, timeLabel(requireNotNull(notice.startedAt), clockOnly = true), "Completed"), stage.told(name).first)
            }

            stage.show(Script.shell(), Script.finished(quiet = false).apply { turn(null); told("Subagent A finished"); told("Subagent B failed", outcome = "failed"); told("Subagent C finished"); done() }.state())
            assertTrue("One that failed speaks for itself", "Failed" in stage.told("B").first)
        } finally {
            stage.end()
        }
    }
}
