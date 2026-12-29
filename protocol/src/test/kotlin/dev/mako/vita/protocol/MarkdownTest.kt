package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    private fun check(source: String, expected: String, options: MdOptions = MdOptions()) =
        assertEquals(expected.trimIndent(), sketch(parseMarkdown(source, options)))

    private fun inline(source: String, options: MdOptions = MdOptions()): String = sketchSpans((parseMarkdown(source, options).single() as MdBlock.Paragraph).text)

    @Test fun headings() {
        check("# One #\n## Two\n### Three ###\n#no\n####### seven", "h1 One\nh2 Two\nh3 Three\np #no ####### seven")
        check("Title\n===\nOther\nline\n---\ntext", "h1 Title\nh2 Other line\np text")
        check("## A **b** `c`", "h2 A *b* `c`")
    }

    @Test fun paragraphsAndBreaks() {
        check("one\ntwo  \nthree\\\nfour\n\n\nfive", "p one two⏎three⏎four\np five")
        check("a\r\nb\r\n\r\nc", "p a b\np c")
        check("one\n  two\nthree", "p one⏎  two⏎three", MdOptions.Typed)
    }

    @Test fun rules() = check("a\n\n---\n***\n_ _ _\n- - -\nb", "p a\nrule\nrule\nrule\nrule\np b")

    @Test fun lists() {
        check("- a\n- b\n  - c\n    - d\n- e", "- p a\n- p b\n. - p c\n. . - p d\n- p e")
        check("3. three\n4. four\n8. eight", "3. p three\n4. p four\n8. p eight")
        check("1. a\n1. b\n1. c", "1. p a\n2. p b\n3. p c")
        check("1) a\n2) b", "1. p a\n2. p b")
        check("- - a\n- 1. b", "- - p a\n- 1. p b")
        check("- a\n\n  b\n\n- c", "- p a\n. p b\n- p c")
        check("- a\nlazy\n\nafter", "- p a lazy\np after")
        check("-\n- b\n-\n\nx", "- p\n- p b\n- p\np x")
        check("text\n- a", "p text\n- p a")
        check("in\n2024. was good\n1. a", "p in 2024. was good\n1. p a")
        check("* a\n+ b", "- p a\n- p b")
    }

    @Test fun listGaps() {
        fun gaps(source: String) = parseMarkdown(source).map { it.place.gap }
        assertEquals(listOf(MdGap.None, MdGap.Tight, MdGap.Tight), gaps("- a\n- b\n  - c"))
        assertEquals(listOf(MdGap.None, MdGap.Paragraph, MdGap.Paragraph), gaps("- a\n\n- b\n\nc"))
        assertEquals(listOf(MdGap.None, MdGap.Section, MdGap.AfterHeading, MdGap.Subsection, MdGap.AfterHeading, MdGap.Block), gaps("a\n# b\nc\n### d\n- e\n\n```\nf\n```"))
    }

    @Test fun blocksInsideItems() {
        check(
            "1. first\n\n   ```kt\n   val a = 1\n     indented\n   ```\n\n   > quoted\n\n   | a | b |\n   |---|--:|\n   | 1 | 2 |\n2. second",
            """
            1. p first
            . code kt 0 last: val a = 1⏎  indented
            . > p quoted
            . table .E a | b / 1 | 2
            2. p second
            """,
        )
        check("- ```\n  x\n  ```\n- # h", "- code - 0 last: x\n- h1 h")
    }

    @Test fun tasks() {
        check("- [ ] open\n- [x] done\n- [X] too\n- [y] no\n1. [x] numbered", "[ ] p open\n[x] p done\n[x] p too\n- p [y] no\n[x] p numbered")
        val task = (parseMarkdown("text\n\n- [x] a")[1].place.containers[0] as MdContainer.Item).marker as MdMarker.Task
        assertEquals(8, task.at)
    }

    @Test fun quotes() {
        check("> a\nlazy\n>\n> b\n> > c\n\nd", "> p a lazy\n> p b\n> > p c\np d")
        check("> # h\n> - a\n>   - b\n> ```js\n> x\n> ```\noutside", "> h1 h\n> - p a\n> . - p b\n> code js 0 last: x\np outside")
        check("> ```\n> x\nout", "> code - 0 last open: x\np out")
        check("> a\n\n> b", "> p a\n> p b")
        val (_, second) = parseMarkdown("> a\n>\n> b")
        assertEquals(1, second.place.joined)
        assertEquals(0, parseMarkdown("> a\n\n> b")[1].place.joined)
    }

    @Test fun alerts() {
        check("> [!NOTE]\n> Mind **this**.\n>\n> - a", "Note> alert Note\nNote> p Mind *this*.\nNote> - p a")
        check("> [!warning]\n>\n> b", "Warning> alert Warning\nWarning> p b")
        check("> [!NOTE] same line", "> p [!NOTE] same line")
        check("> \\[!NOTE]\n> b", "> p [!NOTE] b")
        check("[!NOTE]\nb", "p [!NOTE] b")
    }

    @Test fun code() {
        check("```ts title=\"a.ts\"\nconst a = `b`\n\n\tc\n```\nafter", "code ts 0 last: const a = `b`⏎⏎\tc\np after")
        check("~~~\n```\n~~~", "code - 0 last: ```")
        check("````md\n```\nx\n```\n````", "code md 0 last: ```⏎x⏎```")
        check("a\n\n    code\n      more\n\n    end\n\nb", "p a\ncode - 0 last: code⏎  more⏎⏎end\np b")
        check("```\nopen", "code - 0 last open: open")
        check("`` a`b `` and ``` `` ```", "p `a`b` and ````")
        check("Use ```x``` inline", "p Use `x` inline")
    }

    @Test fun longCodeIsCutIntoSlicesThatKnowTheWhole() {
        val lines = (1..100).map { "line $it" }
        val blocks = parseMarkdown("```kotlin\n${lines.joinToString("\n")}\n```").map { it as MdBlock.Code }
        assertEquals(listOf(0, 40, 80), blocks.map { it.firstLine })
        assertEquals(listOf(false, false, true), blocks.map { it.last })
        assertEquals(lines, blocks.flatMap { it.code.lines() })
        assertEquals(listOf(MdGap.None, MdGap.Joined, MdGap.Joined), blocks.map { it.place.gap })
        assertTrue(blocks.all { it.whole === blocks[0].whole })
        assertEquals(lines.joinToString("\n"), blocks[1].whole.text)
        assertEquals("```kotlin\n${lines.joinToString("\n")}\n```", blocks[1].whole.markdown)
        assertEquals("line 100".length, blocks[0].whole.longestLine)
    }

    @Test fun codeLineCountTracksEmptyLinesAndReplacedPreviews() {
        val whole = MdWhole()
        assertEquals(1, whole.lineCount)
        whole.preview(listOf("", "pending"))
        assertEquals(2, whole.lineCount)
        whole.add("")
        assertEquals(1, whole.lineCount)
        whole.preview(listOf("", "new tail"))
        assertEquals(3, whole.lineCount)
        whole.preview(listOf("replacement"))
        assertEquals(2, whole.lineCount)
        whole.settle()
        assertEquals(1, whole.lineCount)
        whole.add("final")
        assertEquals(2, whole.lineCount)
        assertEquals("\nfinal", whole.text)
    }

    @Test fun fencesGrowAroundBackticks() = assertEquals("````md\n```\n````", fencedCode("```", "md"))

    @Test fun tables() {
        check("| a | b | c | d |\n|:--|:-:|--:|---|\n| 1 | **2** | `3` | [4](https://x.dev) |\n| 5 |\n\nend", "table SCE. a | b | c | d / 1 | *2* | `3` | {4 https://x.dev} / 5 |  |  | \np end")
        check("Intro\na | b\n--|--\nx \\| y | `p \\| q`", "p Intro\ntable .. a | b / x | y | `p | q`")
        check("| a |\n|---|\n| one<br>two<br/>**three** |", "table . a / one⏎two⏎*three*")
        check("| a | b |\n|---|\n| c | d |", "p | a | b | |---| | c | d |")
        check("| x | \\(\\frac{1}{|x|}\\) |\n|---|---|\n| 1 | 2 |", "table .. x | $\\frac{1}{|x|}$ / 1 | 2")
        check("| a |\n|---|\n> q", "table . a\n> p q")
    }

    @Test fun longTablesAreCutIntoSlicesWithTheSameColumns() {
        val rows = (1..70).map { "| $it | ${"x".repeat(it)} y |" }
        val source = "| n | text |\n|--:|---|\n" + rows.joinToString("\n")
        val blocks = parseMarkdown(source).map { it as MdBlock.Table }
        assertEquals(listOf(0, 30, 60), blocks.map { it.firstRow })
        assertEquals(listOf(true, false, false), blocks.map { it.header.isNotEmpty() })
        assertEquals(1, blocks.map { it.columns }.distinct().size)
        assertEquals("x".repeat(70), blocks[0].columns[1].longestWord)
        assertEquals(source, blocks[2].whole.markdown)
        assertEquals("70\t${"x".repeat(70)} y", blocks[0].whole.text.lines().last())
    }

    @Test fun emphasis() {
        assertEquals("*bold* /it/ */both/* ~gone~ ~one~", inline("**bold** *it* ***both*** ~~gone~~ ~one~"))
        assertEquals("*a **/b/** c*", inline("**a *b* c**"))
        assertEquals("snake_case_name 2 * 3 * 4 a*b", inline("snake_case_name 2 * 3 * 4 a*b"))
        assertEquals("__init__.py".let { "*init*.py" }, inline("__init__.py"))
        assertEquals("**not closed", inline("**not closed"))
        assertEquals("*中文。*中文", inline("**中文。**中文"))
        assertEquals("~/a and ~/b", inline("~/a and ~/b", MdOptions.Typed.copy(files = false)))
        assertEquals("*x*y", inline("\u200b**x**y").trimStart('\u200b'))
    }

    @Test fun nestedEmphasisKeepsEveryStyle() {
        val spans = (parseMarkdown("**a *b* `c`** [d *e*](https://x.dev)").single() as MdBlock.Paragraph).text
        assertEquals(listOf("a ", "b", " ", "c", " ", "d ", "e"), spans.map { it.text })
        assertTrue(spans[1].bold && spans[1].italic && spans[3].bold && spans[3].code && spans[6].italic)
        assertEquals("https://x.dev", spans[6].link)
    }

    @Test fun links() {
        assertEquals("{docs https://x.dev/a_(b)} end", inline("[docs](https://x.dev/a_(b) \"title\") end"))
        assertEquals("{a b https://x.dev/a b}", inline("[a b](<https://x.dev/a b>)"))
        assertEquals("{https://x.dev/?a=1&b=2 https://x.dev/?a=1&b=2}, ok", inline("https://x.dev/?a=1&b=2, ok"))
        assertEquals("({www.x.dev http://www.x.dev})", inline("(www.x.dev)"))
        assertEquals("{*https://x.dev/a* https://x.dev/a}", inline("**https://x.dev/a**"))
        assertEquals("{me@x.dev mailto:me@x.dev}.", inline("me@x.dev."))
        assertEquals("{https://x.dev https://x.dev} {me@x.dev mailto:me@x.dev}", inline("<https://x.dev> <me@x.dev>"))
        assertEquals("{https://x.dev/路 https://x.dev/路}。好".let { "{https://x.dev/ https://x.dev/}。好" }, inline("https://x.dev/。好"))
        assertEquals("[a] (b) [c]", inline("[a] (b) [c]"))
        assertEquals("[x {y https://y.dev}](https://x.dev)".replace("(https://x.dev)", "({https://x.dev https://x.dev})"), inline("[x [y](https://y.dev)](https://x.dev)"))
    }

    @Test fun referenceLinksResolveWhereverTheyAreDefined() {
        check("[a][x], [x], [X][] and [none]\n\n[x]: https://x.dev \"T\"\n[y]: <https://y.dev>\nmore [y]", "p {a https://x.dev}, {x https://x.dev}, {X https://x.dev} and [none]\np more {y https://y.dev}")
        check("[x]: /first\n[x]: /second\n\n[x]", "p {x /first}")
        check("| [a][x] |\n|---|\n| [x] |\n\n> [x]: https://x.dev", "table . {a https://x.dev} / {x https://x.dev}")
        check("![dark][d]\n\n[d]: ./dark.png", "image ./dark.png (dark)")
    }

    @Test fun footnotes() = check(
        "One[^1] and[^note]. Not[^gone].\n\n[^1]: First.\n[^note]: Second\n    more\n\n    - list\n\nAfter",
        "p One[^1] and[^note]. Not[^gone].\n^1 p First.\n^note p Second more\n^ - p list\np After".replace("[^gone]", "[^gone]"),
    )

    @Test fun undefinedFootnotesStayText() = assertFalse((parseMarkdown("a[^x]").single() as MdBlock.Paragraph).text.any { it.note })

    @Test fun images() {
        check("![a](./a.png)", "image ./a.png (a)")
        check("Shot:\n![a](a.png)\n![b](b.mp4) \\\n![c](c.mp3)\n\nx ![i](i.svg) y", "p Shot:\nimage a.png (a)\nvideo b.mp4 (b)\naudio c.mp3 (c)\np x !(i i.svg) y")
        check("**Dialog** ![a](a.png) ![b](b.png)", "p *Dialog*\nimage a.png (a)\nimage b.png (b)")
        check("[![ci](https://x.dev/ci.svg)](https://x.dev)", "image https://x.dev/ci.svg (ci) -> https://x.dev")
        check("download: ![sheet](./report.csv) ![d](https://x.dev/a/b.pdf?x=1)", "p download: {report.csv ./report.csv} {b.pdf https://x.dev/a/b.pdf?x=1}")
        check("<img width=\"9\" alt=\"A &gt; [b]\" src=\"https://x.dev/a.png?a=1&amp;b=2\" />", "image https://x.dev/a.png?a=1&b=2 (A > [b])")
    }

    @Test fun escapesAndEntities() {
        assertEquals("*a* [b] `c` \\d", inline("\\*a\\* \\[b\\] \\`c\\` \\d", MdOptions(math = false)))
        assertEquals("a & b © < — ✓ &nope; A", inline("a &amp; b &copy; &lt; &mdash; &#10003; &nope; &#x41;"))
        assertEquals("Saved to {C:\\Users\\me\\.t3\\_build\\shot.png C:\\Users\\me\\.t3\\_build\\shot.png}, then *this*.", inline("Saved to C:\\Users\\me\\.t3\\_build\\shot.png, then \\*this\\*."))
        check("![s](C:\\work\\.t3\\_b\\shot.png)", "image C:\\work\\.t3\\_b\\shot.png (s)")
    }

    @Test fun inlineHtml() {
        assertEquals("Line one⏎line two", inline("Line one</br>line two"))
        assertEquals("a {b c https://x.dev} d", inline("a <a href='https://x.dev'>b c</a> d"))
        assertEquals("Run this now", inline("Run <a href=\"javascript:alert(1)\">this</a> now"))
        assertEquals("New release", inline("<br-label>New</br-label> release"))
        assertEquals("a b", inline("a <!-- hidden --><b>b</b>"))
        assertEquals("漢 (かん) 字", inline("<ruby>漢<rt>かん</rt></ruby>字"))
        assertEquals("漢(かん)", inline("<ruby>漢<rp>(</rp><rt>かん</rt><rp>)</rp></ruby>"))
        assertEquals("Use List<String> or a < b > c", inline("Use List<String> or a < b > c"))
        assertEquals("`<br>`", inline("`<br>`"))
    }

    @Test fun placeholdersInAngleBracketsStay() {
        assertEquals("Run git checkout <branch-name>, then set <api-key>.", inline("Run git checkout <branch-name>, then set <api-key>."))
        assertEquals("a </br-label> b", inline("a </br-label> b"))
        assertEquals("x and <x-a>", inline("<x-a>x</x-a> and <x-a>"))
        check("<details><summary><b>Rename</b> <branch-name></summary>\nx\n</details>", "fold Rename <branch-name>\n| p x")
        // Words that are the names of tags as well.
        assertEquals("Run cp <source> <target>, or git commit -m <title>.", inline("Run cp <source> <target>, or git commit -m <title>."))
        assertEquals("open <link> then type <input/>", inline("open <link> then <b>type</b> <input/>"))
        check("<details><summary>Copy <source></summary>\nx\n</details>", "fold Copy <source>\n| p x")
        // With another half, with attributes or among nothing but tags they are tags.
        assertEquals("Name and Age", inline("<label>Name</label> and <label for=\"age\">Age</label>"))
        assertEquals("a b", inline("a <video src=\"x.mp4\"><source src=\"x.webm\"></video>b"))
        assertEquals("", inline("<section>"))
        assertEquals("one", inline("<section>one</section>"))
        check("<picture>\n<source srcset=\"dark.png\">\n<img src=\"a.png\" alt=\"A\">\n</picture>", "image a.png (A)")
    }

    @Test fun tagsPeopleTypeAreWords() {
        for (typed in listOf("why is the <button> cut off", "replace <thread-id> with <b>one</b>", "a <br> b <!-- c --> d", "the <div> in <details> is <p>wide</p>", "<!-- note -->", "<details><summary>a</summary>b</details>"))
            assertEquals(typed, inline(typed, MdOptions.Typed))
        assertEquals("{https://x.dev https://x.dev}", inline("<https://x.dev>", MdOptions.Typed))
    }

    @Test fun blockHtml() {
        check("<div align=\"center\">\n    <img src=\"a.png\" alt=\"A\">\n</div>\n\n<!-- bot\n# hidden\n-->\n<p>one</p><p>two</p>\n# h", "image a.png (A)\np one\np two\nh1 h")
        check("<a href=\"https://x.dev\">\n  <img src='b.svg' alt='R'/>\n</a>", "image b.svg (R) -> https://x.dev")
        check("<!-- never closed\n\ntext", "p <!-- never closed\np text")
    }

    @Test fun folds() {
        check(
            "Short.\n\n<details>\n<summary>Long <b>one</b> &amp; more</summary>\n\n## In\n- a\n\n<details open><summary>Inner</summary>\ndeep\n</details>\n\nrest\n\n</details>\n\nAfter.",
            """
            p Short.
            fold Long one & more
            | h2 In
            | - p a
            | fold Inner open
            | | p deep
            | p rest
            p After.
            """,
        )
        check("<details>\nno name\n</details>", "fold Details\n| p no name")
        check("```html\n<details>\n```\nUse `<details>` here.", "code html 0 last: <details>\np Use `<details>` here.")
        check("Text <details><summary>inline</summary>body</details> more", "p Text\np *inline*\np body\np more")
        check("<details>\n<summary>Plan</summary>\n\n```html\n</details>", "fold Plan\n| code html 0 last open: </details>")
        check("- a\n  <details><summary>S</summary>\n\n  b\n  </details>\n- c", "- p a\n. fold S\n. | p b\n- p c")
        check("<details>\n<summary title=\"a > b\"><b title='c > d'>Step</b></summary>\nBody\n</details>", "fold Step\n| p Body")
        val folds = parseMarkdown("<details><summary>a</summary>\nx\n</details>\n\n<details><summary>b</summary>\ny\n</details>")
        assertEquals(2, folds.flatMap { it.folds }.distinct().size)
        assertEquals((folds[0] as MdBlock.Fold).fold, folds[1].folds.single())
    }

    @Test fun frontmatter() {
        val file = MdOptions(frontmatter = true)
        check("---\nname: skill\nx: 1\n---\n# Skill", "h1 Skill", file)
        check("---\na: 1\n", "rule\np a: 1", file)
        check("---\nHello there\n\n---\nend", "rule\np Hello there\nrule\np end", file)
        check("# A\n\n---\nb: 1\n\n---", "h1 A\nrule\np b: 1\nrule", file)
    }

    @Test fun anAnswerThatBeginsWithARuleKeepsItsWords() =
        check("---\n\n## Summary\nI changed three files.\n\n---\nNext steps", "rule\nh2 Summary\np I changed three files.\nrule\np Next steps")

    @Test fun anUnderlineBelowMereDefinitionsIsText() {
        check("[INFO]: Done\n=====", "p =====")
        check("[1]: https://x.dev\n-- \nMe", "p -- Me")
        check("[1]: https://x.dev\n-\nend", "- p\np end")
        check("[1]: https://x.dev\n---\nend", "rule\np end")
        check("[INFO]: Done\n=====\nsee [INFO]", "p ===== see {INFO Done}")
    }

    @Test fun aSectionWithoutANameHoldsWhatIsChangedLater() {
        val rows = (1..40).map { if (it == 35) "| a much wider `cell` | x |" else "| $it | x |" }
        val table = parseMarkdown("<details>\n\n| a | b |\n|---|---|\n" + rows.joinToString("\n") + "\n\n</details>")
        assertTrue(table[0] is MdBlock.Fold)
        val slices = table.drop(1).map { it as MdBlock.Table }
        assertEquals(listOf(30, 10), slices.map { it.rows.size })
        assertEquals(slices[1].columns, slices[0].columns)
        assertEquals("fold Details\n| p {a https://x.dev}", sketch(MarkdownStream().update("<details>\n\n[a][r]\n\n</details>\n\n[r]: https://x.dev\n\n")))
    }

    @Test fun mathDelimiters() {
        assertEquals("Inline $" + "x^2$ and $" + "y_1$, display $" + "\$a+b$$ and $$" + "c$$.", inline("Inline \$x^2\$ and \\(y_1\\), display \$\$a+b\$\$ and \\[c\\]."))
        check("$$\n\\frac{a}{b}\n$$", "math: \\frac{a}{b}")
        check("Where\n\\[\nx\n- y\n# z\n\\]\nafter", "p Where\nmath: x⏎- y⏎# z\np after")
        check("> $$\n> x\n> $$", "> math: x")
        check("$\$x^2\n+y^2$$", "math: x^2⏎+y^2")
        check("```math\na\n```", "math: a")
        check("```math\na\n```", "code math 0 last: a", MdOptions(math = false))
        check("$\$E=mc^2", "p $\$E=mc^2")
        check("$$\nx^2", "p $$ x^2")
        assertEquals("\$x\$ (y)", inline("\$x\$ \\(y\\)", MdOptions(math = false)))
    }

    @Test fun moneyIsNotMath() {
        for (prose in listOf(
            "It costs $5 and $10.", "Budget $5-$10 per seat, or $20,000-$30,000 a year.", "Plans are $5/$10 monthly.", "Pay $5,$10 now.",
            "Run \$browser then \$deploy on it.", "Set \$HOME before running.", "Set \$HOME,\$PATH before running.", "Set \$HOME, \$PATH before running.",
            "Set \$HOME,\${PATH} before running.", "Set \$HOME,$? before running.", "Set \$HOME,$@ before running.", "Set \$HOME,$(pwd) before running.", "Pay $1,000,$2,000 now.",
        )) assertEquals(prose, inline(prose))
        assertEquals("Escaped \$x\$ stays.", inline("Escaped \\\$x\\\$ stays."))
        assertEquals("As shown in [1] and [2, 3].", inline("As shown in \\[1\\] and \\[2, 3\\]."))
        assertEquals("Set \$TOKEN, then open {users https://g.com/u?\$select=id}.", inline("Set \$TOKEN, then open [users](https://g.com/u?\$select=id)."))
        assertEquals("Edit {routes/\$id.tsx /repo/routes/\$id.tsx} and {a/\$b.ts /repo/a/\$b.ts}.", inline("Edit [routes/\$id.tsx](/repo/routes/\$id.tsx) and [a/\$b.ts](/repo/a/\$b.ts)."))
        assertEquals("Pay $10 to edit {_app.\$id.tsx /repo/_app.\$id.tsx}.", inline("Pay $10 to edit [\\_app.\$id.tsx](/repo/_app.\$id.tsx)."))
        assertEquals("Pay $5 for {\$org-\$repo.ts /r/\$org-\$repo.ts} then \$y\$.", inline("Pay $5 for [\$org-\$repo.ts](/r/\$org-\$repo.ts) then \$y\$."))
        assertTrue((parseMarkdown("Pay $5 for [\$x^2\$](/r/\$id.ts) and \$[0,1)\$.").single() as MdBlock.Paragraph).text.count { it.math } == 2)
        assertEquals("Pay $5 for {\$[0,1)\$ https://example.com}", inline("Pay $5 for [\$[0,1)\$](https://example.com)"))
        assertEquals("Cost \$a\\\$b\$ and \$\\left(x\\right)\$.", inline("Cost \$a\\\$b\$ and \\(\\left(x\\right)\\)."))
    }

    @Test fun diagrams() = check("```mermaid\ngraph TD\nA-->B\n```", "diagram: graph TD⏎A-->B")

    @Test fun filesInCodeAndProse() {
        assertEquals("See {`src/math.ts:2` src/math.ts:2} and {`./README.md` ./README.md}.", inline("See `src/math.ts:2` and `./README.md`."))
        assertEquals("Saved to {/tmp/a/notes.md /tmp/a/notes.md}.", inline("Saved to /tmp/a/notes.md."))
        assertEquals("Run `vp test run`, `useMemo`, `127.0.0.1:4176`.", inline("Run `vp test run`, `useMemo`, `127.0.0.1:4176`."))
        assertEquals("{`src/a.ts` ./src/a.ts}", inline("[`src/a.ts`](./src/a.ts)"))
        assertEquals("`C:\\repo\\a.ts` {`/home/a/b.ts` /home/a/b.ts}", inline("`C:\\repo\\a.ts` `/home/a/b.ts`", MdOptions(windowsDrivePaths = false)))
    }

    @Test fun rightToLeft() {
        val blocks = parseMarkdown("## للنمو والتقوية\n\n- **Plantur**، Haarserum 100 مل، سيروم مخصص للشعر الطويل بالكافيين، أغلى واحد في القائمة.\n- npm\n\nEnglish text\n\n```\nمرحبا\n```")
        assertEquals(listOf(true, true, true, false, false), blocks.map { it.place.rtl })
        assertEquals(TextDirection.Ltr, textDirection("The word مرحبا means hello."))
    }

    @Test fun sourceRangesHoldTheAuthoredMarkdown() {
        val source = "# Title\n\nPara *one*\nmore\n\n- item\n  - [x] inner\n\n> quote\n\n```js\nx\n```\n\n| a |\n|---|\n| b |\n"
        val blocks = parseMarkdown(source)
        assertEquals(
            listOf("# Title", "Para *one*\nmore", "- item", "- [x] inner", "> quote", "```js\nx\n```", "| a |\n|---|\n| b |"),
            blocks.map { markdownOf(source, it) },
        )
        assertEquals("- item\n  - [x] inner\n\n> quote", markdownOf(source, blocks[2], blocks[4]))
        assertEquals("item", blocks[2].plainText)
    }

    @Test(timeout = 30_000) fun deepNestingEnds() {
        fun only(source: String) = parseMarkdown(source).single() as MdBlock.Paragraph
        val quoted = only("> ".repeat(200) + "x")
        assertEquals("x", quoted.plainText)
        assertEquals(200, quoted.place.containers.count { it is MdContainer.Quote })
        // A link holds no other link, so only the innermost pair is one.
        val linked = only("[".repeat(3000) + "a" + "](b)".repeat(3000)).text
        assertEquals(listOf("[".repeat(2999) to null, "a" to "b", "](b)".repeat(2999) to null), linked.map { it.text to it.link })
        val open = "*a ".repeat(3000).trimEnd()
        assertEquals(open, inline(open))
        val marks = "$".repeat(2000) + "`".repeat(2000) + "<".repeat(2000)
        assertEquals(marks, inline(marks))
    }
}
