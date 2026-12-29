package dev.mako.vita.protocol.review

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DiffTest {
    private val patch = """
        diff --git a/src/a.ts b/src/a.ts
        index 111..222 100644
        --- a/src/a.ts
        +++ b/src/a.ts
        @@ -1,4 +1,5 @@ function top() {
         const keep = 1;
        -const name = "before";
        +const name = "after";
        +const extra = 2;
         const last = 3;
         end
        diff --git "a/sp \303\274.txt" "b/sp \303\274.txt"
        deleted file mode 100644
        --- "a/sp \303\274.txt"
        +++ /dev/null
        @@ -1,2 +0,0 @@
        -one
        --- two
        \ No newline at end of file
        diff --git a/old.txt b/new.txt
        similarity index 100%
        rename from old.txt
        rename to new.txt
    """.trimIndent() + "\n"

    @Test
    fun `reads files, numbers and pairs`() {
        val files = parsePatch(patch).files
        assertEquals(listOf("src/a.ts", "sp ü.txt", "new.txt"), files.map { it.path })
        assertEquals(listOf(FileChange.Modified, FileChange.Deleted, FileChange.Renamed), files.map { it.change })
        val lines = files[0].lines
        assertEquals("function top() {", files[0].hunks[0].context)
        assertEquals(listOf(1, null, 2, 3, 4, 5), lines.map { it.new })
        assertEquals(2, files[0].pairs[1])
        assertEquals(1, files[0].pairs[2])
        assertEquals(-1, files[0].pairs[3])
        assertEquals("-- two", files[1].lines[1].text)
        assertTrue(files[1].noNewlineOld)
        assertEquals("old.txt", files[2].previousPath)
    }

    @Test
    fun `says when a patch was cut and keeps what it cannot read`() {
        assertEquals(3, parsePatch("$patch\n\n[truncated]").files.size)
        assertTrue(parsePatch("$patch\n\n[truncated]").notice != null)
        assertEquals("nonsense", parsePatch("nonsense").raw)
        assertTrue(parsePatch("  \n").empty)
    }

    @Test
    fun `marks changed words only when they point at something`() {
        val file = parsePatch(patch).files[0]
        val marks = wordChanges(file)
        assertEquals("before", file.lines[1].text.substring(marks.getValue(1)[0], marks.getValue(1)[1]))
        assertEquals("after", file.lines[2].text.substring(marks.getValue(2)[0], marks.getValue(2)[1]))
        val rewritten = parsePatch("--- a/x\n+++ b/x\n@@ -1 +1 @@\n-alpha beta\n+gamma delta\n").files[0]
        assertTrue(wordChanges(rewritten).isEmpty())
    }

    @Test
    fun `a quote follows its lines and keeps their numbers`() {
        val lines = parsePatch(patch).files[0].lines
        val quote = excerpt(lines.subList(1, 3))
        assertEquals("@@ -2,1 +2,1 @@\n-const name = \"before\";\n+const name = \"after\";", quote)
        val moved = parsePatch("--- a/x\n+++ b/x\n@@ -1,1 +1,3 @@\n+new\n+new\n a\n@@ -9,1 +11,1 @@\n-const name = \"before\";\n+const name = \"after\";\n").files[0].lines
        assertEquals(3..4, findExcerpt(moved, quote, 1, 2))
        assertNull(findExcerpt(moved, "@@ -1,1 +1,1 @@\n gone", 0, 1))
        assertEquals("a deletion and its replacement count as two lines", "2 lines", LineSelection("git:working-tree", "", "a", lines, 1, 2).label)
        assertEquals("-2", LineSelection("git:working-tree", "", "a", lines, 1, 1).label)
        val backwards = parsePatch("--- a/x\n+++ b/x\n@@ -9,1 +2,1 @@\n-old\n+new\n").files[0].lines
        assertEquals("numbers that run backwards are no range", "2 lines", LineSelection("git:working-tree", "", "a", backwards, 0, 1).label)
        assertEquals("+2 to +3", LineSelection("git:working-tree", "", "a", lines, 2, 3).label)
        assertEquals("L1 to L2", LineSelection("file:a", "", "a", lines.filter { it.new != null }, 0, 1).label)
    }

    @Test
    fun `finds the note of a line the server cut`() {
        assertEquals(4, cutNoteStart("abc …[1,234 more characters]"))
        assertEquals(-1, cutNoteStart("abc more characters]"))
    }

    @Test
    fun `carries comments and strings over lines`() {
        val kotlin = Highlighter.of("a.kt")!!
        assertEquals(Syntax.Comment, kotlin.line("/* open").last())
        assertArrayEquals(intArrayOf(0, 8, Syntax.Comment, 9, 12, Syntax.Keyword), kotlin.line("still */ val x"))
        val script = Highlighter.of("a.ts")!!
        assertArrayEquals(intArrayOf(0, 5, Syntax.Keyword, 10, 12, Syntax.Text), script.line("const a = `x").let { intArrayOf(it[0], it[1], it[2], it[3], it[4], it[5]) })
        assertEquals(Syntax.Text, script.line("y`")[2])
        assertEquals(Syntax.Text, Highlighter.of("x.ts")!!.line("a(/[/]\"/)").last())
        assertEquals(Syntax.Name, Highlighter.of("x.json")!!.line("  \"key\": 1")[2])
        assertNull(Highlighter.of("notes.unknown"))
    }

    /** Synthetic examples checked against T3. A separately generated corpus can extend the CI sample. */
    private fun golden(name: String): String {
        System.getenv("VITA_REVIEW_GOLDEN")?.let { return File(it, name).readText() }
        val text = checkNotNull(javaClass.getResourceAsStream("/review/$name")).bufferedReader().use { it.readText() }
        // Preserve Git’s blank context markers and tab-terminated filenames across editor trims.
        return if (name.endsWith(".patch")) text.replace("\\t\n", "\t\n").replace("\n\n", "\n \n") else text
    }

    @Test
    fun `word marks match the reference`() {
        for (case in Json.parseToJsonElement(golden("words.json")).jsonArray) {
            val (a, b, gone, fresh) = case.jsonArray.toList()
            val (left, right) = wordRanges(a.jsonPrimitive.content, b.jsonPrimitive.content)
            val at = "${a.jsonPrimitive.content} -> ${b.jsonPrimitive.content}"
            assertEquals(at, gone.jsonArray.map { it.jsonPrimitive.int }, left.toList())
            assertEquals(at, fresh.jsonArray.map { it.jsonPrimitive.int }, right.toList())
        }
    }

    @Test
    fun `patches read as the reference reads them`() {
        val rows = parsePatch(golden("real.patch")).files.flatMap { file ->
            listOf("F|${file.path}|${file.previousPath.orEmpty()}|${file.change.wire}|${file.noNewlineOld}|${file.noNewlineNew}") + file.hunks.flatMap { hunk ->
                listOf("H|${hunk.context.orEmpty()}") + (hunk.from until hunk.until).map { index ->
                    val line = file.lines[index]
                    val paired = if (line.change == Change.Context) "-" else (file.pairs[index] >= 0).toString()
                    "${line.change.marker}|${line.old ?: "-"}|${line.new ?: "-"}|$paired|${line.text}"
                }
            }
        }
        val expected = golden("real.txt").split("\n")
        rows.zip(expected).forEachIndexed { index, (mine, theirs) -> assertEquals("row $index", theirs, mine) }
        assertEquals(expected.size, rows.size)
    }

    @Test
    fun `files come in the shared reading order`() {
        val files = parsePatch(golden("order.patch")).files
        assertEquals(golden("order.txt"), reviewOrder(files).joinToString("\n") { it.path })
        golden("kinds.txt").lineSequence().filter { it.isNotBlank() }.forEach { row ->
            val (kind, path) = row.split("\t")
            assertEquals(path, kind, fileKind(path).name.lowercase())
        }
    }

    @Test
    fun `a very large diff is ready quickly`() {
        val body = (1..10_000).joinToString("\n") { "-val row$it = compute(\"$it\", old)\n+val row$it = compute(\"$it\", fresh) // changed" }
        val text = "diff --git a/A.kt b/A.kt\n--- a/A.kt\n+++ b/A.kt\n@@ -1,10000 +1,10000 @@\n$body\n"
        repeat(3) { parsePatch(text).files.single().let { wordChanges(it); highlight(it) } }
        val started = System.nanoTime()
        val file = parsePatch(text).files.single()
        wordChanges(file)
        highlight(file)
        val took = (System.nanoTime() - started) / 1_000_000
        println("20,000 lines parsed, compared and colored in $took ms")
        assertEquals(20_000, file.lines.size)
        assertTrue("$took ms", took < 1_500)
    }
}
