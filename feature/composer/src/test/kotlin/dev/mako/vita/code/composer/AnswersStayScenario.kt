package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Then = StandInMac.Then
private const val Asks = "Before I go on I have three questions:\n\n1. Should the export be CSV or JSON?\n2. Do you want one file per customer, or everything in one?\n3. What about archived orders?"
private const val FirstRun = """{"id":"r1","ordinal":1,"status":"completed","userMessageId":"u1","requestedAt":"$Then","startedAt":"$Then","completedAt":"$Then"}"""
private const val Woken = """{"id":"r2","ordinal":2,"status":"running","requestedAt":"$Then","startedAt":"$Then"}"""
private val messages = """[{"id":"u1","role":"user","text":"Build the export","createdAt":"$Then","updatedAt":"$Then"},{"id":"a1","role":"assistant","runId":"r1","text":${JsonPrimitive(Asks)},"createdAt":"$Then","updatedAt":"$Then"}]"""

/** Answers in the card while the thread goes on without the user. */
internal abstract class AnswersTest : WritingTest() {
    protected fun rests() = mac.thread("t", parts = """{"runs":[$FirstRun],"messages":$messages}""")
    protected fun wakes() = mac.thread("t", parts = """{"runs":[$FirstRun,$Woken],"messages":$messages}""")
}

internal class AnswersStayTest : AnswersTest() {
    @Test
    fun `answers that were not handed over move into the message`() = with(stage) {
        rests(); thread(host, "t"); until("the line") { sees("3 questions to answer") }
        tap("3 questions to answer"); type("CSV", into = "Should the export be CSV"); type("Leave them out", into = "What about archived orders")
        wakes(); until("the card is gone") { !sees("Leave them out") || draft().string.isNotEmpty() }; turn(700)
        assertEquals("1. Should the export be CSV or JSON?\n   CSV\n\n3. What about archived orders?\n   Leave them out", draft().string)
        assertFalse("the card is closed", sees("Do you want one file per customer"))
    }
}

internal class AnswersOnceTest : AnswersTest() {
    @Test
    fun `those that were handed over do not come twice`() = with(stage) {
        rests(); thread(host, "t"); until("the line") { sees("3 questions to answer") }
        tap("3 questions to answer"); type("CSV", into = "Should the export be CSV"); tap("Done"); until("handed over") { draft().string.isNotEmpty() }
        // Somebody looks elsewhere in between.
        thread(host, "u"); turn(300); thread(host, "t"); turn(500)
        draft().setText("CSV please"); wakes(); turn(900)
        assertEquals("CSV please", draft().string)
        assertTrue("nothing is kept", graph.drafts.open(Drafts.question(host.id, "t", "a1", "0")).blank)
    }
}

internal class AnswersPutAsideTest : AnswersTest() {
    @Test
    fun `those to questions that were put aside go with them`() = with(stage) {
        rests(); thread(host, "t"); until("the line") { sees("3 questions to answer") }
        tap("3 questions to answer"); type("CSV", into = "Should the export be CSV"); pressBack(); tap("Dismiss"); turn(500)
        wakes(); turn(900)
        assertEquals("", draft().string)
    }
}
