package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Test

class WorkUserInputTest {
    // Some providers submit option values that differ from the labels shown.
    private val question = Question(
        "q1", "Question 1", "What should happen next?",
        listOf(Question.Option("Add focused tests", value = "1"), Question.Option("Refactor the module", value = "2")),
    )
    private val image = """{"type":"image","id":"a","name":"screen.png","mimeType":"image/png","sizeBytes":1}"""
    private val document = """{"type":"file","id":"b","name":"spec \"1\".pdf","mimeType":"application/pdf","sizeBytes":1}"""
    private val imageLine = "Attached image \"screen.png\": \"/srv/a.png\""
    private val documentLine = "Attached file \"spec \\\"1\\\".pdf\": \"/srv/b.pdf\" (text extracted to: \"/srv/b.pdf.txt\")"

    private fun shown(answer: JsonElement, vararg files: String): String? = getQuestionAnswerHistory(
        JsonObject(mapOf("answers" to JsonObject(mapOf("q1" to answer)), "attachmentsByQuestionId" to workJson("""{"q1":[${files.joinToString(",")}]}"""))),
        listOf(question),
    ).entries.first().text

    @Test
    fun `shows the labels of picked options`() {
        assertEquals("Add focused tests", getQuestionAnswerText(workText("1"), question))
        assertEquals("Add focused tests, Refactor the module", getQuestionAnswerText(workJson("""["1","2"]"""), question))
        val answer = workJson("""{"answers":{"q1":"1"},"attachmentsByQuestionId":{},"questionTextById":{"q1":"What should happen next?"}}""")
        assertEquals("Add focused tests", getQuestionAnswerHistory(answer as JsonObject, listOf(question)).preview)
    }

    @Test
    fun `says when nothing was picked`() {
        val history = getQuestionAnswerHistory(workJson("""{"answers":{"q1":[]}}""") as JsonObject, listOf(question.copy(multiSelect = true)))
        assertEquals("None selected", history.preview)
    }

    @Test
    fun `hides the file paths the server added for the agent`() {
        assertEquals("My note", shown(workText("My note\n\n$imageLine\n$documentLine"), image, document))
        assertEquals("Add focused tests", shown(JsonArray(listOf(workText("1"), workText("$imageLine\n$documentLine"))), image, document))
        assertEquals("", shown(workText(imageLine), image))
    }

    @Test
    fun `keeps typed text that only looks like a path line`() {
        assertEquals(imageLine, shown(workText(imageLine)))
        val typed = "Attached image \"screen.png\": \"/tmp/original.png\""
        assertEquals(typed, shown(workText(typed), image))
        assertEquals("My note\n$imageLine", shown(workText("My note\n$imageLine"), image))
    }

    @Test
    fun `shows a context chip as its marker`() {
        val stored = "See [File: a&lt;context.kt; ref=c1]\n\n<t3_context version=\"1\">\n<context kind=\"file\" id=\"c1\">\nname: a\n</context>\n</t3_context> now"
        assertEquals("See [File: a<context.kt] now", composerContextProviderTextForDisplay(stored))
        assertEquals("[File: a; ref=c1]", composerContextProviderTextForDisplay("[File: a; ref=c1]"))
    }

    @Test
    fun `reads the session's age from a compaction answer`() {
        val text = "This session is 2h 5m old and uses 240,000 tokens. Compact it before continuing?"
        assertEquals("2h 5m", claudeResumeCompactionAge(workJson("""{"answers":{"$text":"Compact and continue"}}""") as JsonObject))
        assertEquals(null, claudeResumeCompactionAge(workJson("""{"answers":{"$text":"Don't ask again"}}""") as JsonObject))
    }
}
