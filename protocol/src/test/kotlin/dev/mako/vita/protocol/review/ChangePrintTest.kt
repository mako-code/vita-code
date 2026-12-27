package dev.mako.vita.protocol.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Whether a file that was read is still the one that was read. */
class ChangePrintTest {
    private fun patch(at: Int, vararg lines: String) = parsePatch("diff --git a/a.kt b/a.kt\n--- a/a.kt\n+++ b/a.kt\n@@ -$at,2 +$at,2 @@\n" + lines.joinToString("") { "$it\n" }).files
    private fun source(print: String?) = WorkSource("b", "branch-range", "Branch", files = listOf(WorkFile("a.kt", fingerprint = print)))
    private fun of(files: List<DiffFile>, print: String? = null, version: String = "1") = changePrints(files, print?.let(::source), version).getValue("a.kt")
    private val one = patch(1, " val a", "-val b = 1", "+val b = 2")
    private val loading = listOf(DiffFile.placeholder("a.kt", null, FileChange.Modified, 1, 1, FileNotice.Loading))

    @Test
    fun `the lines decide when the computer has another print for them`() {
        val read = of(one, "wt-1")
        assertEquals("committed as it was", SinceRead.Same, read.since(of(one, "blob-1"), false))
        assertEquals("further down, since the branch it is compared with has moved", SinceRead.Same, read.since(of(patch(40, " val a", "-val b = 1", "+val b = 2"), "blob-1"), false))
        assertEquals("the computer left its print out", SinceRead.Same, read.since(of(one), false))
        assertEquals(SinceRead.Changed, read.since(of(patch(1, " val a", "-val b = 1", "+val b = 3"), "wt-2"), false))
        assertEquals("what was added is now taken away", SinceRead.Changed, read.since(of(patch(1, " val a", "+val b = 1", "-val b = 2"), "wt-2"), false))
    }

    @Test
    fun `lines that are on their way are waited for`() {
        val read = of(one, "wt-1")
        assertEquals("the print is enough", SinceRead.Same, read.since(of(loading, "wt-1"), true))
        assertEquals(SinceRead.Unsure, read.since(of(loading, "blob-1"), true))
        val failed = listOf(DiffFile.placeholder("a.kt", null, FileChange.Modified, 1, 1, FileNotice.Failed))
        assertEquals("nobody can say that it is the same", SinceRead.Changed, read.since(of(failed, "blob-1"), false))
        assertEquals("read before anything was known", SinceRead.Same, of(loading).since(of(one, "wt-1"), false))
        assertEquals("what is learned joins what was known", of(one, "wt-1"), of(loading, "wt-1").renewed(of(one, "wt-1")))
    }

    @Test
    fun `a picture without a print is as old as the whole change`() {
        val picture = parsePatch("diff --git a/a.kt b/a.kt\nindex 1..2 100644\nBinary files a/a.kt and b/a.kt differ\n").files
        assertNull(of(picture).content)
        assertEquals(SinceRead.Same, of(picture).since(of(picture), false))
        assertEquals(SinceRead.Changed, of(picture).since(of(picture, version = "2"), false))
        assertNotEquals("a file that became a link", of(one), of(one + picture))
    }
}
