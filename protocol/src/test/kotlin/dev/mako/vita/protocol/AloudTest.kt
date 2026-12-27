package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private fun speech(markdown: String, skipCode: Boolean = true, options: MdOptions = MdOptions(math = false), math: (String) -> String? = { null }) =
    aloudSpeech(parseMarkdown(markdown, options), skipCode, math)

private fun said(markdown: String, skipCode: Boolean = true) = speech(markdown, skipCode).text

class AloudTest {
    @Test
    fun `reads prose and identifiers without link targets or code blocks`() {
        val text = "# Findings\n\nUse **readAloud** and `message.id`. [Details](https://example.com/private).\n\n```ts\nsecret();\n```\n\nDone."
        assertEquals("Findings.\nUse readAloud and message.id. Details.\nDone.", said(text))
        assertTrue("secret();" in said(text, skipCode = false))
        assertEquals("", said("![image](https://example.com/image)\n\n<!-- hidden -->"))
        assertEquals("Hello.\nworld.\nFirst.\nSecond.", said("Hello  \nworld.\n\n> First.\n>\n> Second."))
        assertEquals("Check the logs.", said("> [!NOTE]\n> Check the logs."))
        // The mark of a footnote is not a word. Its text is read where it stands.
        assertEquals("Ship on Friday.\nConfirmed.", said("Ship on Friday[^date].\n\n[^date]: Confirmed."))
        assertEquals("Alpha.\nBeta.", said("Alpha<br />Beta"))
    }

    @Test
    fun `never reads a diagram, and reads formulas as the words given for them`() {
        assertEquals("Flow:\nDone.", said("Flow:\n\n```mermaid\ngraph TD\n  A-->B\n```\n\nDone.", skipCode = false))
        val markdown = "Area is \$\\pi r^2\$ here.\n\n\$\$\n\\frac{a}{b}\n\$\$\n\nCosts \$5 or \$10."
        val words = mapOf("\\pi r^2" to "pi r squared", "\\frac{a}{b}" to "a over b")
        val blocks = parseMarkdown(markdown, MdOptions(math = true))
        assertEquals(listOf(AloudFormula("\\pi r^2", false), AloudFormula("\\frac{a}{b}", true)), aloudFormulas(blocks))
        val speech = aloudSpeech(blocks, true, words::get)
        assertEquals("Area is pi r squared here.\na over b.\nCosts \$5 or \$10.", speech.text)
        // Every word said for a formula marks all of it.
        val formula = blocks[0].plainText.indexOf("\\pi")
        assertEquals(AloudPlace(0, formula, formula + 7), speech.text.indexOf("squared").let { speech.placeOf(it, it + 7) })
        assertTrue("\$\\pi r^2\$" in said(markdown))
    }

    @Test
    fun `says files and bare addresses the way a person would`() {
        assertEquals(
            "Open SpeechAligner.ts line 120, a.ts line 4, b.ts lines 10 to 20, and the reader.",
            said("Open `apps/server/src/SpeechAligner.ts:120`, [`a.ts:4`](/repo/a.ts#L4), `b.ts:10-20`, and [the reader](src/reader.ts)."),
        )
        assertEquals(
            "t3code pull request 35910, t3code commit 7ff4ccb, index.css in t3code, Release Notes.md in docs, a b.md in r, proj merge request 7, " +
                "t3.codes/docs, example.com, labeled, example.com.",
            said(
                listOf(
                    "https://github.com/pingdotgg/t3code/pull/35910", "https://github.com/pingdotgg/t3code/commit/7ff4ccb5231f9e0a8d6c4b2e1f0a9b8c7d6e5f4a",
                    "https://github.com/pingdotgg/t3code/blob/main/apps/web/src/index.css#L4", "https://github.com/o/docs/blob/main/Release%20Notes.md",
                    "https://gitlab.com/o/r/-/blob/main/a%0Ab.md", "https://gitlab.com/group/sub/proj/-/merge_requests/7", "<https://t3.codes/docs>",
                    "https://example.com/api/v2/users?filter=active", "[labeled](https://example.com/a/b/c)", "<https://example.com:/api/v2?token=secret>",
                ).joinToString(", "),
            ),
        )
        assertEquals("Go to example.com, now.", said("Go to https://example.com, now"))
        assertEquals("See app.ts line 42, then b.ts lines 4 to 9 and /api/users.json.", said("See /home/me/.t3/app.ts:42, then **/home/me/b.ts#L4-L9** and /api/users.json."))
        assertEquals("/tmp/a.ts then a.ts.", said("[/tmp/a.ts](https://example.com) then /tmp/a.ts"))
        assertEquals("/tmp/a.ts then a.ts.", said("[`/tmp/a.ts`](https://example.com) then `/tmp/a.ts`"))
    }

    @Test
    fun `a drive path is a file only where the host shows it as one`() {
        val markdown = "Open C:\\Users\\me\\.t3\\shot.png and C:/work/a.ts:3 too"
        assertEquals("Open shot.png and a.ts line 3 too.", said(markdown))
        assertEquals("Open C:\\Users\\me\\.t3\\shot.png and C:/work/a.ts:3 too.", speech(markdown, options = MdOptions(math = false, windowsDrivePaths = false)).text)
    }

    @Test
    fun `names keys and emoji, leaving arrows in prose to the voice`() {
        assertEquals("Press Command K or Option Shift Down, then Escape. A → B.", said("Press ⌘K or `⌥⇧↓`, then ⎋. A → B."))
        val markdown = "Done \uD83C\uDF89, all pass \uD83D\uDC4D\uD83C\uDFFD."
        val speech = speech(markdown)
        assertEquals("Done party popper, all pass thumbs up.", speech.text)
        assertEquals(AloudPlace(0, 5, 7), speech.text.indexOf("popper").let { speech.placeOf(it, it + 6) })
        assertEquals("A woman technologist and 3 things.", said("A \uD83D\uDC69\u200D\uD83D\uDCBB and 3 things"))
        assertEquals("Run \uD83C\uDF89.", said("Run `\uD83C\uDF89`"))
    }

    @Test
    fun `ends every heading, item and row as its own sentence`() {
        assertEquals(
            "Next steps.\nRun the tests.\nPush the branch:\ncheck CI.\nFile, Change.\na.ts, Adds x.\nSee (the docs).",
            said("## Next steps\n\n1. Run the tests\n2. Push the branch:\n   - check CI\n\n| File | Change |\n| --- | --- |\n| a.ts | Adds `x` |\n\nSee (the docs)"),
        )
        assertEquals("هل فشل الاختبار؟\nٹیسٹ ناکام ہوا۔", said("- هل فشل الاختبار؟\n- ٹیسٹ ناکام ہوا۔"))
        assertEquals("「成功！」\n『完了。』」\n（测试通过。）", said("- 「成功！」\n- 『完了。』」\n- （测试通过。）"))
        assertEquals("Tout est prêt ?", said("Tout est prêt&nbsp;?").replace('\u00a0', ' '))
        assertEquals("a, ?\nb, c.", said("| a | ? |\n| - | - |\n| b | c |"))
    }

    @Test
    fun `finds the block and word being read`() {
        val markdown = "# Plan\n\nUse **readAloud** and see [the docs](https://example.com).\n\n| File | Change |\n| --- | --- |\n| b | Adds `x` |\n\nThe cat saw the **cat**."
        val blocks = parseMarkdown(markdown, MdOptions(math = false))
        val speech = aloudSpeech(blocks, true)
        fun marked(at: Int, length: Int) = speech.placeOf(at, at + length)!!.let { it.block to blocks[it.block].plainText.substring(it.start, it.end) }
        assertEquals(1 to "readAloud", marked(speech.text.indexOf("readAloud"), 9))
        assertEquals(1 to "docs.", marked(speech.text.indexOf("docs."), 5))
        assertEquals(2 to "Adds", marked(speech.text.indexOf("Adds"), 4))
        assertEquals(3 to "cat.", marked(speech.text.lastIndexOf("cat."), 4))
        assertEquals(blocks[3].plainText.lastIndexOf("cat"), speech.placeOf(speech.text.lastIndexOf("cat."), speech.text.length)!!.start)
    }

    @Test
    fun `reads from a tapped word, else from the start of its line`() {
        val blocks = parseMarkdown("Einstein wrote it `lib/a.ts:3`.\n\n| a | b |\n| - | - |\n| c | |\n\n```ts\ncode();\n```\n\nYes.\n\nYes.", MdOptions(math = false))
        val speech = aloudSpeech(blocks, true)
        fun tap(block: Int, offset: Int) = speech.tapped(block, offset, blocks[block].plainText)?.let { speech.text.substring(it, speech.text.length).substringBefore('\n') }
        assertEquals("wrote it a.ts line 3.", tap(0, 11))
        // Anywhere on a file chip starts at its first word.
        assertEquals("a.ts line 3.", tap(0, blocks[0].plainText.indexOf(":3")))
        assertEquals("Einstein wrote it a.ts line 3.", tap(0, blocks[0].plainText.length))
        assertEquals("c.", tap(1, blocks[1].plainText.indexOf('c')))
        assertEquals("c.", tap(1, blocks[1].plainText.length))
        // A skipped code block has nothing to tap, but reading from it goes on after it.
        assertNull(tap(2, 1))
        assertEquals(speech.text.length - "Yes.\nYes.".length, speech.wordFrom(2, 1))
        assertEquals(speech.text.length - 4, speech.wordFrom(4, 0))
        assertNull(speech.wordFrom(4, 4))
    }

    private fun split(text: String, limit: Int) = splitAloud(text, limit).map { it.text }

    @Test
    fun `splits long replies without losing words or cutting characters`() {
        val text = "First sentence. " + "\uD83D\uDE42".repeat(15) + " tail"
        val pieces = split(text, 20)
        assertEquals("First sentence.", pieces[0])
        assertTrue(pieces.all { it.length <= 20 && !it.last().isHighSurrogate() })
        assertEquals(text.replace(" ", ""), pieces.joinToString("").replace(" ", ""))
        val padded = "  $text\n"
        for (piece in splitAloud(padded, 20)) assertEquals(piece.text, padded.substring(piece.start, piece.start + piece.text.length))
        assertEquals(listOf("He said \"Done.\"", "Then we (all) left."), split("He said \"Done.\" Then we (all) left.", 23))
        assertEquals(listOf("我修复了这个错误。测试全部通过。", "现在可以合并了。"), split("我修复了这个错误。测试全部通过。现在可以合并了。", 20))
        assertEquals(listOf("「『成功！』」", "次に進みます。"), split("「『成功！』」次に進みます。", 10))
        assertEquals(listOf("\"成功！\"", "\"次に進みます。\""), split("\"成功！\"\"次に進みます。\"", 10))
        assertEquals(listOf("هل فشل الاختبار؟", "هل كان المنفذ مشغولا الآن؟"), split("هل فشل الاختبار؟ هل كان المنفذ مشغولا الآن؟", 30))
        assertEquals(listOf("هل فشل الاختبار؟نعم كان", "المنفذ مشغولا"), split("هل فشل الاختبار؟نعم كان المنفذ مشغولا", 30))
        assertEquals(listOf("Run the check on", "example.com now"), split("Run the check on example.com now", 25))
        assertEquals(listOf("He said", "\"Done.\"", "Then we left."), split("He said \"Done.\" Then we left.", 14))
        assertEquals(listOf("よし。", "次「成功！」次"), split("よし。次「成功！」次", 8))
    }

    @Test
    fun `picks speech up from the start of a word's sentence`() {
        for ((text, word, sentence) in listOf(
            Triple("Done.\nReads the manifest first. Streams a terminal result.", "terminal", "Streams"),
            Triple("Done.\nReads the manifest first. Streams a terminal result.", "manifest", "Reads"),
            Triple("It says \"Done.\" Restart the server.", "server", "Restart"),
            Triple("It asks (“Ready?”) \"Run the tests.\"", "tests", "\"Run"),
            Triple("Fue «¿Listo?» Después seguimos.", "seguimos", "Después"),
            Triple("„Fertig!“ Danach läuft der Test.", "Test", "Danach"),
            Triple("Il dit « Terminé ! » Reprenez le test.", "test", "Reprenez"),
            Triple("测试通过了。现在可以合并。", "合并", "现在"),
            Triple("「成功！」次に進みます。", "進み", "次に"),
            Triple("هل فشل الاختبار؟نعم، كان المنفذ مشغولا.", "المنفذ", "نعم"),
            Triple("ٹیسٹ ناکام ہوا۔ سرور دوبارہ شروع کریں۔", "دوبارہ", "سرور"),
            Triple("श्लोक समाप्त॥ अब आगे पढ़ें॥", "आगे", "अब"),
        )) assertEquals(text, text.indexOf(sentence), aloudSentenceStart(text, text.indexOf(word)))
        val long = "word ".repeat(100) + "end"
        assertEquals(long.indexOf("end"), aloudSentenceStart(long, long.indexOf("end")))
        val arabic = "قال (هل فشل؟)نعم، كان مشغولا."
        assertEquals(arabic.indexOf("نعم") until arabic.indexOf(" كان"), aloudWordAt(arabic, arabic.indexOf("نعم")))
    }

    @Test
    fun `follows word timings and guesses them when there are none`() {
        val track = AloudTrack("one two")
        track.add(AloudTimings(listOf(AloudWord(0, 3, 0.0, 1.0)), listOf(AloudLevel(0.0, 0.2), AloudLevel(0.1, 0.8))))
        track.add(AloudTimings(listOf(AloudWord(4, 7, 1.0, 2.0)), done = true))
        assertEquals(listOf(0, 0, 4, 4), listOf(0.0, 0.9, 0.98, 5.0).map { track.wordAt(it)!!.start })
        assertEquals(1.0, track.secondsAt(5)!!, 0.0)
        assertEquals(listOf(0.2f, 0.8f, 0.8f, 0f), listOf(0.04, 0.06, 0.19, 0.3).map(track::levelAt))

        // One timing spans two sentences without a space. Going to the second reads again instead.
        val wide = "测试通过了。现在可以合并。"
        val unspaced = AloudTrack(wide).apply { add(AloudTimings(listOf(AloudWord(0, wide.length, 0.0, 3.0)), done = true)) }
        assertEquals(0.0, unspaced.secondsAt(0)!!, 0.0)
        assertNull(unspaced.secondsAt(wide.indexOf("合并")))

        val guessed = AloudTrack("one two three.").apply { add(AloudTimings(done = true, durationSeconds = 3.0)) }
        assertEquals(8, guessed.wordAt(2.5)!!.start)
        assertNull(guessed.secondsAt(4))
    }

    @Test
    fun `knows whether the audio already has the chosen speed`() {
        val catalog = aloudCatalog(WireJson.parseToJsonElement("""{"defaultModel":"a","speedAppliedByProvider":true,"models":[{"id":"a"},{"id":"b","speedAppliedByProvider":false}]}"""))
        assertEquals(listOf(true, false, true), listOf("a", "b", "c").map(catalog::appliesSpeed))
        assertEquals("1.1", aloudRequest("a", "", "", 1.1f, "auto", null)["speed"].toString())
    }

    @Test
    fun `names more keys, but an arrow drawn as an emoji stays one`() {
        assertEquals("Press Command Return, Enter, Caps Lock, Page Up or Page Down.", said("Press ⌘↩, ⌤, ⇪, ⇞ or ⇟."))
        assertTrue("Return" !in said("Back ↩\uFE0F now."))
    }

    @Test
    fun `marks the right word after cells, line breaks and links`() {
        for ((markdown, word) in listOf(
            "| 1 | 2 | 12 |\n| - | - | - |" to "12", "Log\\\nin with your Login" to "Login",
            "See https://example.com/docs/setup then run setup" to "setup", "See [the setup](https://example.com/setup) then run setup" to "setup",
        )) {
            val blocks = parseMarkdown(markdown, MdOptions(math = false))
            val speech = aloudSpeech(blocks, true)
            val at = speech.text.lastIndexOf(word)
            val place = speech.placeOf(at, at + word.length)!!
            val shown = blocks[place.block].plainText
            assertEquals(markdown, word, shown.substring(place.start, place.end))
            assertEquals(markdown, shown.lastIndexOf(word), place.start)
        }
    }
}
