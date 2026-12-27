package dev.mako.vita.protocol

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GapsTest {
    /** The message as it is shown and sent, and every gap as "words / question / answers", with a star where the words are proposed. */
    private fun read(raw: String, known: String = ""): Pair<String, List<String>> = readGaps(raw, bracketsIn(known)).let { (text, gaps) ->
        text to gaps.map { gap -> "${text.substring(gap.start, gap.end)}${if (gap.proposes) "*" else ""} / ${gap.question} / ${gap.answers.joinToString(", ")}" }
    }

    private fun reads(raw: String, text: String, vararg gaps: String) = assertEquals(raw, text to gaps.toList(), read(raw))

    /** Nothing is left to the user, and every character stays. */
    private fun plain(raw: String, known: String = "") = assertEquals(raw to emptyList<String>(), read(raw, known))

    @Test
    fun `a proposal stands there as its words, and a question without one as itself`() {
        reads("Go with [CSV | Which format? | JSON], and keep the nested fields.", "Go with CSV, and keep the nested fields.", "CSV* / Which format? / CSV, JSON")
        reads("Send it to [Which customer? | Miller | Novak].", "Send it to Which customer?.", "Which customer? / Which customer? / Miller, Novak")
        reads("The import is broken for [which customer?].", "The import is broken for which customer?.", "which customer? / which customer? / ")
        reads("Go with [CSV].", "Go with CSV.", "CSV* / null / CSV")
        reads("[CSV | Which format?] first, then [the testers | Who gets it? | everybody].", "CSV first, then the testers.", "CSV* / Which format? / CSV", "the testers* / Who gets it? / the testers, everybody")
        plain("Nothing is open here.")
    }

    @Test
    fun `it is read however a model writes it`() {
        reads("Use [CSV | JSON].", "Use CSV.", "CSV* / null / CSV, JSON")
        reads("Use [CSV | JSON | Which format?].", "Use CSV.", "CSV* / Which format? / CSV, JSON")
        reads("Use [ CSV|Which format?|JSON ].", "Use CSV.", "CSV* / Which format? / CSV, JSON")
        reads("Use [Which format? | CSV].", "Use Which format?.", "Which format? / Which format? / CSV")
        reads("Use [A | Which? | B | C | D | E].", "Use A.", "A* / Which? / A, B, C")
        reads("Use [CSV | Which format? | csv | JSON | | …].", "Use CSV.", "CSV* / Which format? / CSV, JSON")
        reads("Use [Which one? | CSV? | JSON?].", "Use Which one?.", "Which one? / Which one? / CSV, JSON")
        reads("Use **[CSV | Which format? | JSON]** here.", "Use **CSV** here.", "CSV* / Which format? / CSV, JSON")
        reads("Use [CSV | Which one (it has to open in Excel)? | JSON](yours to say).", "Use CSV(yours to say).", "CSV* / Which one (it has to open in Excel)? / CSV, JSON")
        reads("Then [ | ] go.", "Then  go.")
    }

    @Test
    fun `other languages and their brackets`() {
        reads("同じ修正を[どの画面？]にも入れてください。", "同じ修正をどの画面？にも入れてください。", "どの画面？ / どの画面？ / ")
        reads("［CSV｜どの形式ですか？｜JSON］で書き出してください。", "CSVで書き出してください。", "CSV* / どの形式ですか？ / CSV, JSON")
        reads("【設定画面 | どの画面ですか | 一覧】を直してください。", "設定画面を直してください。", "設定画面* / どの画面ですか / 設定画面, 一覧")
        reads("用[CSV | 用哪种格式吗 | JSON]。", "用CSV。", "CSV* / 用哪种格式吗 / CSV, JSON")
        reads("استخدم [CSV | أي صيغة؟ | JSON].", "استخدم CSV.", "CSV* / أي صيغة؟ / CSV, JSON")
        reads("Nimm [CSV | Welches Format? | JSON], und zwar für alle Kunden.", "Nimm CSV, und zwar für alle Kunden.", "CSV* / Welches Format? / CSV, JSON")
        plain("【重要】先に保存してください。")
    }

    @Test
    fun `bars and brackets in code part nothing`() {
        reads("Run [`a | b` | Which command? | `c[0]`] once.", "Run `a | b` once.", "`a | b`* / Which command? / `a | b`, `c[0]`")
        reads("Run `[npm test | Which command? | pnpm test]` once.", "Run `npm test` once.", "npm test* / Which command? / npm test, pnpm test")
        reads("Run [a \\| b | Which command? | c].", "Run a | b.", "a | b* / Which command? / a | b, c")
        for (code in listOf("Use items[0] and `[a-z|0-9?]`", "```\nval x = a[1] ?: [b | c]\n```", "`[ -f x | y ]` works", "[!NOTE] careful", "See [^1] and [docs][1]", "a \\[b\\]")) plain(code)
        plain("- [ ] tests\n- [x] build\n- [X] docs")
        plain("See [the docs](https://example.com) and [What is new?](./CHANGELOG.md)")
        plain("[…] and [...] stay")
    }

    @Test
    fun `chips inside and beside a gap stay whole`() {
        val note = formatReference("file", "f1", "note.txt")
        reads("Look at $note and [$note | Which file? | main.kt].", "Look at $note and $note.", "$note* / Which file? / $note, main.kt")
        plain("Look at $note.")
    }

    @Test
    fun `one that breaks off shows nothing of its form`() {
        reads("Use [CSV | Which format? | JS", "Use CSV", "CSV* / Which format? / CSV")
        reads("Use [CSV | Which for", "Use CSV", "CSV* / null / CSV")
        reads("Use [Which format? | CS", "Use Which format?", "Which format? / Which format? / ")
        reads("Use [Which format? | CSV | JSON\nThen run the tests.", "Use Which format?\nThen run the tests.", "Which format? / Which format? / CSV")
        reads("Use [Which cust", "Use Which cust…?", "Which cust…? / Which cust…? / ")
        plain("a [ b\nand more")
    }

    @Test
    fun `brackets that were there before are nobody's question`() {
        plain("Rename the [Beta] label", known = "rename [Beta] pls")
        plain("Keep the [Beta | Stable] switch", known = "the header says [Beta | Stable] now")
        assertEquals("Rename the [Beta] label on which one?" to listOf("which one? / which one? / "), read("Rename the [Beta] label on [which one?]", known = "rename [Beta] pls"))
    }

    @Test
    fun `no form of a gap is ever shown`() {
        val random = Random(7)
        val words = listOf("CSV", "JSON", "the testers", "どの形式", "Rückgabe", "v2.1", "a-b_c")
        repeat(4_000) {
            val parts = List(random.nextInt(1, 6)) { words.random(random) + if (random.nextInt(3) == 0) "?" else "" }
            val (open, close) = listOf("[" to "]", "［" to "］").random(random)
            val raw = "Do it with " + open + parts.joinToString(listOf(" | ", "|", "｜", " |").random(random)) + (if (random.nextInt(5) == 0) "" else close)
            val (text, gaps) = readGaps(raw)
            assertTrue("$raw became $text", text.none { it in "[]［］|｜" })
            for (gap in gaps) {
                assertTrue(raw, text.substring(gap.start, gap.end) == gap.unsaid && gap.answers.size <= 3)
                assertTrue(raw, gap.proposes || !gap.question.isNullOrBlank())
            }
        }
    }

    @Test
    fun `what a model wrote can be written again`() {
        for (raw in listOf("Go with [CSV | Which format? | JSON].", "To [Which customer? | Miller | Novak].", "For [which one?]", "Run [`a | b` | Which command? | c].", "Take [CSV]", "Run [a \\| b | Which? | c]")) {
            val first = readGaps(raw)
            val gap = first.gaps.single()
            val again = readGaps(first.text.replaceRange(gap.start, gap.end, gap.raw(first.text.substring(gap.start, gap.end))))
            assertEquals(first, again)
        }
    }

    @Test
    fun `a row begins with a capital only where that is sure to be right`() {
        for ((words, row) in listOf(
            "flatten them into dotted column names" to "Flatten them into dotted column names", "the testers" to "The testers", "everybody" to "Everybody", "only the list" to "Only the list", "which customer?" to "Which customer?",
            "die Tester" to "Die Tester", "nur die Liste" to "Nur die Liste", "welcher Kunde?" to "Welcher Kunde?", "les testeurs" to "Les testeurs", "только список" to "Только список", "ett test till för listan" to "Ett test till för listan",
        )) assertEquals(row, onItsOwn(words))
        for (same in listOf("CSV", "staging", "npm test", "npm run build for the app", "git push to the server", "main", "main or develop?", "src/list.kt in the app", "`a` for the list", "useMemo in the list", "iOS with the widget", "config.json for all", "flatten()", "-v for all", "postgres", "réglages", "同じ画面", "e-mail to all", "2 of them", ""))
            assertEquals(same, onItsOwn(same))
    }

    @Test
    fun `a question at the end of a sentence has one mark to show`() {
        fun shown(text: String) = text.filterIndexed { at, _ -> !doubled(text, at) }
        assertEquals("Send it to which customer? Then go on.", shown("Send it to which customer?. Then go on."))
        assertEquals("どの画面？次へ", shown("どの画面？。次へ"))
        assertEquals("Send it to which customer?", shown("Send it to which customer?."))
        for (same in listOf("Really?.. yes", "a?.b", "Send it. Then go on.", "to which customer?, please")) assertEquals(same, shown(same))
    }

    // While the user writes

    private val message = readGaps("Go with [CSV | Which format? | JSON] for [which customer? | Miller] now.")
    private fun after(text: String) = message.gaps.follow(message.text, text).map { text.substring(it.start, it.end) }

    @Test
    fun `gaps go along with the words around them`() {
        assertEquals("Go with CSV for which customer? now.", message.text)
        assertEquals(listOf("CSV", "which customer?"), after("Please go with CSV for which customer? now."))
        assertEquals(listOf("CSV", "which customer?"), after("Go with CSV for which customer? now. And quickly."))
        assertEquals(listOf("CSV", "which customer?"), after("Go with CSV and only for which customer? now."))
        assertEquals("a letter typed beside its like is not in it", listOf("CSV", "which customer?"), after("Go withC CSV for which customer? now."))
        assertEquals(listOf("CSV", "which customer?"), after("Go with CSV for which customer?? now."))
        assertEquals(listOf("CSV", "which customer?"), after("Go with CSV, for which customer? now."))
    }

    @Test
    fun `whoever writes in one makes it ordinary words`() {
        for (typed in listOf("Go with CXSV for which customer? now.", "Go with CSVs for which customer? now.", "Go with CV for which customer? now.", "Go with XCSV for which customer? now.", "Go with  for which customer? now."))
            assertEquals(typed, listOf("which customer?"), after(typed))
        assertEquals(emptyList<String>(), after("Something else."))
        assertEquals(emptyList<String>(), after(""))
    }

    @Test
    fun `an explicit replacement keeps the answer even if it starts like the question`() {
        val question = message.gaps.single { it.open }
        val answer = TextEdit(question.start, question.end, "which customer we choose")
        assertNull(wholeGaps(answer, message.gaps))
        assertEquals(answer, wholeGaps(answer.copy(start = question.start + 1), message.gaps))
        val proposed = message.gaps.first { !it.open }
        assertNull(wholeGaps(TextEdit(proposed.start, proposed.end - 1, "X"), message.gaps))
    }

    @Test
    fun `a question is never cut in half`() {
        fun typed(text: String) = wholeGaps(message.text, text, message.gaps)?.let { message.text.replaceRange(it.start, it.end, it.insert) }
        assertEquals("one letter deleted takes all of it", "Go with CSV for  now.", typed("Go with CSV for which customer now."))
        assertEquals("a letter typed into it stands for all of it", "Go with CSV for M now.", typed("Go with CSV for which Mcustomer? now."))
        assertNull("words that are proposed are words", typed("Go with CV for which customer? now."))
        assertNull(typed("Go with CSV for which customer? now. More."))
        assertNull(typed("Go with CSV for which customer?? now."))
        assertFalse(message.gaps.none { it.open })
    }
}
