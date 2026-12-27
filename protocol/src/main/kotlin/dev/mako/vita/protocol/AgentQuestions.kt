package dev.mako.vita.protocol

/** One thing an agent wants to know. [about] is what it said beside it, such as the choices. */
data class AgentQuestion(val text: String, val about: String? = null)

/**
 * Finds what an agent's answer asks its user, without asking a model. Something that is no question to them is worse
 * than a question that is missed: that one still stands in the conversation. So a sentence counts only when it speaks
 * to the user or stands under words that announce questions, and when nobody answers it right there.
 */
object AgentQuestions {
    /** With fewer there is nothing to put in order, and an answer that seems to have more is a text about something else. */
    private const val Least = 2
    private const val Most = 9

    fun find(answer: String): List<AgentQuestion> {
        if (answer.count { it == '?' || it == '？' } < Least) return emptyList()
        val found = LinkedHashMap<String, AgentQuestion>()
        var announced = false
        val all = blocks(answer)
        for (block in all) when (block) {
            is Block.Heading -> announced = announces(block.text)
            is Block.Prose -> {
                if (!block.leads) read(block.text, announced, emptyList()).forEach { found.putIfAbsent(it.text.lowercase(), it) }
                // What a line with a colon begins ends with the list behind it.
                else announced = announces(block.text) || announced && !quotes.containsMatchIn(block.text)
            }
            is Block.Items -> {
                val lead = block.lead.orEmpty()
                if (!shown.containsMatchIn(lead)) (announced || announces(lead) || block === all.last() && onlyAsks(block.items)).let { waits -> block.items.forEach { item -> read(item.text, waits, item.below).forEach { found.putIfAbsent(it.text.lowercase(), it) } } }
            }
        }
        return found.values.toList().takeIf { it.size in Least..Most }.orEmpty()
    }

    /** An answer that ends with nothing but questions waits for all of them, once one of them clearly is for the user. */
    private fun onlyAsks(items: List<Item>): Boolean = items.size in Least..Most &&
        items.all { item -> own(item.text).trimEnd(' ', ')', '*', '_').let { it.isNotEmpty() && (it.last() == '?' || it.last() == '？') } } &&
        items.any { read(it.text, false, it.below).isNotEmpty() }

    /** The user's [answers] to [questions] as one message, numbered as they were asked. Those left open are left out. */
    fun message(questions: List<AgentQuestion>, answers: List<String>): String = questions.zip(answers).mapIndexedNotNull { index, (question, answer) ->
        answer.trim().ifEmpty { null }?.let { "${index + 1}. ${short(question.text)}\n" + it.lines().joinToString("\n") { line -> if (line.isBlank()) "" else "   $line" } }
    }.joinToString("\n\n")

    private fun short(text: String): String = if (text.length <= 140) text else "…" + text.takeLast(139).substringAfter(' ')

    // The answer in parts

    private class Item(val text: String, val below: List<String>)

    private sealed interface Block {
        class Heading(val text: String) : Block

        /** [leads] is one that ends with a colon and so belongs to what follows. */
        class Prose(val text: String, val leads: Boolean) : Block
        class Items(val lead: String?, val items: List<Item>) : Block
    }

    private val fence = Regex("^\\s*(```|~~~)")
    private val heading = Regex("^\\s{0,3}#{1,6}\\s+(.*)$")
    private val mark = Regex("^(\\s*)(?:[-*+•]|\\(?\\d{1,2}[.)]|\\(?[a-zA-Z][.)]|Q\\d{1,2}[.:)])\\s+(?:\\[[ xX]]\\s+)?(.*)$")
    private val bold = Regex("^\\s*(?:\\*\\*|__)([^*_]+)(?:\\*\\*|__):?\\s*$")
    private val html = Regex("<!--.*?-->|</?[a-zA-Z][^>\\n]*>", RegexOption.DOT_MATCHES_ALL)

    private fun blocks(answer: String): List<Block> {
        val blocks = ArrayList<Block>()
        val prose = ArrayList<String>()
        val items = ArrayList<Pair<String, ArrayList<String>>>()
        var lead: String? = null
        var margin = 0

        fun endProse() {
            val text = plain(prose.joinToString(" "))
            prose.clear()
            if (text.isEmpty()) return
            val leads = text.endsWith(':') || text.endsWith('：')
            blocks += Block.Prose(text, leads)
            lead = text.takeIf { leads }
        }

        fun endItems() {
            if (items.isEmpty()) return
            blocks += Block.Items(lead, items.map { (text, below) -> Item(plain(text), below.map(::plain).filter { it.isNotEmpty() }) })
            items.clear()
            lead = null
            margin = 0
        }

        var fenced: String? = null
        for (line in withoutTags(answer.replace("\r", ""), html).split('\n')) {
            val sign = fence.find(line)?.groupValues?.get(1)
            if (fenced != null) {
                if (sign == fenced) fenced = null
                continue
            }
            if (sign != null) {
                fenced = sign
                endProse()
                continue
            }
            val start = line.trimStart()
            // Somebody else's words, and tables, which show things and ask nothing.
            if (start.startsWith('>') || start.startsWith('|')) {
                endProse()
                continue
            }
            if (start.isEmpty()) {
                endProse()
                if (margin < 0 && items.last().let { (text, below) -> below.isNotEmpty() || !text.trimEnd(' ', '*', '_').last().let { it == '?' || it == '？' } }) margin = 0
                continue
            }
            val title = heading.find(line)?.groupValues?.get(1) ?: bold.find(line)?.groupValues?.get(1)
            if (title != null) {
                endProse()
                endItems()
                // A question can have the heading to itself, with its choices below.
                val asked = mark.find(title)?.groupValues?.get(2) ?: title
                if (asks.containsMatchIn(asked)) {
                    items += asked to ArrayList()
                    // All that follows belongs to it, however far to the left it stands.
                    margin = -1
                } else blocks += Block.Heading(plain(title))
                continue
            }
            val item = mark.find(line)
            if (item != null) {
                endProse()
                val (space, text) = item.destructured
                if (items.isNotEmpty() && space.length > margin) items.last().second += text
                else {
                    if (items.isEmpty()) margin = space.length
                    items += text to ArrayList()
                }
                continue
            }
            // Indented words go on with the item above them.
            if (items.isNotEmpty() && prose.isEmpty() && line.length - start.length > margin) {
                val (text, below) = items.last()
                if (below.isEmpty()) items[items.lastIndex] = "$text $start" to below else below[below.lastIndex] += " $start"
                continue
            }
            endItems()
            prose += start
        }
        endProse()
        endItems()
        return blocks
    }

    // Quoted words and code are somebody else's, or shown. A question in them is not asked.
    private val code = Regex("`+[^`\\n]*`+")
    private val quotes = Regex("\"[^\"\\n]*\"|“[^”\\n]*”|„[^“”\\n]*[“”]|«[^»\\n]*»|「[^」\\n]*」|『[^』\\n]*』|(?<![\\p{L}\\p{N}])'[^'\\n]{2,}'(?![\\p{L}\\p{N}])|‘[^’\\n]*’(?![\\p{L}])")
    private val link = Regex("!?\\[([^\\]\\n]*)]\\([^)\\n]*\\)")
    private val emphasis = Regex("\\*\\*|__|(?<![\\p{L}\\p{N}*])\\*(?=\\S)|(?<=\\S)\\*(?![\\p{L}\\p{N}*])|~~")

    private fun plain(text: String) = text.replace(link, "$1").replace(emphasis, "").replace(Regex("\\s+"), " ").trim()

    /** [text] with what is not said by the agent itself blanked out, letter for letter, so that places stay the same. */
    private fun own(text: String): String {
        fun blank(match: MatchResult) = "·".repeat(match.value.length)
        return text.replace(code, ::blank).replace(quotes, ::blank)
    }

    // Sentences

    private val asks = Regex("[?？]")

    /** The end of a question. A question mark inside a word belongs to an address or a piece of code. */
    private val end = Regex("？+|\\?+(?=[)\\]*_\"”’»]*(?:\\s|$|[\\u3000-\\u30ff\\u4e00-\\u9fff]))")
    private val stop = Regex("(?<!\\b(?:e\\.g|i\\.e|z\\.B|d\\.h|p\\.ex|vs|etc|bzw|ca|Nr|No|approx))[.!](?=\\s)|[。！？?](?=\\s|[\\u3000-\\u30ff\\u4e00-\\u9fff])|\\s[–—]\\s(?=\\p{Lu})")

    private fun read(text: String, announced: Boolean, below: List<String>): List<AgentQuestion> {
        val bare = own(text)
        val ends = end.findAll(bare).map { it.range.last + 1 }.toList()
        if (ends.isEmpty()) return emptyList()
        val found = ArrayList<AgentQuestion>()
        var from = 0
        ends.forEachIndexed { index, until ->
            val begin = stop.findAll(bare.substring(from, until - 1)).lastOrNull()?.let { from + it.range.last + 1 } ?: from
            val sentence = text.substring(begin, until).trim().trimStart('-', '–', '—', '·', ',', ';').trim()
            val said = bare.substring(begin, until).trim()
            val after = bare.substring(until, ends.getOrNull(index + 1) ?: bare.length).trim(' ', ')', ']', '*', '_', '"', '”')
            val toUser = speaks.containsMatchIn(said) && !told.containsMatchIn(said)
            val asked = toUser || announced && !told.containsMatchIn(said)
            val before = found.lastOrNull()
            // "Shall I commit? Or open a pull request?" is one choice.
            if (before != null && begin == from && or.containsMatchIn(said)) found[found.lastIndex] = before.copy(text = before.text + " " + sentence)
            else if (asked && sentence.length > 5 && !answers.containsMatchIn(after)) found += AgentQuestion(sentence)
            from = until
        }
        val rest = text.substring(ends.last()).trim(' ', ')', '*', '_', '.', '-', '–', '—').ifEmpty { null }
        val about = (listOfNotNull(rest) + below.takeIf { all -> all.size <= 6 && all.none(asks::containsMatchIn) }.orEmpty()).joinToString(" · ").ifEmpty { null }
        if (about != null && found.isNotEmpty()) found[found.lastIndex] = found.last().copy(about = if (about.length > 220) about.take(219).trimEnd() + "…" else about)
        return found
    }

    private fun any(vararg words: String) = Regex(words.joinToString("|"), RegexOption.IGNORE_CASE)

    /** A question behind which its own answer stands. */
    private val answers = Regex(
        "^[(→:\\-–—\\s]*(?:(?:yes|no|nope|yep|because|since|it (?:was|did|turned)|that(?:'s| is| was) (?:because|why)|turns out|answer|fixed|done|checked|not (?:any|really)|I (?:decided|went|chose|kept|used|checked|found|did|already)|" +
            "ja|nein|weil|denn|doch|antwort|ich habe|es (?:ist|war|liegt|lag)|sí|si,|porque|oui|non|parce que|car |tak|nie|bo |sim|não|да|нет|потому|nej|för att|eftersom)(?![\\p{L}])|はい|いいえ|なぜなら|それは|네[,. ]|아니|왜냐|是的|不[，,。]|因为|✓|✅|✔|❌)",
        RegexOption.IGNORE_CASE,
    )

    private val or = any("^(?:or|oder|o|u|ou|albo|lub|czy|или|eller)(?![\\p{L}])", "^(?:それとも|または|あるいは|아니면|还是|或者)")

    /** Words with which an agent asks what the user wants, knows or allows. */
    private val speaks = any(
        // English
        "\\bshould\\b", "\\b(?:shall|can|may|could|must) (?:I|we)\\b", "\\b(?:do|did|would|could|can|will|are|were|have|had|don't|wouldn't) you\\b", "\\bis (?:that|this|it) (?:ok|okay|fine|right|correct|acceptable|intended|intentional|what you)\\b",
        "\\b(?:want|like|prefer|need|expect) me to\\b", "\\b(?:ok|okay|fine|happy|good) (?:to|with|if|for you)\\b", "\\byour? (?:preference|call|choice|opinion|take)\\b", "\\bwould (?:that|this|it) (?:work|be (?:ok|okay|fine))\\b",
        "\\b(?:what|which|how|where|when|who)\\b[^?]*\\b(?:you|your|should|shall)\\b", "^(?:any|other) (?:preference|objection|constraint)s?\\b",
        // German
        "\\b(?:soll|sollen|sollte|sollten)\\b", "\\b(?:darf|dürfen|kann|können|muss|müssen) (?:ich|wir|es|das|die|der)\\b",
        "\\b(?:möchtest|willst|magst|hast|kannst|bist|brauchst|bevorzugst|meinst|siehst|hättest|würdest|soll|sollen) (?:du|ich)\\b", "\\b(?:möchten|wollen|haben|können|brauchen|bevorzugen|meinen|sind|hätten|würden) Sie\\b",
        "\\b(?:ist|wäre|passt|geht) (?:das|es|dir|euch|Ihnen)\\b[^?]*\\b(?:ok|okay|so|recht|richtig|gewollt|in Ordnung|für (?:dich|euch|Sie))\\b", "\\b(?:was|welche[nmrs]?|wie|wo|wann|wer)\\b[^?]*\\b(?:du|dir|dich|soll|sollen|sollte|sollten|willst|möchtest|Ihnen)\\b",
        // Spanish, Portuguese, French
        "(?:^|[\\s¿])(?:quieres|quiere|prefieres|prefiere|debo|debería|puedo|podemos|necesitas|te parece|le parece|tienes|deseas|hago)(?![\\p{L}])",
        "(?:^|\\s)(?:você|vocês|devo|devemos|posso|podemos|prefere|quer que|deseja|tudo bem|gostaria)(?![\\p{L}])",
        "(?:^|\\s)(?:dois-je|puis-je|devons-nous|peut-on|veux-tu|voulez-vous|préfères-tu|préférez-vous|souhaites-tu|souhaitez-vous|as-tu|avez-vous|tu veux|vous voulez|tu préfères|vous préférez|ça te va|cela vous convient|est-ce que (?:je|tu|vous))(?![\\p{L}])",
        // Polish, Russian, Swedish
        "(?:^|\\s)(?:mam|czy mogę|chcesz|wolisz|mogę|powinienem|powinniśmy|masz|pasuje ci|zgadzasz się)(?![\\p{L}])", "(?:^|\\s)(?:мне|хочешь|хотите|нужно ли|можно|могу|вам|вы|ты|тебе|предпочитаете|предпочитаешь|устраивает|стоит ли)(?![\\p{L}])",
        "(?:^|\\s)(?:ska jag|ska vi|vill du|får jag|kan jag|har du|föredrar du|bör jag|bör vi|är det ok|passar det)(?![\\p{L}])",
        // Japanese, Korean, Chinese
        "(?:ますか|ましょうか|ませんか|でしょうか|ですか|よろしい(?:です|でしょう)か|いいですか|どちら(?:が|に|を)[^？?]*か)[?？]", "(?:할까요|될까요|드릴까요|하시겠|원하시|괜찮|좋을까요|인가요|있나요|하나요|나요)[^?？]*[?？]",
        "(?:要不要|是否|需要我|您|你|我(?:应该|该|可以|要|先)|可以吗|好吗|行吗|哪(?:个|种|一))",
    )

    /** What somebody else asks, or what was asked before: it reports a question and does not put it. */
    private val told = any(
        "\\b(?:asks?|asked|asking|wonder(?:s|ed|ing)?|question was|the question (?:is|was)|you (?:asked|wanted to know|wondered))\\b", "\\b(?:fragt|fragte|gefragt|die Frage (?:ist|war)|du wolltest wissen)\\b", "と(?:聞|尋|質問)",
        "\\b(?:maintainers?|reviewers?|customers?|clients?|users?|issue|ticket|teams?|they|he|she)\\b[^?:]*:", "\\b(?:why|how) (?:did|does|do|is|was|would) (?:it|this|that|they|the)\\b(?![^?]*\\b(?:you|should)\\b)", "^(?:so,? )?what (?:does|did) (?:that|this|it) mean for\\b", "\\b(?:who|why) (?:would|could) you\\b", "\\bhow (?:can|could) (?:you|we) tell\\b",
    )

    /** Words over questions that wait for the user. */
    private val open = any(
        "\\bquestions?\\b", "\\b(?:open|remaining) (?:points|decisions|items)\\b", "\\b(?:need|want) (?:to know|your|you to|from you)\\b", "\\bdecisions? (?:for you|needed|to make)\\b", "\\b(?:please )?(?:confirm|clarify|decide)\\b", "\\blet me know\\b", "\\btell me\\b", "\\bneeds? your (?:input|call|decision)\\b",
        "\\b(?:R(?:ü|ue)ckfragen?|Fragen?|Entscheidungen|kl(?:ä|ae)ren|offene Punkte|brauche ich|sag mir)\\b", "\\b(?:preguntas?|dudas|decisiones|perguntas?|dúvidas|decisões|questions?|pytani[ae]|pytań|frågor)\\b", "\\b(?:necesito (?:saber|que)|preciso saber|besoin (?:de savoir|que)|muszę wiedzieć|behöver veta|(?:muss|müsste|brauche) ich)\\b", "вопрос|нужно (?:знать|понять)", "質問|確認(?:したい|させて|事項)|教えて", "질문|확인(?:이 필요|하고 싶)", "问题要|几个问题|需要(?:你|您)|请(?:确认|告诉)",
    )

    /** Questions that are done with, or that are only talked about. */
    private val settled = any(
        "\\b(?:answered|resolved|settled|closed|checked|asked (?:myself|and)|frequently|faq|I (?:looked at|checked|answered)|it answers|guide|screen|page|form|survey|interview)\\b", "\\b(?:beantwortet|geklärt|erledigt|geprüft|häufig)", "回答済み|解決済み|よくある",
    )

    private fun announces(text: String) = open.containsMatchIn(own(text)) && !settled.containsMatchIn(text)

    /** What a list shows that is copy, a test or an example, and no question of the agent's own. */
    private val shown = any(
        "\\b(?:strings?|texts?|copy|wording|labels?|titles?|buttons?|dialogs?|dialogues?|prompts?|sentences?|examples?|e\\.g\\.|such as|like these|test(?:s| cases)?|asks|says|shows|displays|covers?|includes?|interview|(?:could|can|might) (?:use|ask)|summary|minutes|meeting|call|transcript|checked|checks|checklist|verified|reads?|faq|placeholders?|messages?|users? (?:ask|see|get)s?)\\b[^:：]*[:：]\\s*$",
        "\\b(?:Zusammenfassung|Protokoll|Gespräch|Texte?|Dialoge?|Beispiele?|Sätze|Meldungen|Beschriftungen|Tests?|geprüft|Checkliste)\\b[^:：]*[:：]\\s*$", "(?:文言|例|テキスト|メッセージ|テスト|チェック)[^:：]*[:：]\\s*$",
    )
}
