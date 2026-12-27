package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WorkToolOutputTest {
    private fun quoted(text: String) = JsonPrimitive(text).toString()

    @Test
    fun `finds the ids in every envelope a provider uses`() {
        val json = """{"threadId":"thread-1","messageId":"message-1","response":"Private response body"}"""
        val expected = CompactToolOutput(threadId = "thread-1", messageId = "message-1")
        for (value in listOf(
            workJson(json),
            workJson("""{"structuredContent":$json,"content":"Ignored alternative body"}"""),
            workJson("""[{"type":"text","text":${quoted(json)}}]"""),
            workJson("""{"content":[{"text":{"text":${quoted(json)}}}],"isError":false}"""),
            workText(json),
            workText(" \t\n$json"),
            workText(quoted(json)),
        )) assertEquals(expected, compactDynamicToolOutput(value))
    }

    @Test
    fun `keeps a sent message up to its limit`() {
        val longest = "界".repeat(SEND_TO_USER_MAX_LENGTH)
        for (message in listOf("Draft:\n\n> Hi Sam,", longest)) {
            val json = """{"sentMessage":${quoted(message)},"message":"Shown to the user."}"""
            assertEquals(CompactToolOutput(sentMessage = message), compactDynamicToolOutput(workJson("""[{"type":"text","text":${quoted(json)}}]""")))
        }
        assertNull(compactDynamicToolOutput(workJson("""{"sentMessage":"${longest}界"}""")))
        val output = workText("""{"sentMessage":"Draft","message":"Shown to the user."}""")
        assertEquals("Draft", sentMessageFromToolItem(toolItem(output, "execute")))
        assertEquals("Draft", sentMessageFromToolItem(toolItem(output, "t3-code.send_to_user")))
        assertNull(sentMessageFromToolItem(toolItem(output, "other.send_to_user")))
    }

    @Test
    fun `a saved widget is found in the server's compact form too`() {
        val name = "mcp__t3-code__t3_widget_set"
        val content = workJson("""{"content":${quoted("""{"widget":{"id":"home-widget:1","title":"Game night"}}""")}}""")
        assertEquals("home-widget:1", homeWidgetIdFromToolItem(toolItem(content, name)))
        assertEquals("home-widget:1", homeWidgetIdFromToolItem(toolItem(compactDynamicToolOutput(content, name)!!.toJson(), name)))
    }

    @Test
    fun `keeps a failure without its text`() {
        for (failure in listOf(""""isError":true""", """"is_error":true""", """"_tag":"OrchestratorMcpFailure"""", """"error":{"message":"Private error"}""")) {
            assertEquals(
                CompactToolOutput(isError = true, threadId = "thread-1"),
                compactDynamicToolOutput(workJson("""{$failure,"structuredContent":{"threadId":"thread-1","error":"Private details"}}""")),
            )
        }
        assertNull(compactDynamicToolOutput(workText("Private plain text")))
        assertNull(compactDynamicToolOutput(workJson("""{"result":{"body":"Private result"}}""")))
    }

    @Test
    fun `stops reading large results and keeps the outer failure`() {
        val hidden = """{"text":${quoted("""{"threadId":"hidden"}""")}}"""
        for (content in listOf(
            quoted("x".repeat(1_000_000)),
            quoted("""{"threadId":"hidden","body":"${"😄".repeat(5_000)}"}"""),
            """[{"text":"${"a".repeat(16_370)}"},$hidden]""",
            List(33) { hidden }.joinToString(",", "[", "]"),
            """{"content":{"content":{"content":{"content":{"threadId":"too-deep"}}}}}""",
        )) assertEquals(CompactToolOutput(isError = true), compactDynamicToolOutput(workJson("""{"isError":true,"content":$content}""")))
        assertEquals(CompactToolOutput(threadId = "known"), compactDynamicToolOutput(workJson("""{"threadId":"known","body":"${"x".repeat(1_000_000)}"}""")))
    }

    @Test
    fun `an app shows only for the tool it belongs to`() {
        val app = """{"t3McpApp":{"attachmentId":"a","server":"claude.ai My Server","tool":"show","resourceUri":"ui://x","csp":{"connectDomains":["https://a.dev","*"]}}}"""
        val item = toolItem(workJson(app), "claude.ai My Server.show")
        assertEquals(listOf("https://a.dev"), mcpAppFromToolItem(item)?.csp?.connectDomains)
        assertEquals("show", mcpAppFromToolItem(item.copy(toolName = "mcp__claude_ai_My_Server__show"))?.tool)
        assertNull(mcpAppFromToolItem(item.copy(toolName = "other.show")))
    }

    @Test
    fun `a rendered page is read with its measured heights`() {
        val output = workJson("""{"htmlRender":{"attachmentId":"p","title":" Page ","height":10.4,"heights":[[728,500.5],[320,900]]}}""")
        val render = htmlRenderFromToolItem(toolItem(output, "mcp__t3-code__html_render"))!!
        val heights = listOf(HtmlRenderReference.MeasuredHeight(320, 900), HtmlRenderReference.MeasuredHeight(728, 501))
        assertEquals(HtmlRenderReference("p", "Page", 80, heights), render)
        assertEquals(900, htmlRenderFrameHeight(render.copy(height = 600), 400.0))
        assertEquals(1234, htmlRenderFrameHeight(render, 400.0, 1233.2))
    }

    @Test
    fun `recognizes failure phrases of every shell`() {
        for (text in listOf(
            "FILE NOT FOUND", "No files found", "ENOENT", "No such file or directory", "CommandNotFoundException", "command not found",
            "Cannot find path 'a' because it does not exist", "The term 'example' is not recognized",
            "is not recognized as the name of a cmdlet", "A parameter cannot be found that matches parameter name",
            "<exited with exit code 2>", "Exited with exit code 1", "Command exited with code 1.", "exit with code 2", "exit code: 127",
            "clean exit first, then ExIt CoDe: 3",
        )) assertTrue(text, toolOutputIndicatesFailure(text))
        for (text in listOf(
            "Done", "exit code: 0", "Exited with exit code 0", "Command exited with code 0.", "exit with code\n2\n",
            "243:  // A backend started while another server holds this home's lock can only exit with code 78.",
            "cannot find path", "is not recognized", "exit", "not found", "the path cannot be found",
        )) assertFalse(text, toolOutputIndicatesFailure(text))
    }

    @Test
    fun `reads a failure at the end of long output`() {
        val log = "compiling module\n".repeat(4_000)
        assertTrue(commandIndicatesFailure(null, false, "$log<exited with exit code 1>"))
        assertFalse(commandIndicatesFailure(null, false, "$log<exited with exit code 0>"))
    }

    private val mcpImage = """{"type":"image","data":"AAAA","mimeType":"image/png"}"""
    private val claudeImage = """{"type":"image","source":{"type":"base64","media_type":"image/JPEG","data":"BBBB"}}"""
    private val text = """{"type":"text","text":"{}"}"""

    @Test
    fun `finds images wherever a provider keeps them`() {
        val png = ToolOutputImage("image/png", "AAAA")
        assertEquals(listOf(ToolOutputImage("image/jpeg", "BBBB"), png), toolOutputImages(workJson("""{"content":[$text,$claudeImage,$mcpImage]}""")))
        assertEquals(listOf(png), toolOutputImages(workJson("[$mcpImage]")))
        assertEquals(listOf(png), toolOutputImages(workJson(mcpImage)))
        fun output(content: String, structured: String? = null): JsonElement? =
            mcpToolResultOutput(workJson("""{"content":$content${structured?.let { ""","structuredContent":$it""" }.orEmpty()}}""") as JsonObject)
        val structured = """{"screenshot":{"width":728}}"""
        assertEquals(workJson("""{"content":[$text,$mcpImage],"structuredContent":$structured}"""), output("[$text,$mcpImage]", structured))
        assertEquals(workJson(structured), output("[$text]", structured))
        for (empty in listOf(null, "{}", "[]")) assertEquals(workJson("[$text]"), output("[$text]", empty))
    }

    @Test
    fun `skips image types that could run scripts`() {
        val blocks = """[{"type":"image","data":"A","mimeType":"image/svg+xml"},{"type":"image","data":"A","mimeType":"text/html"},""" +
            """{"type":"image","source":{"type":"url","url":"https://example.com/a.png"}}]"""
        assertEquals(emptyList<ToolOutputImage>(), toolOutputImages(workJson(blocks)))
    }
}
