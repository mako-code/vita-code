package dev.mako.vita.code.review

import dev.mako.vita.code.review.code.CodeItem
import dev.mako.vita.code.review.code.CodeNote
import dev.mako.vita.code.review.code.Picked
import dev.mako.vita.code.review.code.layoutCode
import dev.mako.vita.protocol.review.parsePatch
import org.junit.Assert.assertEquals
import org.junit.Test

class CodeLayoutBugsTest {
    @Test
    fun aFileReplacedWithALinkHasOnlyOneEditor() {
        val files = parsePatch("""
            diff --git a/a b/a
            deleted file mode 100644
            --- a/a
            +++ /dev/null
            @@ -1 +0,0 @@
            -old
            diff --git a/a b/a
            new file mode 120000
            --- /dev/null
            +++ b/a
            @@ -0,0 +1 @@
            +target
        """.trimIndent() + "\n").files
        assertEquals(listOf("a", "a"), files.map { it.path })
        val picked = Picked("a", 0, 0, files.last().change).until(0)
        assertEquals(files.last(), files.single(picked::matches))
        val editor = CodeNote("editor", "a", 0, picked.change) {}
        val sections = layoutCode(files, emptySet(), listOf(editor), split = false)
        assertEquals(editor, (sections.last().items.last() as CodeItem.Note).note)
        val items = sections.flatMap { it.items }
        assertEquals(items.size, items.distinctBy { it.key }.size)
        assertEquals(listOf(editor), items.filterIsInstance<CodeItem.Note>().map { it.note })
    }
}
