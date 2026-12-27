package dev.mako.vita.protocol

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownStreamTest {
    private val answer = """
        # Plan for `checkout`

        The **total** is *wrong* when [a coupon](https://x.dev/c?a=1) and [this ref][r] apply, see `src/cart/total.ts:42` and /tmp/log/a.txt here[^1].

        1. Read the code
           with care
        2. Fix it:

           ```ts title="x"
           export const total = (a: number) => a * 2
           	tabbed

           ```
           > quoted **bold**
        3. Test
           - [ ] unit
           - [x] e2e
             - deeper

        > [!TIP]
        > Use a table:
        >
        > | Name | Value |
        > |:-----|------:|
        > | a \| b | `1` |
        > | c | **2**<br>3 |

        <details>
        <summary>More <b>here</b></summary>

        Hidden ${'$'}x^2${'$'} and \(y\).

        $$
        \sum_i x_i
        $$

        </details>

        ![shot](./shot.png)

        ```mermaid
        graph TD
        A-->B
        ```

        Setext
        ------
        مرحبا بالعالم

        <!-- gone -->
        Last line with https://example.com/path, me@x.dev and ~~old~~ ***new***.

        [r]: https://ref.dev "Title"
        [^1]: A note
            that goes on.
    """.trimIndent()

    private fun feed(text: String, options: MdOptions = MdOptions(document = "d"), step: () -> Int, each: (String, List<MdBlock>) -> Unit = { _, _ -> }): List<MdBlock> {
        val stream = MarkdownStream(options)
        var at = 0
        while (at < text.length) {
            at = minOf(text.length, at + step())
            val part = text.substring(0, at)
            each(part, stream.update(part))
        }
        return stream.update(text, finished = true)
    }

    @Test fun anyStepsEndWithTheBlocksOfTheWhole() {
        val random = Random(7)
        val whole = parseMarkdown(answer, MdOptions(document = "d"))
        assertTrue(whole.size > 20)
        repeat(60) {
            val largest = 1 + random.nextInt(60)
            val blocks = feed(answer, step = { 1 + random.nextInt(largest) })
            assertEquals(sketch(whole), sketch(blocks))
            assertEquals(whole, blocks)
        }
    }

    @Test fun everyPrefixFinishesLikeItselfParsedWhole() {
        val stream = MarkdownStream(MdOptions(document = "d"))
        for (end in 1..answer.length) {
            val prefix = answer.substring(0, end)
            stream.update(prefix)
            assertEquals(prefix, parseMarkdown(prefix, MdOptions(document = "d")), stream.update(prefix, finished = true))
        }
    }

    @Test fun randomMarkdownStreamsLikeItParses() {
        val pieces = listOf("a", "word ", "\n", "\n\n", "- ", "  ", "    ", "1. ", "> ", "# ", "```", "~~~", "`", "*", "**", "_", "~~", "[", "](", ")", "]", "[x]: y", "|", "|---|", "\n|a|b|\n|-|-|\n", "$", "$$", "\\", "\\[", "\\]", "<details>", "</details>", "<summary>s</summary>", "<!--", "-->", "---", "===", "![", "&amp;", "<br>", "\t", "[^1]", "[^1]: n", "مرحبا ")
        val random = Random(11)
        repeat(1500) {
            val text = buildString { repeat(2 + random.nextInt(24)) { append(pieces.random(random)) } }
            val blocks = feed(text, step = { 1 + random.nextInt(9) })
            assertEquals(text, sketch(parseMarkdown(text, MdOptions(document = "d"))), sketch(blocks))
        }
    }

    @Test fun finishedBlocksKeepTheirInstances() {
        var before: List<MdBlock> = emptyList()
        feed(answer, step = { 3 }) { part, blocks ->
            // Everything but the last few blocks, which one line can still change, is the same object.
            for (index in 0 until minOf(before.size, blocks.size) - 2) if (before[index] == blocks[index]) assertSame("$index in $part", before[index], blocks[index])
            before = blocks
        }
    }

    @Test fun onlyTheParagraphBeingWrittenChanges() {
        val stream = MarkdownStream()
        val first = stream.update("# A\n\none\n\n- two\n- thr")
        val second = stream.update("# A\n\none\n\n- two\n- three")
        assertEquals(4, second.size)
        for (index in 0..2) assertSame(first[index], second[index])
        assertEquals("three", second[3].plainText)
    }

    @Test fun aLateDefinitionReplacesOnlyTheBlockThatUsesIt() {
        val stream = MarkdownStream()
        val first = stream.update("[a][r]\n\nother\n\n")
        val second = stream.update("[a][r]\n\nother\n\n[r]: https://x.dev\n\n")
        assertEquals("p [a][r]\np other", sketch(first))
        assertEquals("p {a https://x.dev}\np other", sketch(second))
        assertSame(first[1], second[1])
    }

    @Test fun aChangedTextStartsOver() {
        val stream = MarkdownStream()
        stream.update("one\n\ntwo\n\nthree")
        assertEquals("p uno\np two\np three", sketch(stream.update("uno\n\ntwo\n\nthree")))
        assertEquals("p u", sketch(stream.update("u")))
    }

    private fun live(text: String) = sketch(MarkdownStream(MdOptions(document = "d")).update(text))

    @Test fun halfAConstructReadsAsItWill() {
        assertEquals("p a *bo*", live("a **bo"))
        assertEquals("p a", live("a **"))
        assertEquals("p a *b*", live("a **b*"))
        assertEquals("p a /b/", live("a *b"))
        assertEquals("p match *.kt", live("match *.kt"))
        assertEquals("p run `ls -l`", live("run `ls -l"))
        assertEquals("p run `ls`", live("run ``ls`"))
        assertEquals("p see docs", live("see [docs"))
        assertEquals("p see docs", live("see [docs]"))
        assertEquals("p see {docs }", live("see [docs](https://x"))
        assertEquals("p see {docs }", live("see [docs](https://x.dev \"ti"))
        assertEquals("p see", live("see ![alt](htt"))
        assertEquals("p a", live("a <br"))
        assertEquals("p a &", live("a &amp;"))
        assertEquals("p a", live("a &am"))
        assertEquals("p sum", live("sum \\(x +"))
        assertEquals("p a", live("a\n-"))
        assertEquals("p a", live("a\n\n1."))
        assertEquals("p a", live("a\n\n``"))
        assertEquals("p a", live("a\n\n```kot"))
        assertEquals("p a\ncode kotlin 0 last open: ", live("a\n\n```kotlin\n"))
        assertEquals("code kotlin 0 last open: x", live("```kotlin\nx\n``"))
        assertEquals("p a", live("a\n\n| x | y |"))
        assertEquals("p a", live("a\n\n| x | y |\n|--"))
        assertEquals("p a\ntable .. x | y", live("a\n\n| x | y |\n|---|---|\n"))
        assertEquals("p a\ntable .. x | y / 1 | ", live("a\n\n| x | y |\n|---|---|\n| 1"))
        assertEquals("math open: x^2", live("$$\nx^2"))
        assertEquals("diagram open: graph TD", live("```mermaid\ngraph TD"))
        assertEquals("p a", live("a\n\n<details"))
        assertEquals("", live("> [!NO"))
        assertEquals("- p", live("- [ "))
    }

    /** What is on screen may grow, but text that was shown must not go away and come back. */
    @Test fun nothingFlickersWhileAnAnswerArrives() {
        var shown = ""
        // The definitions at the end turn names further up into links, once.
        feed(answer.substringBefore("[r]: "), step = { 1 }) { part, blocks ->
            val next = blocks.joinToString("\n") { it.plainText }
            val lost = shown.length - shown.commonPrefixWith(next).length
            assertTrue("lost $lost characters at …${part.takeLast(30)}: ${shown.takeLast(30)}", lost <= 24)
            shown = next
        }
    }

    @Test fun theCostOfAnUpdateDoesNotGrowWithTheAnswer() {
        val long = buildString {
            while (length < 200_000) append(answer.replace("[r]:", "[r$length]:")).append("\n\n")
        }
        val stream = MarkdownStream()
        var at = 0
        val costs = ArrayList<Long>()
        val times = ArrayList<Long>()
        while (at < long.length) {
            at = minOf(long.length, at + 20)
            val part = long.substring(0, at)
            val before = stream.work
            val start = System.nanoTime()
            stream.update(part)
            times += System.nanoTime() - start
            costs += stream.work - before
        }
        assertEquals(10_000, costs.size, 60)
        assertTrue("largest ${costs.max()}", costs.max() < 4_000)
        val early = costs.subList(500, 2_500).average()
        val late = costs.takeLast(2_000).average()
        assertTrue("early $early late $late", late < early * 1.25)
        println("update: early ${times.subList(2_000, 4_000).average().toLong() / 1000} µs, late ${times.takeLast(2_000).average().toLong() / 1000} µs")
    }

    @Test fun aLongCodeBlockCostsNoMoreThanAShortOne() {
        val code = "```kotlin\n" + "val value = compute(1, 2, 3)\n".repeat(7_000)
        val stream = MarkdownStream()
        var at = 0
        var most = 0L
        while (at < code.length) {
            at = minOf(code.length, at + 20)
            val before = stream.work
            stream.update(code.substring(0, at))
            most = maxOf(most, stream.work - before)
        }
        assertTrue("$most", most < 200)
        val slices = stream.update(code).map { it as MdBlock.Code }
        assertEquals(175, slices.size)
        assertFalse(slices.last().closed)
        assertEquals(code.removePrefix("```kotlin\n").trimEnd('\n'), slices[3].whole.text)
    }

    private fun assertEquals(expected: Int, actual: Int, slack: Int) = assertTrue("$actual", actual in expected - slack..expected + slack)
}
