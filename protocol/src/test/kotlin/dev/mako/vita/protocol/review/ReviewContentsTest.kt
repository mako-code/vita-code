package dev.mako.vita.protocol.review

import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewContentsTest {
    private fun match(line: String, word: String) = Regex(Regex.escape(word)).findAll(line).map { MatchRange(it.range.first, it.range.last + 1) }.toList().let { ContentMatch("a.kt", 3, line, it) }
    private fun Excerpt.found() = ranges.map { text.substring(it.start, it.end) }

    @Test fun aShortLineIsShownWithoutItsIndent() {
        val shown = match("        val price = price(1)", "price").excerpt()
        assertEquals("val price = price(1)", shown.text)
        assertEquals(listOf("price", "price"), shown.found())
    }

    @Test fun ofALongLineTheFoundWordsAreInSight() {
        for (at in listOf(0, 40, 79, 80, 81, 400, 5_000, 9_990)) {
            val line = "x".repeat(at) + "NEEDLE" + "😀".repeat((10_000 - at) / 2)
            val shown = match(line, "NEEDLE").excerpt()
            assertEquals("at $at", listOf("NEEDLE"), shown.found())
            assertTrue(shown.text.length <= 163)
            assertFalse("half a letter at $at", shown.text.first().isLowSurrogate() || shown.text.removeSuffix("…").last().isHighSurrogate())
        }
    }

    @Test fun rangesThatDoNotFitTheLineAreLeftOut() {
        val shown = ContentMatch("a", 1, "short", listOf(MatchRange(2, 900), MatchRange(50, 60), MatchRange(-4, 1))).excerpt()
        assertTrue(shown.ranges.all { it.start in 0..shown.text.length && it.end in it.start..shown.text.length })
        assertEquals("", ContentMatch("a", 1, "").excerpt().text)
    }

    @Test fun aSearchExcerptUsesRealFileCoordinatesWithoutLoadingTheWholeFile() {
        val hit = ContentMatch("Cart.kt", 78_000, "    return price")
        val record = reviewCommentRecord(hit.asFileSelection("src/")!!, "", "hit")
        assertEquals("src/Cart.kt", record["filePath"].str())
        assertEquals("L78000", record["rangeLabel"].str())
        assertEquals(77_999L, record["startIndex"].long())
        assertEquals(77_999L, record["endIndex"].long())
        assertEquals("    return price", record["diff"].str())
        val huge = match("x".repeat(90_000) + "NEEDLE", "NEEDLE").asFileSelection("")!!
        assertTrue(huge.picked.single().text.let { it.length < 520 && "NEEDLE" in it })
    }

    @Test fun unsafeOrIncompleteLocationsNeverBecomeQuotedFilePaths() {
        for (path in listOf("../a", "/absolute/a", "C:\\work\\a", "src/../b", "a\nb", "a".repeat(2_049))) {
            assertEquals(null, ContentMatch(path, 3).asFileSelection("code/"))
        }
        assertEquals(null, ContentMatch("ok", 0).asFileSelection(""))
    }

    private fun project(id: String, more: String = "") = WireJson.decodeFromString<ProjectShell>("""{"id":"$id","title":"$id","workspaceRoot":"/w/$id","createdAt":"2026-01-01T00:00:00.000Z"$more}""")

    @Test fun onlyProjectsWithoutAnyRepositoryLeaveNothingToWaitFor() {
        val identity = ""","repositoryIdentity":{"canonicalKey":"github.com/a/b","locator":{"source":"git-remote","remoteName":"origin","remoteUrl":"https://github.com/a/b"}}"""
        assertFalse("no project at all is said elsewhere", unhosted(emptyList()))
        assertTrue(unhosted(listOf(project("a"), project("b"))))
        assertFalse(unhosted(listOf(project("a"), project("b", identity))))
    }
}
