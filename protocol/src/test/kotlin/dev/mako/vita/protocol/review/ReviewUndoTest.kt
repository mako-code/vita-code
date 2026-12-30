package dev.mako.vita.protocol.review

import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class ReviewUndoTest {
    private fun patch(body: String, path: String = "a.txt") = parsePatch("diff --git a/$path b/$path\n--- a/$path\n+++ b/$path\n$body").files.single()
    private val change = patch("@@ -1,5 +1,6 @@\n one\n two\n-three\n+THREE\n+more\n four\n five\n")

    @Test fun onlyTheChangedLinesGoBack() {
        assertEquals("one\ntwo\nthree\nfour\nfive\nsix\n", withoutChange(change, "one\ntwo\nTHREE\nmore\nfour\nfive\nsix\n"))
    }

    @Test fun whatWasWrittenElsewhereSinceStays() {
        assertEquals("new\nzero\none\ntwo\nthree\nfour\nfive\nLATER\n", withoutChange(change, "new\nzero\none\ntwo\nTHREE\nmore\nfour\nfive\nLATER\n"))
    }

    @Test fun linesThatChangedAgainAreLeftAlone() {
        assertNull(withoutChange(change, "one\ntwo\nTHREE and a half\nmore\nfour\nfive\n"))
        assertNull(withoutChange(change, ""))
    }

    @Test fun twoPlacesThatLookTheSameAreNotGuessedBetween() {
        val block = "one\ntwo\nTHREE\nmore\nfour\nfive\n"
        assertNull(withoutChange(change, "x\n$block$block"))
    }

    @Test fun theEndOfTheLastLineGoesBackToo() {
        val lost = patch("@@ -1,2 +1,2 @@\n one\n-two\n+two\n\\ No newline at end of file\n")
        assertEquals("one\ntwo\n", withoutChange(lost, "one\ntwo"))
        assertNull(withoutChange(lost, "one\ntwo\nthree\n"))
        val gained = patch("@@ -1,2 +1,2 @@\n one\n-two\n\\ No newline at end of file\n+two\n")
        assertEquals("one\ntwo", withoutChange(gained, "one\ntwo\n"))
    }

    @Test fun windowsLinesStayWindowsLines() {
        val windows = patch("@@ -1,2 +1,2 @@\n one\r\n-two\r\n+TWO\r\n")
        assertEquals("one\r\ntwo\r\n", withoutChange(windows, "one\r\nTWO\r\n"))
    }

    @Test fun aNewDeletedMovedOrUnreadFileNeedsTheAgent() {
        assertTrue(change.undoable)
        for (head in listOf("new file mode 100644", "deleted file mode 100644", "similarity index 90%\nrename from b.txt\nrename to a.txt"))
            assertFalse(parsePatch("diff --git a/a.txt b/a.txt\n$head\n--- a/a.txt\n+++ b/a.txt\n@@ -1 +1 @@\n-a\n+b\n").files.single().undoable)
        assertFalse(change.with(notice = FileNotice.Cut).undoable)
        assertFalse(change.with(path = "../other/a.txt").undoable)
    }

    @Test fun aRevisionIsTheOneTheComputerNames() {
        assertEquals("3:ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", fileRevision("abc"))
        assertEquals(2, fileRevision("😀").substringBefore(':').toInt())
    }

    /** Whatever Git says changed between two texts, taking it out of the second gives the first. */
    @Test fun itUndoesWhatGitWrites() {
        assumeTrue(runCatching { ProcessBuilder("git", "--version").start().waitFor() == 0 }.getOrDefault(false))
        val folder = Files.createTempDirectory("undo").toFile()
        try {
            val random = Random(7)
            repeat(60) { round ->
                val before = List(random.nextInt(0, 40)) { "line ${random.nextInt(6)}" }
                val after = before.toMutableList()
                repeat(random.nextInt(1, 6)) {
                    val at = random.nextInt(after.size + 1)
                    if (random.nextBoolean() || after.isEmpty() || at == after.size) after.add(at, "new ${random.nextInt(4)}") else after.removeAt(at)
                }
                fun text(lines: List<String>) = lines.joinToString("\n") + if (lines.isNotEmpty() && random.nextInt(4) > 0) "\n" else ""
                val old = text(before)
                val new = text(after)
                if (old == new) return@repeat
                File(folder, "old").writeText(old)
                File(folder, "new").writeText(new)
                val diff = ProcessBuilder("git", "diff", "--no-index", "--no-color", "old", "new").directory(folder).start().inputStream.bufferedReader().readText()
                val file = parsePatch(diff).files.single()
                if (new.isEmpty()) return@repeat
                assertEquals("round $round\n$diff", old, withoutChange(file, new))
            }
        } finally {
            folder.deleteRecursively()
        }
    }
}
