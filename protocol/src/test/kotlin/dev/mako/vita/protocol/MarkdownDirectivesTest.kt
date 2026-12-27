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
        val span = (parseMarkdown(link).single() as MdBlock.Paragraph).text.single { it.link != null }
        assertEquals("Main.kt", span.text)
        assertEquals(FileSpot("/home/me/app/src/Main.kt", 12), parseFileLink(span.link!!))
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

    private val citation = """:codex-file-citation{path="src/a.kt" line_range_start="3"}"""
    private val answers = listOf(
        "$card\nFirst $citation and `$citation`.\n\n$card\n$card\r\n\r\nThen :codex-followup[go on]{prompt=\"Go on\"}\n  $card  \n",
        "Before $citation\n```kotlin\n$card\n~~~\n$citation\n````\nAfter $citation\n~~~\n$card",
        "Done $citation\n\n:::question_for_user{id=\"1\"}\nWhich $citation?\n$card\n:::\n",
        ":::question_for_user\n\n$card\nWhich one?\n:::",
        "$citation\n:::question_for_user\nOne\n:::note\nTwo $citation\n:::",
        "A ratio of 1:2\nand :codex-file-citation{path=\n::artifact-template{artifact_kind=\"car\"}\nend:",
    )

    private fun assertReadsAlike(stream: DirectiveStream, text: String, finished: Boolean) {
        val whole = readDirectives(text, finished)
        val read = stream.update(text, finished)
        assertEquals(text, whole.text, read.text)
        assertEquals(text, whole.templates, read.templates)
    }

    @Test fun `a text that grows reads like the whole of it`() {
        for (answer in answers) for (step in listOf(1, 7, 40)) {
            val stream = DirectiveStream()
            for (end in 0..answer.length step step) assertReadsAlike(stream, answer.substring(0, end), false)
            assertReadsAlike(stream, answer, false)
            assertReadsAlike(stream, answer, true)
        }
    }

    @Test fun `a text that changed is read again`() {
        val stream = DirectiveStream()
        val answer = answers[0]
        val changes = listOf(answer, answer.replace("First", "Other"), answer.replace("Weekly", "Yearly"), answer.take(answer.length / 2), "```\n$answer", "Plain", answer) + answers
        for (text in changes) for (finished in listOf(false, true)) assertReadsAlike(stream, text, finished)
    }

    @Test fun `cards follow the language of the app`() {
        val stream = DirectiveStream()
        stream.update("$card\nMore", false)
        val before = ThreadWords.current
        ThreadWords.current = object : ThreadWords {
            override fun templateNamed(name: String, kind: String) = "$kind: $name"
        }
        try {
            assertReadsAlike(stream, "$card\nMore words", false)
        } finally {
            ThreadWords.current = before
        }
    }

    @Test fun `lines that ended are read once`() {
        val line = "Some words about $citation here.\n"
        val answer = "$card\n" + line.repeat(200)
        val stream = DirectiveStream()
        val step = 10
        var updates = 0
        for (end in step..answer.length step step) {
            val before = stream.work
            stream.update(answer.substring(0, end))
            assertTrue(stream.work - before <= 2 * maxOf(line.length, card.length) + step)
            updates++
        }
        // Each character once when its line ends, and the line being written once with every update.
        assertTrue(stream.work <= answer.length + updates.toLong() * maxOf(line.length, card.length))
    }
}
