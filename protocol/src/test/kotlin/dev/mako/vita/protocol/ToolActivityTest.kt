package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ToolActivityTest {
    private fun json(text: String): JsonElement = WireJson.parseToJsonElement(text)
    private fun item(type: String) = TurnItem(id = "item", type = type, threadId = "thread", ordinal = 0, status = "completed", updatedAt = 0)

    @Test
    fun `classifies from kind and tool name without reading titles`() {
        assertEquals("read", classifyToolActivity(data = json("""{"kind":"read"}""")))
        assertEquals("search", classifyToolActivity(data = json("""{"toolName":"Grep"}""")))
        assertEquals("read", classifyToolActivity(data = json("""{"toolName":"Read"}""")))
        assertEquals("read", classifyToolActivity(data = json("""{"item":{"tool":"read_file"}}""")))
        for (tool in listOf("github.read_file", "mongodb.find", "mcp__github__read_file")) {
            assertEquals("other", classifyToolActivity(data = buildJsonObject { put("toolName", tool) }))
        }
        assertEquals("other", classifyToolActivity(title = "Find", data = json("{}")))
        assertEquals("other", classifyToolActivity(data = json("[1]")))
    }

    @Test
    fun `keeps the previous rawInput when a later update is empty and replaces it otherwise`() {
        val previous = json("""{"rawInput":{"path":"src/a.ts"},"title":"Read"}""")
        fun merged(next: String) = mergeToolActivityData(previous, json(next))
        assertEquals(json("""{"rawInput":{"path":"src/a.ts"},"title":"Read","kind":"read"}"""), merged("""{"rawInput":{},"kind":"read"}"""))
        assertEquals(json("""{"rawInput":{"startLine":4},"title":"Read"}"""), merged("""{"rawInput":{"startLine":4}}"""))
        assertEquals(json("""{"title":"Read"}"""), merged("""{"rawInput":null}"""))
        assertEquals(json("""{"rawInput":{"path":"src/a.ts"}}"""), merged("""{"title":null}"""))
        assertEquals(previous, merged("7"))
    }

    @Test
    fun `parses only notices about a single command`() {
        fun notice(summary: String) = item("notification").copy(source = json("""{"kind":"command"}"""), summary = summary)
        for (summary in listOf(
            """Command "npm test" and command "npm run lint" finished""",
            """Command "npm test" failed (exit 1) and command "npm run lint" finished""",
            """Command "a" failed (exit 1), command was stopped (exit -15) and command "c" finished""",
        )) {
            assertNull(commandNotificationLabel(notice(summary)))
            assertNull(truncatedCommandNotificationPrefix(notice(summary)))
        }
        assertEquals(
            CommandNotificationLabel("""Command "echo "a" and command""", """echo "a" and command""", """" finished"""),
            commandNotificationLabel(notice("""Command "echo "a" and command" finished""")),
        )
        assertEquals("pnpm test --filter", truncatedCommandNotificationPrefix(notice("""Command "pnpm test --filter…" failed (exit -1)""")))
        assertNull(commandNotificationLabel(notice("""Command "a" finished""").copy(source = json("""{"kind":"subagent"}"""))))
    }

    @Test
    fun `reads the operation of a one-file change and leaves larger ones open`() {
        fun operation(stated: String?, vararg changes: FileChange) =
            fileChangeOperation(item("file_change").copy(operation = stated, changes = changes.toList()))
        assertEquals("create", operation("create", FileChange("added", "sample.txt")))
        assertEquals("edit", operation("edit", FileChange("modified", "sample.txt")))
        assertEquals("delete", operation("delete", FileChange("deleted", "sample.txt")))
        assertEquals("move", operation(null, FileChange("modified", "new.txt", "old.txt")))
        assertNull(operation("edit", FileChange("modified", "a.ts"), FileChange("added", "b.ts")))
        assertEquals("edit", operation("edit"))
    }

    @Test
    fun `titles scripts and skills`() {
        assertEquals("Run JavaScript", dynamicToolTitle("js", null, " JS "))
        assertEquals("Check the page", dynamicToolTitle("js", json("""{"title":" "}"""), "Check the page"))
        assertEquals("Computer use", dynamicToolTitle("node_repl.js", json("""{"code":"await sky .click()"}""")))
        assertEquals("Run JavaScript", dynamicToolTitle("node_repl.js", json("""{"code":"whisky.pour()"}""")))
        assertEquals("Skill: review", dynamicToolTitle("Skill", json("""{"skill":" review ","args":""}""")))
        assertNull(dynamicToolTitle("Bash", json("""{"title":"x"}""")))
    }

    @Test
    fun `collects at most eight distinct paths from nested data`() {
        val data = json("""{"path":"a","item":{"input":{"file_path":"b","path":"a"}},"changes":[{"path":"c"},{"path":" "},{"path":4}]}""")
        assertEquals(listOf("a", "b", "c"), collectToolFilePaths(data))
        val many = (1..20).joinToString(",", "[", "]") { """{"path":"$it"}""" }
        assertEquals((1..8).map { "$it" }, collectToolFilePaths(json(many)))
        assertEquals(emptyList<String>(), collectToolFilePaths(JsonPrimitive("a")))
    }

    @Test
    fun `labels reads and searches`() {
        assertEquals("Read file +2 more", formatReadToolLabel(" ", 2))
        assertEquals("Read a.ts", formatReadToolLabel(" a.ts "))
        assertEquals("Searched foo in src", formatSearchToolLabel(json("""{"rawInput":{},"input":{"pattern":"foo","path":"/repo/src/."}}""")))
        assertEquals("Searched files *.kt", formatSearchToolLabel(json("""{"glob":"*.kt"}""")))
        assertNull(formatSearchToolLabel(json("""{"path":"/"}""")))
        assertNull(formatSearchToolLabel(null))
    }

    @Test
    fun `presents a call from its title, detail and data`() {
        assertEquals(
            ToolActivityPresentation("Ran command", "git status"),
            deriveToolActivityPresentation(title = "Run `git status`", data = json("""{"kind":"execute"}""")),
        )
        assertEquals(ToolActivityPresentation("Fetch"), deriveToolActivityPresentation(title = "Fetch", detail = "fetch completed"))
        assertEquals(
            ToolActivityPresentation("Tool", "all good"),
            deriveToolActivityPresentation(detail = "all good\n<exited with exit code 0>"),
        )
    }

    @Test
    fun `the count of commands decides, not their words`() {
        fun counted(count: Int) = TurnItem(id = "n", type = "notification", threadId = "t", ordinal = 0, status = "completed", updatedAt = 0,
            source = WireJson.parseToJsonElement("""{"kind":"command","commandCount":$count}"""), summary = "Command \"alpha\" and command \"beta…\" finished")
        assertEquals("\" finished", commandNotificationLabel(counted(1))?.suffix)
        assertEquals("alpha\" and command \"beta", truncatedCommandNotificationPrefix(counted(1)))
        assertNull(commandNotificationLabel(counted(2)))
    }
}
