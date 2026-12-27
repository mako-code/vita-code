package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkItemDetailTest {
    private fun quoted(text: String) = JsonPrimitive(text).toString()

    @Test
    fun `tells JSON from text that starts like it`() {
        val cases = mapOf(
            """{"screenshot":{"mimeType":"image/png"}}""" to true,
            "{\"count\":1}\n\nFinished." to false,
            "\n{\"a\":1}\n{\"b\":2}" to true,
            "-1\n\n\"done\"" to true,
            "src/a.ts(1,2): error TS2304\n\nFound 1 error." to false,
            "nope" to false, "01" to false, "[1,]" to false, "{\"a\":\"\n\"}" to false, "[".repeat(100_000) to false,
        )
        for ((text, expected) in cases) assertEquals(text.take(40), expected, isJsonToolText(text))
    }

    @Test
    fun `plain argument values are inline and structures are blocks`() {
        val args = workJson(
            """{"limit":100,"includeSubagents":true,"dryRun":false,"cursor":null,"query":"100","label":"","options":{"dryRun":false},"paths":["README.md"]}""",
        )
        assertEquals(
            listOf(
                listOf("limit", "100", true, "json"), listOf("includeSubagents", "true", true, "json"), listOf("dryRun", "false", true, "json"),
                listOf("cursor", "null", true, "json"), listOf("query", "100", false, null), listOf("label", "\"\"", false, null),
                listOf("options", "{\"dryRun\":false}", false, "json"), listOf("paths", "[\"README.md\"]", false, "json"),
            ),
            toolCallLines(args = args).args?.map { listOf(it.key, it.text, it.inlineJson, toolArgumentLanguage(it)) },
        )
        assertEquals("typescript", toolArgumentLanguage(ToolArgument("code", "x()", false), toolItem(null, "js")))
    }

    @Test
    fun `structured results show beside their pictures`() {
        val image = """{"type":"image","mimeType":"image/png"}"""
        for ((extra, shown) in listOf(
            "" to null, """,{"type":"text","text":"Sunny"}""" to "Sunny", """,{"type":"text","text":"{\"temp\":21}"}""" to "{\n  \"temp\": 21\n}",
        )) {
            for (structured in listOf(
                """{"temp":21}""", """{"type":"text","text":"Sunny","temp":21}""", """{"content":[{"type":"text","text":"Sunny"}],"temp":21}""",
            )) {
                val item = toolItem(workJson("""{"structuredContent":$structured,"content":[$image$extra]}"""))
                assertEquals(workJson(structured).toWorkJson(pretty = true), turnItemOutputText(item))
                assertEquals(1, turnItemOutputImages(item).size)
            }
            for (structured in listOf("null", "{}", "[]", "\"\"")) {
                assertEquals(shown, turnItemOutputText(toolItem(workJson("""{"structuredContent":$structured,"content":[$image$extra]}"""))))
            }
        }
        assertNull(turnItemOutputText(toolItem(workJson("""{"structuredContent":null,"content":[{"type":"text","text":"   "}]}"""))))
        assertEquals(
            "{\n  \"structuredContent\": null,\n  \"content\": [\n    {\n      \"type\": \"audio\",\n      \"data\": \"abc\"\n    }\n  ]\n}",
            turnItemOutputText(toolItem(workJson("""{"structuredContent":null,"content":[{"type":"audio","data":"abc"}]}"""))),
        )
        val both = """{"content":[{"type":"text","text":"File contents"}],"structuredContent":{"path":"read.ts","ready":true}}"""
        assertEquals("File contents", turnItemOutputText(toolItem(workJson(both))))
    }

    @Test
    fun `JSON text is indented only when that changes nothing`() {
        fun shown(text: String) = turnItemOutputText(toolItem(workJson("""{"content":[{"type":"text","text":${quoted(text)}}]}""")))
        val payload = """{"projects":[{"id":"project-1","title":"Example"}],"nextCursor":20}"""
        val envelope = """{"content":${quoted(payload)},"_meta":{"x":{"name":"Server"}},"structuredContent":$payload}"""
        assertEquals(workJson(payload).toWorkJson(pretty = true), turnItemOutputText(toolItem(workJson(envelope))))
        for (kept in listOf(
            """{"id":1234567890123456789,"name":"x"}""", """{"a":1,"a":2}""", """{"b":1,"1":2}""", """{"a":-0}""", """{"a":1e999}""",
            "{\"a\":1}\nnot json\n{\"b\":2}",
        )) assertEquals(kept, shown(kept))
        assertEquals("{\n  \"a\": 1\n}\n\n{\n  \"b\": 2\n}", shown("{\"a\":1}\n\n{\"b\":2}"))
        assertEquals("[\n  1.5,\n  100000,\n  1e-7,\n  0.00001,\n  {},\n  []\n]", shown("[1.50,1e5,0.0000001,1e-5,{},[]]"))
    }

    @Test
    fun `content entries and app results show their text`() {
        val entries = """[{"type":"content","content":{"type":"text","text":"Cloud config is up to date."}},{"type":"content","content":{"type":"text","text":"2 profiles loaded."}}]"""
        assertEquals("Cloud config is up to date.\n2 profiles loaded.", turnItemOutputText(toolItem(workJson(entries))))
        val app = """{"t3McpApp":{"attachmentId":"app-html"},"result":{"content":[{"type":"text","text":"Notice\nview\tcount"}]}}"""
        assertEquals("Notice\nview\tcount", turnItemOutputText(toolItem(workJson(app))))
    }

    @Test
    fun `search results are grouped by file`() {
        fun search(results: String) = workItem("file_search").copy(pattern = "needle", results = workJson(results).arr())
        val matches = """[{"fileName":"src/one.ts","line":2,"preview":"  const needle = 1;"},{"fileName":"src/two.ts","line":7,"column":3,"preview":"needle()"},{"fileName":"src/one.ts","line":9,"preview":"return needle;"}]"""
        assertEquals("src/one.ts\n2:   const needle = 1;\n9: return needle;\n\nsrc/two.ts\n7:3: needle()", turnItemOutputText(search(matches)))
        assertEquals("a.ts\nb.ts", turnItemOutputText(search("""[{"fileName":"a.ts"},{"fileName":"b.ts"}]""")))
        assertEquals("Bad pattern", turnItemOutputText(search("""[{"fileName":"/","preview":"{\"message\":\"Bad pattern\"}"}]""").copy(status = "failed")))
    }

    @Test
    fun `an early shell envelope shows its text`() {
        val item = workItem("command_execution").copy(
            nativeItemRef = workJson("""{"driver":"claudeAgent"}""") as JsonObject, output = workText("""{"stdout":"a","stderr":"b","interrupted":false}"""),
        )
        assertEquals("a\nb", commandItemOutput(item))
        assertEquals(item.output.str(), commandItemOutput(item.copy(updatedAt = 1_800_000_000_000)))
    }

    @Test
    fun `a thread read leads to the thread it read`() {
        val output = workJson("""{"thread":{"threadId":"t/1","title":"Plan","link":"[Plan](https://app.t3.codes/threads/far/t%2F1)"}}""")
        val item = toolItem(output, "mcp__t3-code__t3_thread_read", """{"threadId":"t/1"}""")
        assertEquals(ThreadReadTarget("far", "t/1", "Plan"), threadReadTarget(item, "near"))
        assertEquals(ThreadReadTarget("other", "t/1", null), threadReadTarget(item.copy(input = workJson("""{"threadId":"t/1","environmentId":"other"}""")), "near"))
        assertEquals(ThreadReadTarget("near", "t2", null), threadReadTarget(item.copy(input = workJson("""{"threadId":"t2"}""")), "near"))
    }

    @Test
    fun `knows what the server left out`() {
        val reasoning = workItem("reasoning").copy(text = "Preview…", textOmitted = true)
        assertTrue(turnItemNeedsDetailFetch(reasoning))
        assertTrue(turnItemHasDetail(reasoning.copy(text = "")))
        assertFalse(turnItemNeedsDetailFetch(reasoning.copy(textOmitted = false)))
        val subagent = workItem("subagent").copy(prompt = "Do the task", result = "Done")
        assertFalse(turnItemNeedsDetailFetch(subagent))
        assertFalse(turnItemHasDetail(subagent))
        for (omitted in listOf(subagent.copy(promptOmitted = true), subagent.copy(resultOmitted = true))) {
            assertTrue(turnItemNeedsDetailFetch(omitted))
            assertTrue(turnItemHasDetail(omitted))
        }
        assertTrue(turnItemHasDetail(subagent.copy(childThreadId = "child")))
        assertTrue(turnItemNeedsDetailFetch(workItem("checkpoint").copy(filesOmitted = true)))
        assertFalse(turnItemNeedsDetailFetch(workItem("checkpoint")))
        assertEquals("2026-10-01T00:00:00.000Z", turnItemDetailRevision(workItem("reasoning")))
        assertEquals("live", turnItemDetailRevision(workItem("reasoning", "running")))
    }
}
