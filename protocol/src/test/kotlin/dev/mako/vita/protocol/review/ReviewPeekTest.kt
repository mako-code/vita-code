package dev.mako.vita.protocol.review

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewPeekTest {
    private fun shown(file: PeekFile) = file.lines.joinToString("|") { (when (it.kind) { PeekKind.Added -> "+"; PeekKind.Removed -> "-"; PeekKind.Same -> " "; PeekKind.Gap -> "~" }) + it.text }

    @Test
    fun `a change is read with and without its heads`() {
        val whole = "diff --git a/src/a.kt b/src/a.kt\nindex 1..2 100644\n--- a/src/a.kt\n+++ b/src/a.kt\n@@ -1,3 +1,3 @@ class A\n one\n--- a comment\n+two\n three\n@@ -9 +9 @@\n-x\n+y\n\\ No newline at end of file\ndiff --git a/b.md b/b.md\nnew file mode 100644\n--- /dev/null\n+++ b/b.md\n@@ -0,0 +1,2 @@\n+# B\n+\n"
        val files = peekFiles(whole, "x")
        assertEquals(listOf("src/a.kt", "b.md"), files.map { it.path })
        assertEquals(" one|--- a comment|+two| three|~|-x|+y", shown(files[0]))
        assertEquals(2 to 2, files[0].additions to files[0].deletions)
        assertEquals("+# B|+", shown(files[1]))
        val bare = peekFiles("@@\n keep\n-old\n+new", "src/c.ts").single()
        assertEquals("src/c.ts" to " keep|-old|+new", bare.path to shown(bare))
        assertEquals("gone.txt", peekFiles("--- a/gone.txt\n+++ /dev/null\n@@ -1 +0,0 @@\n-bye", "x").single().path)
    }

    @Test
    fun `a peek begins where something changed`() {
        val file = peekFiles("@@ -1,5 +1,5 @@\n a\n b\n-c\n+d\n e\n f", "x").single()
        assertEquals(listOf("c", "d", "e"), file.first(3).map { it.text })
        assertTrue(peekFiles("Could not find the text to replace.", "x").isEmpty())
        assertTrue(peekFiles("", "x").isEmpty())
    }
}
