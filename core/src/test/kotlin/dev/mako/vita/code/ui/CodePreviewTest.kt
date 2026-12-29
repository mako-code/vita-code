package dev.mako.vita.code.ui

import android.app.Application
import dev.mako.vita.code.ui.theme.Night
import dev.mako.vita.protocol.CodeLexer
import dev.mako.vita.protocol.CodeLine
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.parseMarkdown
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class CodePreviewTest {
    @Test fun `a collapsed code sample only highlights its preview, then resumes with the correct lexer state`() = runBlocking {
        val app = RuntimeEnvironment.getApplication()
        val source = (1..4_800).joinToString("\n") { "val row$it = $it" }
        val blocks = parseMarkdown("```kotlin\n$source\n```").filterIsInstance<MdBlock.Code>()
        assertTrue(blocks.size > 60)
        val whole = blocks.first().whole
        var processed = 0
        val shared = CodeShared(whole, CodeLexer { _, state ->
            processed++
            CodeLine(intArrayOf(), state + 1)
        })
        whole.shared = shared

        // The last 60 slices of the file can be the last 60 feed rows.
        prepareMarkdown(app, blocks.takeLast(60), Night)
        assertEquals(4_800, shared.total)
        assertEquals(0, processed)
        prepareMarkdown(app, blocks, Night)
        val ready = shared.quick(blocks.first())
        assertTrue(ready != null && ready === shared.quick(blocks.first()))
        assertEquals(CodeShared.SliceLines, processed)
        assertEquals(source, whole.text)

        shared.open = true
        prepareMarkdown(app, blocks.takeLast(1), Night)
        assertEquals(4_800, shared.quick(blocks.last())!!.last().next)
        assertEquals(4_800, processed)
    }
}
