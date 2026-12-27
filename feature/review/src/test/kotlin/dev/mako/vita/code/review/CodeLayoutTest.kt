package dev.mako.vita.code.review

import dev.mako.vita.code.review.code.CodeItem
import dev.mako.vita.code.review.code.CodeNote
import dev.mako.vita.code.review.code.layoutCode
import dev.mako.vita.protocol.review.parsePatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CodeLayoutTest {
    private fun patch(body: List<String>, start: Int = 1): String {
        val old = body.count { it[0] != '+' }
        val new = body.count { it[0] != '-' }
        return "diff --git a/a.kt b/a.kt\n--- a/a.kt\n+++ b/a.kt\n@@ -$start,$old +$start,$new @@\n" + body.joinToString("\n") + "\n"
    }

    private fun lines(items: List<CodeItem>) = items.filterIsInstance<CodeItem.Lines>()

    @Test
    fun everyLineAppearsOnceInBothViews() {
        val body = (1..200).map { when (it % 9) { 1, 2, 3 -> "-old $it"; 4 -> "+new $it"; else -> " same $it" } }
        val files = parsePatch(patch(body)).files
        val whole = lines(layoutCode(files, emptySet(), emptyList(), split = false).single().items).flatMap { it.left.toList() }
        assertEquals(files.single().lines.indices.toList(), whole)
        val split = layoutCode(files, emptySet(), emptyList(), split = true).single().items
        val shown = lines(split).flatMap { it.left.toList() + it.right!!.toList() }.filter { it >= 0 }.toSortedSet().toList()
        assertEquals(files.single().lines.indices.toList(), shown)
        assertEquals(split.size, split.map { it.key }.distinct().size)
    }

    @Test
    fun splitViewPutsRemovedAndAddedLinesSideBySide() {
        val files = parsePatch(patch(listOf(" a", "-b", "-c", "+d", " e"))).files
        val piece = lines(layoutCode(files, emptySet(), emptyList(), split = true).single().items).single()
        assertEquals(listOf(0, 1, 2, 4), piece.left.toList())
        assertEquals(listOf(0, 3, -1, 4), piece.right!!.toList())
    }

    @Test
    fun aNoteSitsBehindItsLineAndLeavesOtherPiecesAlone() {
        val files = parsePatch(patch((1..100).map { " line $it" })).files
        val before = layoutCode(files, emptySet(), emptyList(), split = false).single().items
        val after = layoutCode(files, emptySet(), listOf(CodeNote("n", "a.kt", 30) {}), split = false).single().items
        val at = after.indexOfFirst { it is CodeItem.Note }
        assertEquals(30, (after[at - 1] as CodeItem.Lines).left.last())
        assertEquals(31, (after[at + 1] as CodeItem.Lines).left.first())
        assertTrue(after.map { it.key }.containsAll(before.map { it.key }))
    }

    @Test
    fun aFoldedFileKeepsOnlyItsHeader() {
        val files = parsePatch(patch(listOf("-a", "+b")) + patch(listOf("-c", "+d")).replace("a.kt", "b.kt")).files
        val (first, second) = layoutCode(files, setOf("a.kt"), emptyList(), split = false)
        assertTrue(first.items.isEmpty())
        assertEquals(1, second.at)
        assertTrue(second.items.isNotEmpty())
    }
}
