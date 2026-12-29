package dev.mako.vita.code.data

import dev.mako.vita.protocol.Message
import dev.mako.vita.protocol.ProgressLine
import dev.mako.vita.protocol.Run
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.TurnItem
import dev.mako.vita.protocol.TurnSpan
import dev.mako.vita.protocol.UserPrompt
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SmartTextTest {
    private fun item(type: String, at: Long, text: String? = null, run: String = "r", command: String? = null, exit: Int? = null, by: String? = null) =
        TurnItem("$run-$at", type, "t", run, ordinal = at, status = "completed", updatedAt = 0, text = text, input = command?.let(::JsonPrimitive), exitCode = exit, createdBy = by)

    @Test
    fun `a repeated step is told once, where it happened last`() {
        assertEquals(
            listOf("+0:05 ran: test (exit 1)", "+0:20 ran: test (2 times)", "+0:30 edited: A.kt"),
            repeatsOnce(listOf("+0:01 ran: test", "+0:05 ran: test (exit 1)", "+0:20 ran: test", "+0:30 edited: A.kt")),
        )
        val once = listOf("a", "b")
        assertEquals(once, repeatsOnce(once))
    }

    @Test
    fun `only the same steps with the same end are repeats`() {
        val before = listOf("+0:01 ran: a", "+0:02 ran: b", "thinking: \"x\"")
        assertTrue(onlyRepeats(listOf("+0:02 ran: b", "+0:09 ran: b", "thinking: \"x\""), before))
        assertFalse("back at the first", onlyRepeats(listOf("+0:02 ran: b", "+0:09 ran: a"), before))
        assertFalse("it failed now", onlyRepeats(listOf("+0:02 ran: b", "+0:09 ran: b (exit 1)"), before))
        assertFalse("a new thought", onlyRepeats(listOf("+0:02 ran: b", "thinking: \"y\""), before))
    }

    @Test
    fun `a long turn's recap knows how it ended`() {
        val polls = List(50) { item("command_execution", it.toLong(), command = "gh run view") }
        assertEquals(listOf("ran: gh run view (50 times)"), recapSteps(TurnSpan("r", polls)))
        for (size in listOf(60, 1_000)) {
            val steps = recapSteps(TurnSpan("r", List(size) { item("command_execution", it.toLong(), command = "step $it", exit = if (it == size - 1) 1 else 0) }))
            assertEquals(30, steps.size)
            assertEquals("ran: step 0" to "ran: step ${size - 1} (exit 1)", steps.first() to steps.last())
            assertEquals("…more steps…", steps[10])
        }
    }

    @Test
    fun `a line is written for what the user asked, and what they added`() {
        fun state(vararg items: TurnItem) = ThreadState(runs = listOf(Run("q", 1, "completed", requestedAt = 0), Run("r", 2, "running", requestedAt = 1)), items = items.toList())
        assertEquals("Fix it", progressRequest(state(item("user_message", 1, " Fix it ")), "r"))
        val long = progressRequest(state(item("user_message", 1, "x".repeat(900)), item("user_message", 2, "Only on tablets"), item("user_message", 3, "Report", by = "agent")), "r")
        assertTrue(long, long.length <= 300 && long.endsWith("Added later: Only on tablets"))
        assertEquals("(from an earlier turn) Fix it", progressRequest(state(item("user_message", 1, "Fix it", run = "q"), item("notification", 2)), "r"))
        assertEquals("", progressRequest(state(), "r"))
    }

    @Test
    fun `earlier prompts come once, without commands, and not without end`() {
        fun prompt(text: String) = UserPrompt("Shop", "Thread", text, null)
        val kept = promptsForNames(listOf("Fix LoginView", "/compact", "yes", "fix  loginview", "Polish me", "/review the parser").map(::prompt), " polish me")
        assertEquals(listOf("Fix LoginView", "/review the parser"), kept.map { it.text })
        assertEquals(5, promptsForNames(List(8) { prompt("$it" + "x".repeat(2_000)) }, "raw").size)
    }

    @Test
    fun `rewording a reply reads the whole last request and answer, and less of the rest`() {
        fun message(at: Int, text: String) = Message("m$at", if (at % 2 == 0) "user" else "assistant", text, createdAt = 0, updatedAt = 0)
        val text = polishTranscript(List(20) { message(it, "<$it> " + "x".repeat(3_000) + " end$it") })
        assertTrue("<18> " + "x".repeat(3_000) + " end18" in text && "<19> " + "x".repeat(3_000) + " end19" in text)
        assertTrue("<10>" in text && "<9>" !in text)
        assertTrue("${text.length}", text.length < 16_000)
    }

    @Test
    fun `what is true of any turn says nothing`() {
        for (text in listOf("Working on the task.", "Still working", "The agent is working on it", "Task completed successfully.", "All done!", "Completed the requested changes", "The agent finished its turn.", "Making progress")) assertTrue(text, saysNothing(text))
        for (text in listOf("Fine.", "Reading", "Working on the login page", "Completed the import; two tests fail", "Finished the task list screen", "Work is blocked", "Tests are done", "")) assertFalse(text, saysNothing(text))
        assertNull(ProgressLine("Working on the task", "Login page").telling())
        assertEquals(ProgressLine("Fixing the login page"), ProgressLine("Fixing the login page", "Working").telling())
    }

    private val code = "```kotlin\nfun a() {\n    b(1)\n}\n```"

    @Test
    fun `code in a draft comes back as the user wrote it`() {
        val raw = "uh fix this\n$code\npls"
        val good = "Fix this function:\n\n$code\n\nThen run the tests."
        assertEquals(good, polished(raw, good))
        assertEquals("altered", good, polished(raw, good.replace("    b(1)", "b(2)")))
        assertEquals("lost its indentation", good, polished(raw, good.replace("    b(1)", "b(1)")))
        assertEquals("left out", "Fix this function.\n\n$code", polished(raw, "Fix this function."))
        assertEquals("one the model added stays", "Run:\n```\nnpm test\n```\n\n$code", polished(raw, "Run:\n```\nnpm test\n```"))
        assertEquals("nothing is still nothing", "", polished(raw, " "))
    }

    @Test
    fun `polish keeps the language and repeated snippets even when the answer merges them`() {
        val original = "Before\n$code\nAfter\n$code"
        assertEquals("Compare these\n$code\n\n$code", polished(original, "Compare these\n" + code.replace("kotlin", "java")))
    }

    @Test
    fun `only a fence around the whole message is taken off`() {
        val two = "$code\nshould look like\n```\nval c = 2\n```"
        assertEquals(two, polished(two, two))
        assertEquals(two, polished(two, "<message>\n$two\n</message>"))
        assertEquals("Fix this:\n$code\nThanks.", polished("fix\n$code", "```\nFix this:\n$code\nThanks.\n```"))
        assertEquals("Fix it.", polished("fix it", "```\nFix it.\n```"))
        assertEquals("Fix it.", polished("fix it", "Here's the polished message:\n\nFix it."))
    }
}
