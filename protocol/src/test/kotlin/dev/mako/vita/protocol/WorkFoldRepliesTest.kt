package dev.mako.vita.protocol

import dev.mako.vita.protocol.TurnFoldReplyEntry.Assistant
import dev.mako.vita.protocol.TurnFoldReplyEntry.Work
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkFoldRepliesTest {
    private val answer = Assistant(
        "answer",
        "Closed #25391, #24213, and #16016 as fixed, plus #16252 since it no longer occurs, each with a reason comment; " +
            "#25623 was already closed, and #25632 is now updated with main merged in at 0a511f7.",
    )
    private val watch = Work("mcp__t3-code__watch_pull_request")
    private val signOff = Assistant("final", "Watching #25632.")

    private fun retained(vararg entries: TurnFoldReplyEntry) = selectRetainedTurnFoldAssistantIds(entries.toList() + signOff).toList()

    @Test
    fun `keeps what was said right before an answered question`() {
        val entries = listOf(
            Assistant("early", "Checking the codebase."),
            Work(),
            Assistant("context", "The pin icon is just the hover button on the highlighted row."),
            TurnFoldReplyEntry.Reasoning,
            Work("AskUserQuestion"),
            TurnFoldReplyEntry.QuestionAnswer,
            Work(),
            Assistant("final", "Sol round 2 is running."),
        )
        assertEquals(listOf("context"), selectRetainedTurnFoldAssistantIds(entries).toList())
    }

    @Test
    fun `keeps the answer when only housekeeping comes before the sign-off`() {
        val kept = listOf("answer")
        assertEquals(kept, retained(answer, watch))
        assertEquals(kept, retained(answer, TurnFoldReplyEntry.Reasoning))
        assertEquals(kept, retained(answer, watch, Assistant("note", "The watch is on.")))
        assertEquals(kept, retained(answer.copy(text = "Let me know if you want changes. ${answer.text}"), watch))
        assertEquals(kept, retained(answer.copy(text = "Now I'm confident the fix is right. ${answer.text}"), watch))
        val findings = "I'm reviewing the diff. Findings:\n\n- **Finding 1:** ${answer.text}\n- **Finding 2:** ${answer.text}"
        assertEquals(kept, retained(answer.copy(text = findings), watch))
    }

    @Test
    fun `keeps a long answer across one tool call`() {
        val long = answer.copy(text = "## Findings\n\n- ${answer.text}\n- ${answer.text}")
        assertEquals(listOf("answer"), retained(long, Work()))
        assertEquals(listOf("answer"), retained(answer.copy(text = "x".repeat(400)), Work()))
        assertEquals(emptyList<String>(), retained(long, Work(), Work()))
        assertEquals(emptyList<String>(), retained(answer, Work()))
    }

    @Test
    fun `a message sent apart from the answer never ends the turn`() {
        val note = Assistant("async-note", "Background job finished.", delivery = "async")
        val trailing = listOf(answer, watch, signOff, note)
        assertEquals(2, findTerminalTurnFoldAssistantIndex(trailing))
        assertEquals(listOf("async-note", "answer"), selectRetainedTurnFoldAssistantIds(trailing).toList())
        val alone = listOf(Work(), note)
        assertEquals(-1, findTerminalTurnFoldAssistantIndex(alone))
        assertEquals(listOf("async-note"), selectRetainedTurnFoldAssistantIds(alone).toList())
        val steered = listOf(TurnFoldReplyEntry.Steer, note, Assistant("steer-ans", "Handled steer."), Assistant("confirm", "All set."))
        assertEquals(listOf("steer-ans"), selectTurnFoldSteerAnswerIds(steered).toList())
        assertEquals(listOf("steer-ans", "confirm"), selectTurnFoldSteerAnswerIds(steered, includeConfirmingReply = true).toList())
    }

    @Test
    fun `asks for a tool's name only when it matters`() {
        val unread = Work(unread = true)
        val asked = ArrayList<TurnFoldReplyEntry>()
        selectRetainedTurnFoldAssistantIds(listOf(answer, unread, signOff), asked::add)
        assertEquals(listOf<TurnFoldReplyEntry>(unread), asked)
        asked.clear()
        selectRetainedTurnFoldAssistantIds(listOf(unread, signOff.copy(text = answer.text.repeat(2))), asked::add)
        assertEquals(emptyList<TurnFoldReplyEntry>(), asked)
    }
}
