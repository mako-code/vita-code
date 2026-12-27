package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkFileReadTest {
    private val path = "/repo/src/main.ts"
    private val body = "  const rows = [\n\n\t];"
    private val lines = listOf("  const rows = [", "", "\t];")
    private val openCode = workJson("""{"driver":"opencode"}""") as JsonObject

    private fun quoted(text: String) = JsonPrimitive(text).toString()
    private fun blocks(text: String) = workJson("""[{"type":"text","text":${quoted(text)}}]""")
    private fun read(output: JsonElement, input: String = """{"path":"$path"}""", toolName: String = "Read") = toolItem(output, toolName, input)

    @Test
    fun `keeps indentation, blank lines and offset`() {
        for (output in listOf(
            workJson("""{"type":"text","file":{"filePath":"$path","startLine":21,"numLines":3,"content":${quoted("$body\n")}}}"""),
            workText("   21\t  const rows = [\n   22\t\n   23\t\t];"),
            blocks("Read file $path, lines 21-23\r\n21:   const rows = [\r\n22:\r\n23: \t];"),
        )) assertEquals(FileReadExcerpt(path, 21, lines), fileReadExcerpt(read(output, """{"file_path":"$path"}""")))
    }

    @Test
    fun `a whole file has no line numbers`() {
        val fx = "<path>$path</path>\n<content>\n1\t  const rows = [\n2\t\n3\t\t];\n</content>"
        val kiro = "<file name=\"$path\" language=\"typescript\" >\n<content>\n$body\n</content>\n</file>"
        for (item in listOf(
            read(workJson("""{"content":${quoted("$body\n")},"totalLines":4,"fileSize":22}""")),
            read(workJson("""{"type":"text","file":{"filePath":"$path","content":${quoted(body)},"startLine":1,"numLines":3,"totalLines":3}}""")),
            read(workText("1:   const rows = [\n2:\n3: \t];"), """{"Path":"$path","path":"$path"}"""),
            read(workText(body)),
            read(workJson("""{"message":${quoted(kiro)}}""")),
            read(workText(body), toolName = "read_file"),
            read(workJson("""[{"type":"content","content":{"type":"text","text":${quoted(fx)}}}]""")),
            read(workJson("""{"content":${quoted(body)}}""")),
            read(blocks("Read file $path, lines 1-3\n1:   const rows = [\n2:\n3: \t];")),
        )) assertEquals(item.output.toString(), FileReadExcerpt(path, null, lines), fileReadExcerpt(item))
    }

    @Test
    fun `a note on how to read on is kept apart`() {
        fun check(text: String, note: String, input: String, startLine: Long, native: JsonObject? = null) = assertEquals(
            FileReadExcerpt(path, startLine, lines, note),
            fileReadExcerpt(read(workText("$text\n\n$note"), input, "read").copy(nativeItemRef = native)),
        )
        check(body, "[Showing lines 21-23 of 100. Use offset=24 to continue.]", """{"path":"$path","offset":21}""", 21)
        check(
            "1:   const rows = [\n2:\n3: \t];", "(Output capped at 50 KB. Showing lines 1-3. Use offset=4 to continue.)",
            """{"filePath":"$path"}""", 1,
        )
        check(
            "21:   const rows = [\n22:\n23: \t];",
            "(Showing lines 21-23 of 100. Use offset=24 to continue.)\n\n<system-reminder>\nProject instructions\n</system-reminder>",
            """{"filePath":"$path","offset":21}""", 21, openCode,
        )
    }

    @Test
    fun `a clipped result shows the lines it has`() {
        val item = read(workText("<path>$path</path>\n<content>\n21\t  const rows = [\n22\t"), """{"path":"$path","start_line":21,"line_count":3}""")
        assertEquals(FileReadExcerpt(path, 21, lines.take(2)), fileReadExcerpt(item))
    }

    @Test
    fun `numbers that belong to the file stay`() {
        assertEquals(
            FileReadExcerpt("colors.tsv", null, listOf("1\tred", "2\tblue")),
            fileReadExcerpt(read(workText("1\tred\n2\tblue\n"), """{"path":"colors.tsv"}""")),
        )
        val text = "intro\n\n(End of file - total 50 lines)\n\nmore markdown text after example"
        assertEquals(FileReadExcerpt(path, null, text.split("\n")), fileReadExcerpt(read(workText(text), toolName = "read")))
    }

    @Test
    fun `a reminder after the end of the file is a note`() {
        val note = "<system-reminder>\nProject instructions\n</system-reminder>"
        val item = read(workText("1:   const rows = [\n2:\n3: \t];\n\n(End of file - total 3 lines)\n\n$note"), """{"filePath":"$path"}""", "read")
        assertEquals(FileReadExcerpt(path, null, lines, note), fileReadExcerpt(item))
    }

    @Test
    fun `line numbers go only for providers that add them`() {
        val item = read(workText("1: hello\n2: </content> literal\n3: world"), """{"filePath":"$path"}""", "read")
        assertEquals(FileReadExcerpt(path, null, listOf("hello", "</content> literal", "world")), fileReadExcerpt(item.copy(nativeItemRef = openCode)))
        assertEquals(listOf("1: hello", "2: </content> literal", "3: world"), fileReadExcerpt(item)?.lines)
    }

    @Test
    fun `an empty read has no lines`() {
        val output = workJson("""{"type":"text","file":{"filePath":"$path","content":"","startLine":1,"numLines":0,"totalLines":10}}""")
        assertEquals(FileReadExcerpt(path, null, emptyList()), fileReadExcerpt(read(output)))
    }

    @Test
    fun `anything else stays plain output`() {
        for (output in listOf(
            "Read file $path, lines 21-23\n21: first\n23: third",
            "Read file $path, lines 21-22\n21: first\n22: second\nOutput truncated",
            "The file could not be read.",
        )) assertNull(fileReadExcerpt(toolItem(workText(output))))
    }

    @Test
    fun `opening a structured file read shows the source with its indentation`() {
        val text = quoted(body.replace("\n", "\r\n") + "\r\n")
        for (result in listOf(
            """{"type":"text","file":{"filePath":"$path","startLine":8,"numLines":3,"content":$text}}""",
            """{"type":"ReadFile","FileContent":{"absolute_path":"$path","raw_output":$text}}""",
            """{"content":$text,"fileSize":78,"totalLines":3}""",
        )) {
            val item = read(workJson(result))
            assertEquals(body, turnItemOutputText(item))
            assertNull(turnItemOutputText(item.copy(outputOmitted = true)))
            assertTrue(turnItemOutputText(item.copy(status = "failed"))!!.startsWith("{"))
        }
        val textBlock = "1: First\n2: Second"
        assertEquals(textBlock, turnItemOutputText(read(blocks(textBlock), """{"Path":"$path"}""")))
    }

    @Test
    fun `a large file can be opened in full without expanding its small excerpt`() {
        val code = List(3_200) { "    row $it" }.joinToString("\n")
        val item = read(workJson("""{"content":${quoted(code)},"fileSize":45000,"totalLines":3200}"""))
        assertNull(fileReadExcerpt(item))
        assertEquals(code, turnItemOutputText(item))
    }
}
