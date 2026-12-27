package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownDirectivesTest {
    private val card = """::artifact-template{artifact_kind="document" display_name="Weekly report" skill_directory="/home/me/skills/weekly" skill_name="artifact-template-weekly"}"""

    @Test fun `a citation becomes a link to the file`() {
        val link = readDirectives("""See :codex-file-citation{path="/home/me/app/src/Main.kt" line_range_start="12" line_range_end="20"} for it.""").text
        assertEquals("See [Main.kt](</home/me/app/src/Main.kt#L12>) for it.", link)
        val span = (parseMarkdown(link).single() as MdBlock.Paragraph).text.first { it.text == "Main.kt" }
        assertEquals(12, parseFileLink("/home/me/app/src/Main.kt#L12")!!.line)
        assertEquals("Main.kt", span.text)
    }

    @Test fun `paths no link would recognize are marked as files`() {
        assertEquals("[notes](<file:///work/notes>)", readDirectives(""":codex-file-citation{path="/work/notes"}""").text)
        assertEquals("[a_b.md](<docs/a_b.md>)".replace("a_b.md]", "a\\_b.md]"), readDirectives(""":codex-file-citation{path="docs/a_b.md"}""").text)
        assertEquals("[x.kt](<C:%5Cwork%5Cx.kt>)", readDirectives(""":codex-file-citation{path="C:\work\x.kt"}""").text)
    }

    @Test fun `a follow-up shows its words`() {
        assertEquals("Next: run the tests", readDirectives("""Next: :codex-followup[run the tests]{prompt="Run all tests"}""").text)
    }

    @Test fun `code and unknown directives stay as they are`() {
        for (text in listOf("`:codex-file-citation{path=\"a.kt\"}`", "```\n:codex-file-citation{path=\"a.kt\"}\n$card\n```", ":codex-file-citation{}", ":codex-followup[]{prompt=\"x\"}", ":codex-file-citations{path=\"a.kt\"}", "::artifact-template{artifact_kind=\"car\"}")) {
            assertEquals(text, readDirectives(text).text)
        }
        val plain = "Nothing special: here"
        assertSame(plain, readDirectives(plain).text)
    }

    @Test fun `a template is a paragraph of its own`() {
        val read = readDirectives("Done.\n$card\nMore.")
        assertEquals("Done.\n\nWeekly report (Document template)\n\nMore.", read.text)
        val block = parseMarkdown(read.text)[1]
        assertEquals("Create a document using this \$artifact-template-weekly about…", read.templates[block.source.start]!!.prompt)
    }

    @Test fun `a directive that is still arriving is held back`() {
        val whole = """Look at :codex-file-citation{path="src/a.kt"} now"""
        var shown = ""
        for (end in 1..whole.length) {
            shown = readDirectives(whole.substring(0, end), finished = false).text
            assertTrue(shown, "codex" !in shown && ":c" !in shown)
        }
        assertEquals("Look at [a.kt](<src/a.kt>) now", shown)
        assertEquals("ratio 1:", readDirectives("ratio 1:", finished = false).text)
    }
}
