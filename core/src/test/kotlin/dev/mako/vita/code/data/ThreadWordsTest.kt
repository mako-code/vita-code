package dev.mako.vita.code.data

import android.app.Application
import android.content.res.Configuration
import dev.mako.vita.protocol.T3_MCP_TOOL_NAMES
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.aloudSpeech
import dev.mako.vita.protocol.parseMarkdown
import java.lang.reflect.Modifier
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ThreadWordsTest {
    private val defaults = object : ThreadWords {}
    private val words = ThreadWordsResources { RuntimeEnvironment.getApplication().resources }

    // These go by the name of a tool or format an amount, so they are compared below.
    private val apart = setOf("toolCall", "toolCallOn", "toolCalls", "toolName", "list", "steps", "time", "seconds", "milliseconds", "tokens")

    @Test
    fun `the resources say in English what the defaults say`() {
        val methods = ThreadWords::class.java.methods.filter { it.returnType == String::class.java && !Modifier.isStatic(it.modifiers) && (it.name !in apart || it.parameterCount == 0) }
        assertTrue(methods.size > 250)
        for (method in methods) for (count in listOf(1, 2, 21)) {
            val samples = method.parameterTypes.mapIndexed<Class<*>, Any> { index, kind -> if (kind == Int::class.javaPrimitiveType) count + index else "value$index" }.toTypedArray()
            assertEquals(method.name, method.invoke(defaults, *samples), method.invoke(words, *samples))
        }
    }

    @Test
    fun `every tool has its sentences`() {
        for (tool in T3_MCP_TOOL_NAMES + "pull_request_search" + "t3_mcp_server_remove") {
            assertNotNull(tool, words.toolName(tool))
            assertEquals(defaults.toolName(tool), words.toolName(tool))
            for (status in listOf("inProgress", "completed", "failed", "declined", "stopped", "other")) {
                assertEquals(defaults.toolCall(tool, status), words.toolCall(tool, status))
                assertEquals(defaults.toolCallOn(tool, status, "PR", "12"), words.toolCallOn(tool, status, "PR", "12"))
            }
        }
        for (action in ThreadWords.CountedTools + "something new") for (completed in listOf(true, false)) for (count in listOf(1, 2, 5)) {
            assertEquals(defaults.toolCalls(action, completed, count), words.toolCalls(action, completed, count))
        }
    }

    @Test
    fun `lists, times and amounts follow the language`() {
        for (items in listOf(emptyList(), listOf("Read 1 file"), listOf("Read 1 file", "Ran 2 commands"), listOf("A", "B", "C"))) {
            assertEquals(defaults.list(items), words.list(items))
            assertEquals(defaults.steps(items), words.steps(items))
        }
        assertEquals("3m 5s", words.time(null, 3, 5))
        assertEquals("1h 2m 3s", words.time(1, 2, 3))
        assertEquals("2h", words.time(2, null, null))
        assertEquals("4.0s", words.seconds(4.0, 1))
        assertEquals("642ms", words.milliseconds(642))
        assertEquals("549K", words.tokens(549_000))
        assertEquals("16.8K", words.tokens(16_810))
    }

    @Test
    @Config(qualifiers = "de")
    fun `another language brings its own formats`() {
        assertTrue(words.seconds(4.2, 1).startsWith("4,2"))
        assertEquals("A, B und C", words.list(listOf("A", "B", "C")))
    }

    @Test
    fun `repeated durations keep their precision and change language with the screen`() {
        val app = RuntimeEnvironment.getApplication()
        val english = app.resources
        var current = english
        val live = ThreadWordsResources { current }
        assertEquals("4s", live.seconds(4.0, 0))
        assertEquals("4.0s", live.seconds(4.0, 1))
        assertEquals("4ms", live.milliseconds(4))
        assertEquals("4m 4s", live.time(null, 4, 4))
        assertEquals("4m 4s", live.time(null, 4, 4, ticking = true))
        assertEquals("4h 4m", live.time(4, 4, null))
        assertEquals("4.2s", live.seconds(4.2, 1))
        current = app.createConfigurationContext(Configuration(english.configuration).apply { setLocale(Locale.GERMAN) }).resources
        assertTrue(live.seconds(4.2, 1).startsWith("4,2"))
        assertEquals(live.time(2, 15, null), live.time(2, 15, null, ticking = true))
        current = english
        assertEquals("4.2s", live.seconds(4.2, 1))
    }

    private fun aloud(markdown: String): String {
        val before = ThreadWords.current
        ThreadWords.current = words
        try {
            return aloudSpeech(parseMarkdown(markdown), skipCode = true).text
        } finally {
            ThreadWords.current = before
        }
    }

    @Test
    fun `emoji are named in English`() = assertEquals("Done check mark button.", aloud("Done \u2705"))

    @Test
    @Config(qualifiers = "de")
    fun `emoji have no English name in another language`() {
        assertEquals("\u2705 Fertig.\nDrücke Command K.", aloud("- \u2705 Fertig\n- Drücke ⌘K"))
    }

    @Test
    @Config(qualifiers = "ja")
    fun `names keep their capitals in the middle of a Japanese summary`() = keepsNames()

    @Test
    @Config(qualifiers = "ko")
    fun `names keep their capitals in the middle of a Korean summary`() = keepsNames()

    @Test
    @Config(qualifiers = "b+zh+Hans")
    fun `names keep their capitals in the middle of a Chinese summary`() = keepsNames()

    private fun keepsNames() {
        for (action in ThreadWords.CountedTools) for (completed in listOf(true, false)) {
            val one = words.toolCalls(action, completed, 2)
            assertTrue(one, one in words.steps(listOf("1", one)))
        }
        val web = words.searchedTheWebTimes(2)
        assertTrue(web, web in words.steps(listOf("1", web)))
    }
}
