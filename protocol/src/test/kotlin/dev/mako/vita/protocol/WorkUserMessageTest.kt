package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WorkUserMessageTest {
    private val file = Attachment("file", "report", "report.pdf", "application/pdf", 1024)
    private val context = workJson("""{"version":1,"records":[{"version":1,"kind":"file","contextId":"report","label":"report.pdf","attachmentId":"report"}]}""") as JsonObject
    private val reference = "[report.pdf](t3-context://v1/file/report)"

    private data class Sent(
        override val text: String,
        override val role: String = "user",
        override val id: String? = null,
        override val createdBy: String? = "user",
        override val context: JsonObject? = null,
        override val inputIntent: String? = null,
    ) : UserMessageSource

    @Test
    fun `a message of files alone shows as cards`() {
        for (text in listOf("", " \n", reference, "$reference\n$reference")) assertEquals(listOf(file), resolveUserMessageFileCards(text, listOf(file), context))
    }

    @Test
    fun `words and references that resolve to nothing keep the bubble`() {
        for (text in listOf("read $reference", "[missing.pdf](t3-context://v1/file/missing)", "[report.pdf](t3-context://v1/mention/report)")) {
            assertNull(resolveUserMessageFileCards(text, listOf(file), context))
        }
        assertNull(resolveUserMessageFileCards(reference, listOf(file), null))
        assertNull(resolveUserMessageFileCards(reference, listOf(file.copy(id = "other")), context))
        assertNull(resolveUserMessageFileCards("", listOf(file.copy(name = "a.mp3", mimeType = "")), null))
    }

    @Test
    fun `a guest's own words and name show, not what the agent reads`() {
        val guest = workJson("""{"guest":{"guestMessageId":"g","name":"Sam","text":"Why?"}}""") as JsonObject
        assertEquals(
            UserMessagePresentation("Why?", MessageAttribution.Guest, guestName = "Sam"),
            resolveUserMessagePresentation(Sent("Message from guest Sam, sent by the owner:\n\nWhy?", context = guest)),
        )
    }

    @Test
    fun `automations and prompts for files alone are told apart`() {
        val automation = Sent("[Triggered by schedule task: Daily]\n\nRun it", id = "scheduled-task-message:task-1:12:scheduled")
        assertEquals(UserMessagePresentation("Run it", MessageAttribution.Automation, "task-1"), resolveUserMessagePresentation(automation))
        assertEquals("", resolveUserMessagePresentation(Sent("Ultrathink:\n$AttachmentOnlyPrompt")).text)
        assertEquals(MessageAttribution.Agent, resolveUserMessagePresentation(Sent("Hi", createdBy = "agent")).attribution)
        val steer = Sent("a", inputIntent = "steer")
        assertEquals(UserMessageGrouping(true, false, true), resolveUserMessageGrouping(steer, steer, Sent("x", role = "assistant")))
    }

    @Test
    fun `a quoted file moves out of the text`() {
        val quoted = workJson(
            """{"records":[{"kind":"review-comment","contextId":"q","sectionId":"file:a.kt","text":"","rangeLabel":"L7 to L9","startIndex":0,"diff":"one\ntwo\nthree"}]}""",
        ) as JsonObject
        val split = splitUserMessageFileQuotes("[a.kt](t3-context://v1/review-comment/q) why?", quoted)
        assertEquals("why?", split.text)
        assertEquals(FileQuotePreview(listOf(FileQuotePreview.Line(7, "one"), FileQuotePreview.Line(8, "two")), "one\ntwo"), fileQuotePreview(split.quotes.single().record))
    }

    @Test
    fun `a recording's reference is hidden`() {
        val name = "recording-1790000000000-4200ms.m4a"
        val voice = workJson("""{"records":[{"kind":"file","contextId":"v","attachmentId":"v","name":"$name","mimeType":"audio/mp4","sizeBytes":9}]}""") as JsonObject
        val recording = Attachment("file", "v", name, "audio/mp4", 9)
        assertEquals("Hear this", withoutVoiceReferences("Hear [$name](t3-context://v1/file/v) this", voice, listOf(recording)))
        assertEquals(4.2, voiceMessageDuration(name, "audio/mp4", 9)!!, 0.0)
    }
}
