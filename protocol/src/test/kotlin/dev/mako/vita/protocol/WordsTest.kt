package dev.mako.vita.protocol

import dev.mako.vita.protocol.review.checkoutArgument
import dev.mako.vita.protocol.review.pastedPullLink
import java.text.Normalizer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What stands in texts that agents, pages and people write, and what becomes of it. */
class WordsTest {
    private val asks = ":::question_for_user{recommend=1}"
    private val question = "### How often?\n\n1. **Weekly**\n   _Every Friday._\n\n2. **Monthly**"

    @Test
    fun `a question block loses its two lines and nothing else`() {
        assertEquals("$question\n\n", readDirectives("$asks\n\n$question\n\n:::").text)
        assertEquals("I recommend weekly.\n\n$question\n", readDirectives("I recommend weekly.\n$asks\r\n$question\n:::\n\n").text)
        assertEquals("$question\n", readDirectives(":::question_for_user\n$question\n:::").text)
        val shown = parseMarkdown(readDirectives("Done.\n\n$asks\n\n$question\n\n:::").text)
        // The soft line break remains in the source and becomes a space inside a Markdown list item.
        assertEquals(listOf("Done.", "How often?", "Weekly Every Friday.", "Monthly"), shown.map { it.plainText })
        val code = "```ts\nval a = 1\n```\n"
        assertEquals("$code\n\n$question\n\n", readDirectives("$code$asks\n\n$question\n\n:::").text)
    }

    @Test
    fun `colons that are no question block stay as written`() {
        for (text in listOf(
            "$asks\n\n$question", "$asks\n\n$question\n\n:::\n\nLet me know.", "$question\n\n:::", "Write $asks\n\n$question\n\n:::", "$asks now\n\n$question\n\n:::",
            ":::question_for_users\n\n$question\n\n:::", "$asks\n\n$question\n\n:::\n\n:::note\n\nMore.\n\n:::", "```md\n$asks\n\n$question\n\n:::", "$asks\n\n$question\n\n::::", ":::", "",
        )) assertEquals(text, readDirectives(text).text)
    }

    @Test
    fun `a question that is still being written never shows its colons`() {
        val whole = "I recommend weekly.\n\n$asks\n\n$question\n\n:::"
        val stream = MarkdownStream()
        for (end in 1..whole.length) {
            val shown = stream.update(readDirectives(whole.substring(0, end), finished = false).text).joinToString("\n") { it.plainText }
            assertFalse("after $end: $shown", "::" in shown || "question_for" in shown)
            if (end == whole.length) for (words in listOf("I recommend weekly.", "How often?", "Weekly", "Monthly")) assertTrue("$words in $shown", words in shown)
        }
        assertTrue("other blocks do show", ":::note" in readDirectives("Look\n:::note\nMore", finished = false).text)
        assertTrue(asks in readDirectives("```\n$asks\n", finished = false).text)
    }

    @Test
    fun `links of a page come along when its words are pasted`() {
        fun link(name: String, to: String = name.lowercase()) = """<a href="https://example.com/$to">$name</a>"""
        assertEquals("See [Docs](https://example.com/docs)", withLinks("See Docs", "<p>See ${link("Docs")}</p>"))
        assertEquals(
            "Read the [docs](https://example.com/docs)",
            withLinks("Read the docs", """<p>Read the <a href="https://example.com/icon"><svg><title>Edit</title></svg></a><a href="https://example.com/docs">docs<svg><title>External link</title><desc>Opens in new tab</desc><metadata>rdf</metadata><path d="M0 0"/></svg></a></p>"""),
        )
        assertEquals("See [Docs](https://example.com/docs)", withLinks("See Docs", "<html><head><title>Page Title</title></head><body>See ${link("Docs")}<noscript>${link("Enable JS", "js")}</noscript></body></html>"))
        assertEquals("See [Docs](https://example.com/docs)", withLinks("See Docs", """<style>title.shown{display:inline}</style><div><title class="shown">See</title> ${link("Docs")}</div>"""))
        assertEquals("• [Docs](https://example.com/docs)\n• [Site](https://example.com/site)", withLinks("• Docs\n• Site", "<ul><li>${link("Docs")}</li><li>${link("Site")}</li></ul>"))
        assertEquals("1. [Docs](https://example.com/docs)\n2. [Site](https://example.com/site)", withLinks("1. Docs\n2. Site", "<ol><li>${link("Docs")}<li>${link("Site")}</ol>"))
        assertEquals("Tom & [Jerry](https://example.com/j?a=1&b=2)", withLinks("Tom & Jerry", "Tom &amp; <a class=x href='https://example.com/j?a=1&amp;b=2'>Jerry</a>"))
        assertEquals("Wow\\![a\\[0\\]](https://example.com/a%281%29)", withLinks("Wow!a[0]", "Wow!${link("a[0]", "a(1)")}"))
        assertEquals("[Two](https://example.com/two)\n[lines](https://example.com/two)", withLinks("Two\nlines", "<a href=\"https://example.com/two\">Two<br>lines</a>"))
        assertEquals("[Write](mailto:sam@example.com)", withLinks("Write", "<a href=\"mailto:sam@example.com\">Write</a>"))
        assertEquals("[Write](https://example.com/write)", withLinks("Write", "<!-- a > b --><span style=\"display: none\">Hidden</span><b hidden>x</b>${link("Write")}<i style=\"visibility:hidden\">y</i>"))
    }

    @Test
    fun `a paste that needs no links stays as it was`() {
        fun same(plain: String, html: String?) = assertEquals(plain, withLinks(plain, html))
        same("See Docs", null)
        same("See Docs", "<p>See Docs</p>")
        same("See other", """See <a href="https://example.com/docs">Docs</a>""")
        same("See Docs and more", """See <a href="https://example.com/docs">Docs</a>""")
        same("https://example.com/docs", """<a href="https://example.com/docs">https://example.com/docs</a>""")
        same("example.com/docs", """<a href="https://example.com/docs">example.com/docs</a>""")
        same("sam@example.com", """<a href="mailto:sam@example.com">sam@example.com</a>""")
        same("Run", """<a href="javascript:run()">Run</a>""")
        same("Jump", """<a href="#part">Jump</a>""")
        same("list.map", """<pre><a href="https://example.com/map">list.map</a></pre>""")
        same("a < b", """a < b <a href="https://example.com/x"></a>""")
    }

    @Test(timeout = 20_000)
    fun `pasting a long page takes no longer than its length`() {
        val html = StringBuilder("<ul>")
        val plain = StringBuilder()
        repeat(20_000) { html.append("<li>Item $it <a href=\"https://example.com/$it\">link $it</a></li>"); plain.append("• Item $it link $it\n") }
        val from = System.nanoTime()
        val pasted = withLinks(plain.toString(), html.append("</ul>").toString())
        println("20,000 links in ${(System.nanoTime() - from) / 1_000_000} ms")
        assertTrue("• Item 19999 [link 19999](https://example.com/19999)" in pasted)
        val picture = "<img src=\"data:image/png;base64,${"A".repeat(3_000_000)}\">"
        assertEquals("[Docs](https://example.com/docs)", withLinks("Docs", "$picture<a href=\"https://example.com/docs\">Docs</a>"))
        for (broken in listOf("<a " + "<".repeat(200_000), "<a href='" + "<a ".repeat(100_000), "<a >" + "<b ".repeat(100_000), "<a >" + "<!--".repeat(100_000), "<a >" + "<b>".repeat(100_000) + "</i>".repeat(100_000))) {
            assertEquals("what comes before is still read", "[x](https://example.com/x)", withLinks("x", "<a href=\"https://example.com/x\">x</a>$broken"))
        }
    }

    @Test(timeout = 5_000)
    fun `a script or style ends at its closing tag, and one that never closes is not searched again and again`() {
        val docs = """<a href="https://example.com/docs">Docs</a>"""
        val linked = "[Docs](https://example.com/docs)"
        for (name in listOf("script", "style")) {
            for (code in listOf(
                "<$name>if (a < b) '<a>no</a>'</$name>", "<${name.uppercase()}>no</$name\n >", "<$name>no</${name.uppercase()} x>", "<$name>no</b></$name>", "<$name>no</$name</$name>",
            )) assertEquals(code, "$linked!", withLinks("Docs!", "$code$docs$code!"))
            assertEquals("the rest belongs to it", linked, withLinks("Docs", "$docs<$name>no"))
            val many = "</$name".repeat(200_000)
            assertEquals(linked, withLinks("Docs", "$docs<$name>$many"))
            assertEquals(linked, withLinks("Docs", "<$name>$many>$docs"))
        }
    }

    @Test
    fun `a bracket before a file opens the list of files`() {
        fun query(text: String) = composerTrigger(text, text.length)?.let { it.query to it.start }
        assertEquals("src" to 5, query("see (@src"))
        assertEquals("app/(home)/a.ts" to 1, query("(@app/(home)/a.ts"))
        assertNull(query("(@src/app.ts)"))
        assertNull(query("foo(@bar"))
    }

    @Test
    fun `accents and stored forms do not hide a branch`() {
        assertTrue(branchMatches("feat/café-bar", "cafe-bar"))
        assertTrue(branchMatches("feat/café-bar", " Cafe bar "))
        assertTrue(branchMatches("fix/cafe\u0301", "CAF\u00c9"))
        assertTrue(branchMatches("fix/caf\u00e9", "cafe\u0301"))
        assertTrue(branchMatches("fix/caf\u00e9\u0327", "caf\u00e9"))
        assertTrue(branchMatches("fix/한글", "하"))
        assertTrue(branchMatches("fix/й", "и"))
        assertFalse(branchMatches("main", "café"))
    }

    @Test
    fun `a page of Codeberg clones its repository`() {
        for (page in listOf("releases", "issues/?state=closed#top", "src/branch/main/a.md", "labels", "activity", "raw/commit/abc/a.md")) assertEquals("https://codeberg.org/owner/repo", cloneUrl("https://codeberg.org/owner/repo/$page"))
        assertEquals("https://codeberg.org/owner/wiki", cloneUrl("https://codeberg.org/owner/wiki/issues/3"))
        for (page in listOf("owner/releases", "user/settings/actions", "org/acme/labels", "owner/repo.git", "owner/repo")) assertEquals("https://codeberg.org/$page", cloneUrl("https://codeberg.org/$page"))
        assertEquals("https://github.com/owner/wiki", cloneUrl("https://github.com/owner/wiki/issues/3"))
    }

    @Test
    fun `a pasted checkout command is read with its quotes`() {
        assertEquals("42", checkoutArgument("gh pr checkout \"42\""))
        assertEquals("#42", checkoutArgument(" gh co '#42' "))
        assertEquals("42", checkoutArgument("glab mr checkout 42"))
        assertEquals("\"42'", checkoutArgument("gh pr checkout \"42'"))
        assertNull(checkoutArgument("git checkout main"))
        assertEquals("https://github.com/o/r/pull/7", pastedPullLink("gh pr checkout \"https://github.com/o/r/pull/7\""))
        assertNull(pastedPullLink("gh pr checkout \"42\""))
    }

    @Test
    fun `short addresses are read decoded, and marked as a whole`() {
        val blocks = parseMarkdown("See https://e.co/x%20hello world")
        val speech = aloudSpeech(blocks, skipCode = true)
        assertEquals("See e.co/x hello world.", speech.text)
        val shown = blocks.single().plainText
        val hello = speech.placeOf(11, 16)!!
        assertEquals("https://e.co/x%20hello", shown.substring(hello.start, hello.end))
        assertEquals("example.org/café menu.", aloudSpeech(parseMarkdown("https://example.org/caf%C3%A9%20menu"), true).text)
        assertEquals("example.org/100%.", aloudSpeech(parseMarkdown("<https://example.org/100%>"), true).text)
    }

    @Test
    fun `names are cut between letters`() {
        fun cut(text: String, limit: Int) = text.substring(0, letterEnd(text, limit))
        assertEquals("a", cut("a👍🏽b", 3))
        assertEquals("a", cut("a👩‍💻b", 4))
        assertEquals("🇩🇪", cut("🇩🇪🇫🇷", 6))
        assertEquals("caf", cut("cafe\u0301", 4))
        assertEquals("ක්‍ෂ".length, letterEnd("ක්‍ෂක්‍ෂ", 6))
        assertEquals("ක්‍ෂ", cut("ක්‍ෂක්‍ෂ", 7))
        for (am in listOf("กำ", "ກຳ")) for (text in listOf(am, Normalizer.normalize(am, Normalizer.Form.NFKC))) assertEquals(text, cut(text + text, text.length + 1))
        assertEquals("a first letter longer than the room is cut", "e", cut("e\u0301\u0302", 1))
        assertEquals("b", "a👩‍💻b".let { it.substring(letterStart(it, 2)) })
        assertEquals("abc", cut("abc", 9))
        assertEquals("", cut("abc", 0))
    }

    @Test
    fun `a mentioned model has its name`() {
        val models = mapOf("model:codex/gpt-6.1" to "GPT-6.1", "model:opencode/anthropic/opus" to "Opus")
        assertEquals("Compare GPT-6.1 with (Opus). on data model:a/b", nameModels("Compare model:codex/gpt-6.1 with (model:opencode/anthropic/opus). on data model:a/b", models))
    }

    @Test
    fun `paths in issues and pull requests are only words`() {
        val blocks = parseMarkdown(
            "Check `~/.agents/skills` and `~/.cursor/skills`, then /tmp/example.ts.\n\n[local](src/main.ts) and [online](https://example.com/docs)",
            MdOptions(math = false, files = false, frontmatter = false),
        )
        assertEquals("Check ~/.agents/skills and ~/.cursor/skills, then /tmp/example.ts.", blocks[0].plainText)
        assertTrue((blocks[0] as MdBlock.Paragraph).text.all { it.link == null })
        val links = (blocks[1] as MdBlock.Paragraph).text.mapNotNull { it.link }
        assertEquals(listOf(false, true), links.map { classifyLink(it) is MdLink.Web })
    }

    @Test
    fun `long texts keep their notes and links after pages and formulas`() {
        val filler = "filler paragraph text.\n\n".repeat(400)
        fun words(text: String) = parseMarkdown(filler + text + "\n\n" + filler + "[^1]: note\n[^2]: hidden\n").flatMap { (it as? MdBlock.Paragraph)?.text.orEmpty() }
        for (body in listOf(
            "- a\n  <div>x</div>\n- b [^1]", "- a\n\n  <img src=\"i.png\">\n- b [^1]", "- a\n  <div>x</div>\n- <div>\n  hidden [^2]\n  </div>\n\n[^1]", "- a\n\n  <div>\n  [^2]\n  </div>\n\n  b [^1]",
        )) assertTrue(body, words(body).any { it.note && it.text == "1" })
        for (formula in listOf("$$\nx\n$$", "\\[\nx\n\\]", "> $$\n> x\n> $$")) {
            val link = words("$formula\n[label]: https://example.com/a\n\nSee [label].").find { it.text == "label" }
            assertEquals(formula, "https://example.com/a", link?.link)
        }
    }
}
