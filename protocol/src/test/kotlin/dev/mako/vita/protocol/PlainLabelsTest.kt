package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

/** Whatever an agent calls something stands in places that read no Markdown, so only its words may arrive there. */
class PlainLabelsTest {
    private fun step(type: String, status: String = "completed", more: TurnItem.() -> TurnItem = { this }) =
        activityOf(TimelineRow(1, "local", "thread", "item", workItem(type, status).more()), null)

    /** Every line that can stand for one step: closed, alone, and while it goes on. */
    private fun FeedActivity.lines() = listOf(rowLabel(this), loneCallLabel(this, false), liveCallLabel(this, false), goingLabel(this)).distinct()

    @Test
    fun `a thought is called the same while it goes on and once it is over`() {
        for (status in listOf("running", "completed")) {
            assertEquals(status, listOf("Counting rain passage words"), step("reasoning", status) { copy(text = "**Counting rain passage words**") }.lines())
            assertEquals(status, listOf("Reading the notes"), step("reasoning", status) { copy(text = "**Looking**\n\nThe `notes` are long.\n\n**Reading the notes**\n\nThey say *little*.\n") }.lines())
        }
        assertEquals("Thinking", goingLabel(step("reasoning", "running")))
        assertEquals("Thought", rowLabel(step("reasoning") { copy(text = "**Counting**") }, expanded = true))
    }

    @Test
    fun `steps, notices and summaries are called by their words`() {
        val marked = "**Checked** the [tax rules](https://example.com/tax) in `Cart.kt`, *twice*"
        val plain = "Checked the tax rules in Cart.kt, twice"
        assertEquals(plain, step("notification") { copy(summary = marked) }.summary)
        assertEquals(plain, rowLabel(step("notification") { copy(summary = marked) }))
        assertEquals(plain, step("system_notice") { copy(message = marked) }.summary)
        assertEquals(plain, step("subagent") { copy(title = marked) }.summary)
        assertEquals(plain, rowLabel(step("dynamic_tool") { copy(toolName = "check", title = marked) }))
        assertEquals(plain, rowLabel(step("command_execution") { copy(input = workText("npm test"), description = marked) }))
        assertEquals(plain, subagentTitle(marked, ""))
        assertEquals(plain, BackgroundTask("t", kind = "background_task", description = marked).label)
        val state = ThreadState(items = listOf(workItem("todo_list").copy(steps = listOf(PlanStep("1", marked, "running")))))
        assertEquals(plain, state.taskList()?.current?.text)
    }

    @Test
    fun `a star that stands for any name stays`() {
        for (words in listOf("Find *.kt in src/*.js", "Read **/*.ts and packages/**", "rm *.png *.jpg", "Open __init__.py and _layout.tsx", "2 * 3 * 4")) {
            assertEquals(words, plainLine(words))
            assertEquals(words, rowLabel(step("command_execution") { copy(input = workText(words)) }))
        }
        assertEquals("Find *.kt", step("file_search") { copy(title = "Find *.kt", pattern = "*.kt") }.summary)
    }

    @Test
    fun `a finished command keeps the same readable label when it is alone`() {
        val step = step("command_execution") { copy(input = workText("/bin/zsh -lc 'git status --short'")) }
        assertEquals("git status --short", rowLabel(step))
        assertEquals(rowLabel(step), loneCallLabel(step, false))
        assertEquals(rowLabel(step), loneCallLabel(step, true))
        assertEquals("/bin/zsh -lc 'git status --short'", step.item.input.str())
    }

    @Test
    fun `setup stays out of the line and in the details`() {
        val command = "cd test-ci; export BASE=\"/Users/me/private\" REPORT=\"beta one\"; ./gradlew :protocol:test"
        for (status in listOf("running", "completed", "failed")) {
            val step = step("command_execution", status) { copy(input = workText(command)) }
            assertEquals(status, "./gradlew :protocol:test", rowLabel(step))
            assertEquals(status, rowLabel(step), loneCallLabel(step, false))
            assertEquals("Running gradlew", programLabel(step))
            assertEquals(command, step.item.input.str())
            assertEquals(command, commandDisplayText(step.entry.command!!))
            assertEquals(true, command in copyTextOf(step.row, step.item, false))
        }
        val approval = step("approval_request", "pending") { copy(prompt = command) }
        assertEquals(command, approval.detail)
        assertEquals(command, rowLabel(approval))
    }
}
