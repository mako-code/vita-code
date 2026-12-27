package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposerTest {
    private fun tokens(text: String) = composerTokens(text, mapOf("review" to "Review"), mapOf("model:codex/gpt-6.1" to "GPT 6.1"))

    @Test
    fun `file links match the other clients`() {
        assertEquals("[My File (draft).md](docs/My%20File%20%28draft%29.md)", fileLink("docs/My File (draft).md"))
        assertEquals("[index.ts](C:%5Crepo%5Csrc%5Cindex.ts)", fileLink("C:\\repo\\src\\index.ts"))
        assertEquals("[\\_\\_init\\_\\_.py](pkg/__init__.py)", fileLink("pkg/__init__.py"))
        assertEquals("[src](./src)", fileLink("src"))
        assertEquals("[page.tsx](app/%5Bid%5D/page.tsx)", fileLink("app/[id]/page.tsx"))
    }

    @Test
    fun `every written file link reads back as its path`() {
        for (path in listOf("docs/My File (draft).md", "pkg/__init__.py", "src", "app/[id]/page.tsx", "a#b?.ts", "線性代數/考試.pdf", "100%.txt", "/Users/me/a b.md", "~/notes.md")) {
            val token = tokens("see ${fileLink(path)} please").single()
            assertEquals(path, token.value)
            assertEquals(ComposerToken.Kind.File, token.kind)
        }
    }

    @Test
    fun `chips need their boundary and known names`() {
        assertEquals(emptyList<ComposerToken>(), tokens("\$HOME and \$review"))
        assertEquals("review", tokens("\$review now").single().value)
        assertEquals("review", tokens("**\$review**, thanks").single().value)
        assertEquals(emptyList<ComposerToken>(), tokens("costs \$20k now"))
        assertEquals("GPT 6.1", tokens("ask model:codex/gpt-6.1 about it").single().label)
        assertEquals(emptyList<ComposerToken>(), tokens("ask model:codex/gpt-6.1"))
        val path = tokens("look at @./src/a.ts, then go").single()
        assertEquals(listOf(ComposerToken.Kind.File, "./src/a.ts", "@./src/a.ts", "a.ts"), listOf(path.kind, path.value, path.source, path.label))
        assertEquals("src/a.ts", tokens("look at @\"src/a.ts\" then go").single().value)
        assertEquals("a bare scope and name may be a package", emptyList<ComposerToken>(), tokens("look at @src/a.ts, then go"))
        assertEquals(emptyList<ComposerToken>(), tokens("https [site](https://a.b/site) x"))
    }

    @Test
    fun `references round trip and stay out of closed fences`() {
        val record = threadRecord("env", "thread 1", "Fix [the] login")
        val reference = record.reference()
        assertEquals("[Fix the login](t3-context://v1/thread/thread_thread-1-92615ea18ffb48aa)", reference)
        assertEquals(1, contextReferences("a $reference b").size)
        assertEquals(0, contextReferences("```\n$reference\n```").size)
        assertEquals(1, contextReferences("```\n$reference").size)
        assertEquals(listOf(record), referencedRecords("a $reference", listOf(record, environmentRecord("e", "Mac"))))
        val image = attachmentRecord(true, "abc", "p.png", "image/png", 3)
        assertEquals(AttachmentOnlyPrompt, wireText(" ${image.reference()} "))
        assertEquals("hi ${image.reference()}", wireText("hi ${image.reference()}"))
    }

    @Test
    fun `quotes survive the address`() {
        val quote = quoteOf("env-1", "t:1", "m(1)", "One  two\nthree & four", 5, 14)!!
        assertEquals("two\nthree", quote.text)
        assertEquals(quote.copy(comment = "why?"), parseQuote(formatQuote(quote.copy(comment = "why?"))))
        assertEquals(ComposerToken.Kind.Quote, tokens("${formatQuote(quote)} ").single().kind)
    }

    @Test
    fun `triggers open only where a name can start`() {
        fun kind(text: String) = composerTrigger(text, text.length)?.kind
        assertEquals(ComposerTrigger.Kind.Command, kind("/mod"))
        assertNull(kind("/src/a"))
        assertNull(kind("\$5"))
        assertNull(kind("\$10k"))
        assertNull(kind("\$20/month"))
        assertEquals(ComposerTrigger.Kind.Skill, kind("use \$rev"))
        assertEquals(ComposerTrigger.Kind.Skill, kind("請用，\$rev"))
        assertEquals(ComposerTrigger.Kind.SkillText, kind(":"))
        assertNull(kind("a:b"))
        assertNull(kind("@a.ts:12"))
        assertEquals("src", composerTrigger("請看，@src", 7)?.query)
        assertEquals("12", composerTrigger("fix (#12", 8)?.query)
        assertNull(kind("me@site"))
        assertNull(kind("`@src"))
            .let { }
    }

    @Test
    fun `a space can extend a live name but cannot reopen a reference in prose`() {
        val before = "See (@Design)"
        val active = composerTrigger(before, before.lastIndex)!!
        val text = "See (@Design Notes.md)"
        val name = editingTrigger(text, text.lastIndex, before, active)!!
        assertEquals(ComposerTrigger(ComposerTrigger.Kind.Path, "Design Notes.md", 5, text.lastIndex), name)
        assertTrue(name.stillAt(text, text.lastIndex))
        assertFalse(name.stillAt(text.replace("Notes", "Tasks"), text.lastIndex))
        assertFalse(name.stillAt(text, text.lastIndex - 1))
        assertNull(editingTrigger(text, text.lastIndex, null, null))
        assertNull(editingTrigger(text, text.lastIndex - 1, text, name))
        assertNull(editingTrigger("Fix (@Design Notes)", 18, before, active))
        assertEquals("Design Note", editingTrigger("See (@Design Note)", 17, text, name)?.query)
        for (end in listOf(" ", "Design Notes.md:45", "Design Notes)", "Design Notes\t", "Design Notes\n", "Design Notes\uFFFC", "Design " + "x".repeat(513))) {
            val next = "See (@$end)"
            assertNull(end, editingTrigger(next, next.lastIndex, before, active))
        }
        assertEquals(ComposerTrigger.Kind.Command, editingTrigger("@Design /plan", 13, "@Design", composerTrigger("@Design", 7))!!.kind)
        assertNull(composerTrigger("x".repeat(50_000), 50_000))
    }

    @Test
    fun `an unclosed fence is code while typing`() {
        assertNull(composerTrigger("```\n@src", 8))
        assertNull(composerTrigger("`a @src b`", 7))
        assertNotNull(composerTrigger("`a` @src", 8))
    }

    @Test
    fun `an edit takes whole chips`() {
        val text = "see [a.md](a.md) now"
        val chips = tokens(text)
        assertEquals(TextEdit(4, 16, ""), wholeChips(text, "see [a.md](a.md now", chips))
        assertEquals(TextEdit(4, 16, "x"), wholeChips(text, "see [a.xmd) now", chips))
        assertNull(wholeChips(text, "see [a.md](a.md)  now", chips))
        assertNull(wholeChips(text, "see  now", chips))
    }

    @Test
    fun `the replacement range distinguishes a new chip from a partial edit`() {
        val chips = tokens("read @old now")
        val chip = chips.single()
        assertEquals("@old", "read @old now".substring(chip.start, chip.end))
        assertNull(wholeChips(TextEdit(chip.start, chip.end, "@new"), chips))
        assertNull(wholeChips(TextEdit(chip.end, chip.end, "x"), chips))
        assertEquals(TextEdit(chip.start, chip.end, ""), wholeChips(TextEdit(chip.end - 1, chip.end, ""), chips))
        assertEquals(TextEdit(chip.start, chip.end, "@new"), wholeChips(TextEdit(chip.start + 1, chip.end, "@new"), chips))
        assertEquals(TextEdit(chip.end, chip.end, "@"), wholeChips(TextEdit(chip.start + 1, chip.start + 1, "@"), chips))
    }

    @Test
    fun `what is typed right before a chip stays there`() {
        val skill = "\$review the code"
        val chip = listOf(ComposerToken(ComposerToken.Kind.Skill, 0, 7, "\$review", "Review", "review"))
        assertNull(wholeChips(skill, "\$$skill", chip))
        val file = "see [a.md](a.md) now"
        assertNull(wholeChips(file, "see [[a.md](a.md) now", tokens(file)))
        assertNull(wholeChips(file, "see [x] [a.md](a.md) now", tokens(file)))
        // And it can be taken back.
        val both = "see [[a.md](a.md) now"
        assertNull(wholeChips(both, file, listOf(tokens(file).single().copy(start = 5, end = 17))))
        assertEquals(TextEdit(16, 16, "x"), wholeChips(file, "see [a.xmd](a.md) now", tokens(file)))
    }

    @Test
    fun `side chats and commands`() {
        assertEquals("", sideChatPrompt("/side"))
        assertEquals("why does this fail?\nline two", sideChatPrompt("  /SIDE  why does this fail?\nline two "))
        assertEquals("why?", sideChatPrompt("/btw /BTW why?"))
        assertEquals("/btw returns 404", sideChatPrompt("/side /btw returns 404"))
        assertNull(sideChatPrompt("/sidebar"))
        assertFalse(isSlashCommand("/src/a.ts", 0))
        assertTrue(isSlashCommand("/context all", 0))
    }

    @Test
    fun `follow ups steer only when the agent can take them`() {
        assertNull(dispatchMode(running = false, canSteer = false, starting = false, default = SendMode.Steer, opposite = false))
        assertEquals(SendMode.Queue, dispatchMode(true, canSteer = false, starting = false, default = SendMode.Steer, opposite = true))
        assertEquals(SendMode.Queue, dispatchMode(true, canSteer = true, starting = true, default = SendMode.Steer, opposite = false))
        assertEquals(SendMode.Queue, dispatchMode(true, canSteer = true, starting = false, default = SendMode.Steer, opposite = true))
        assertEquals(SendMode.Steer, dispatchMode(true, canSteer = true, starting = false, default = SendMode.Queue, opposite = true))
    }

    @Test
    fun `answers respect what a question demands`() {
        val single = Question("q", "Q", "?", listOf(Question.Option("Yes"), Question.Option("No", value = "n")))
        assertNull(single.answer(DraftAnswer()))
        assertEquals(JsonPrimitive("n"), single.answer(single.toggle(DraftAnswer(typed = "x"), "n")))
        assertEquals(JsonPrimitive("maybe"), single.answer(single.type(DraftAnswer(listOf("Yes")), " maybe ")))
        val many = single.copy(multiSelect = true)
        assertTrue(many.canSkip)
        assertEquals(JsonArray(emptyList()), many.answer(DraftAnswer()))
        assertNull(many.copy(required = true).answer(DraftAnswer()))
        assertNull(many.copy(required = true, initialAnswer = "Yes").answer(DraftAnswer(typed = " ")))
        assertFalse(many.copy(minSelections = 1).canSkip)
        assertNull(many.copy(minSelections = 1).answer(DraftAnswer()))
        assertNull(many.copy(required = true, minSelections = 2).answer(DraftAnswer(listOf("Yes"), "text")))
        val optional = many.copy(required = false, minSelections = 2)
        assertEquals(JsonArray(emptyList()), answers(listOf(optional), emptyMap())?.get("q"))
        assertNull(answers(listOf(optional), mapOf("q" to DraftAnswer(listOf("Yes")))))
        assertEquals(emptyMap<String, Any>(), answers(listOf(single.copy(required = false)), emptyMap())?.toMap())
        assertNull(answers(listOf(single), emptyMap()))
    }

    @Test
    fun `keys are found and prose is not`() {
        val key = "ghp_" + "aB3dEFgh1JKLmn0pQRstUV5xYz6789abcdXY"
        assertEquals("GITHUB_TOKEN", detectSecret(key)?.name)
        assertEquals(PastedSecret("MY_KEY", key), detectSecret("export MY_KEY=\"$key\""))
        assertNull(detectSecret("NEXT_PUBLIC_KEY=$key"))
        assertNull(detectSecret("ghp_" + "a".repeat(36)))
        assertEquals("before\nafter", detectSecrets("before\n$key\nafter")?.rest)
        assertEquals("A_2", uniqueSecretName("A", setOf("A")))
    }

    @Test
    fun `clipboard fragments round trip through html`() {
        val clip = ComposerClip("env", "thread", listOf(threadRecord("env", "t", "It's \"here\"")))
        assertEquals(clip, decodeClipHtml(clipHtml("a < b", encodeClip(clip)!!)))
        assertNull(decodeClip("{\"version\":2}"))
    }

    @Test
    fun `titles read as words`() {
        assertEquals("Look at a.md and gpt-6.1", titleSeed("Look at ${fileLink("docs/a.md")} and\nmodel:codex/gpt-6.1", emptyList()))
        assertEquals("Attached images", titleSeed("", listOf(Attachment("image", "a", "a", "image/png"), Attachment("image", "b", "b", "image/png"))))
        assertEquals(53, titleSeed("word ".repeat(40).replace(" ", "x"), emptyList()).length)
    }

    @Test
    fun `shortens the home folder`() {
        assertEquals("~/Projects/shop", homePath("/Users/me/Projects/shop"))
        assertEquals("~", homePath("/home/me"))
        assertEquals("~\\shop", homePath("C:\\Users\\me\\shop"))
        assertEquals("/rooted/x", homePath("/rooted/x"))
        assertEquals("/srv/Users/me", homePath("/srv/Users/me"))
    }

    @Test
    fun `leaves out agents that are switched off but keeps signed out ones`() {
        val config = WireJson.parseToJsonElement("""{"providers":[{"instanceId":"a","driver":"codex","enabled":false,"installed":true},{"instanceId":"b","driver":"codex","enabled":true,"installed":false},
            {"instanceId":"c","driver":"codex","enabled":true,"installed":true,"auth":{"status":"unauthenticated"}},{"instanceId":"d","driver":"codex","enabled":true,"installed":true}]}""").obj()
        assertEquals(listOf("c", "d"), ModelCatalog.of(ServerConfig.of(config!!), null, null).providers.filter { !it.off }.map { it.instanceId })
    }

    @Test
    fun `a model whose server has no label for it still has a name`() {
        fun names(models: String) = ModelCatalog.of(ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[{"instanceId":"a","driver":"claudeAgent","enabled":true,"installed":true,"models":[$models]}]}""").obj()!!), null, null).providers.single().models.map { it.name }
        assertEquals(listOf("Claude Mythos 5.2"), names("""{"slug":"claude-mythos-5-2","name":"claude-mythos-5-2"}"""))
        assertEquals("a label is left as it is", listOf("Mythos 5.2"), names("""{"slug":"claude-mythos-5-2","name":"Mythos 5.2"}"""))
        assertEquals("nobody knows how to say this one", listOf("my-own-model"), names("""{"slug":"my-own-model","name":"my-own-model","isCustom":true}"""))
    }

    @Test
    fun `names inside a formula are not chips`() {
        val skills = mapOf("review" to "Review", "x" to "X")
        fun names(text: String) = composerTokens(text, skills, emptyMap()).map { it.label }
        assertEquals(listOf("Review"), names("Take \$x\$ and \$review now"))
        assertEquals(emptyList<String>(), names("\$\$ \$x + 1 \$\$ "))
        assertEquals(emptyList<String>(), names("""\\( ${'$'}x + 1 \\) """))
        assertEquals("two skills are not a formula", listOf("Review", "X"), names("Use \$review and \$x "))
    }

    @Test
    fun `speech languages match by what is spoken`() {
        val offered = listOf("en-GB", "en-US", "de-DE", "cmn-Hans-CN", "cmn-Hant-TW")
        assertEquals("en-US", matchSpeechLanguage("en-US", offered))
        assertEquals("de-DE", matchSpeechLanguage("de-AT", offered))
        assertEquals("cmn-Hans-CN", matchSpeechLanguage("zh-Hans-CN", offered))
        assertEquals("cmn-Hant-TW", matchSpeechLanguage("zh-TW", offered))
        assertNull(matchSpeechLanguage("tr-TR", offered))
    }

    @Test
    fun `spoken parts join across pauses`() {
        val heard = SpokenText()
        heard.hearing("fix the")
        heard.hearing("fix the login")
        assertEquals("fix the login", heard.text)
        heard.finish("Fix the login.")
        heard.hearing("then test")
        assertEquals("Fix the login. then test", heard.text)
        heard.finish("")
        assertEquals("a pause without a result keeps the words", "Fix the login. then test", heard.text)
        assertEquals("修复登录然后测试", SpokenText().apply { finish("修复登录"); finish("然后测试") }.text)
    }

    @Test
    fun `a default model steps aside at its limit`() {
        val config = WireJson.parseToJsonElement("""{"providers":[
            {"instanceId":"a","driver":"codex","enabled":true,"installed":true,"usageLimits":{"windows":[{"id":"w","usedPercent":100,"resetsAt":"2030-01-01T00:00:00Z"}]}},
            {"instanceId":"b","driver":"codex","enabled":true,"installed":true,"usageLimits":{"windows":[{"id":"w","usedPercent":100,"modelIds":["big"]}]}}]}""").obj()
        val catalog = ModelCatalog.of(ServerConfig.of(config!!), null, null)
        assertEquals("small", catalog.standIn(ModelSelection("a", "m"), ModelSelection("b", "small"), 0)?.model)
        assertNull("the other one is used up too", catalog.standIn(ModelSelection("a", "m"), ModelSelection("b", "big"), 0))
        assertNull("nothing is used up", catalog.standIn(ModelSelection("b", "small"), ModelSelection("a", "m"), 0))
        assertNull("it reset meanwhile", catalog.standIn(ModelSelection("a", "m"), ModelSelection("b", "small"), Long.MAX_VALUE))
    }

    @Test
    fun `saved resets are read one by one or as a number`() {
        fun read(text: String) = resetCredits(WireJson.decodeFromString(LimitReport.serializer(), text))
        val weekly = read("""{"resetCredits":{"availableCount":1,"options":[{"creditId":"c","label":"Weekly","description":"d","availableCount":1}]}}""").single()
        assertEquals(listOf("c", "Weekly", 1), listOf(weekly.id, weekly.kind, weekly.count))
        assertEquals("Weekly · 1 left", weekly.summary)
        val plain = read("""{"resetCredits":{"availableCount":2}}""").single()
        assertEquals(listOf(null, null, 2), listOf(plain.id, plain.kind, plain.count))
        assertEquals("2 saved resets", plain.summary)
        assertEquals(emptyList<Any>(), read("""{"windows":[]}"""))
    }

    @Test
    fun `an answer keeps its words and sends its files apart`() {
        val note = formatReference("file", "f1", "note.txt")
        assertEquals("See note.txt first", answerText("See $note first"))
        assertEquals("", answerText(" $note ${formatReference("image", "f2", "a.png")} "))
        assertEquals("$note ", answerFiles("See $note first"))
        assertEquals("Plain", answerText("Plain"))
    }

    @Test
    fun `a running thread stays with accounts that share its history`() {
        fun account(id: String, driver: String, group: String? = null) =
            """{"instanceId":"$id","driver":"$driver","enabled":true,"installed":true,"models":[{"slug":"m"}]${group?.let { ""","continuation":{"groupKey":"$it"}""" }.orEmpty()}}"""
        val catalog = ModelCatalog.of(ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[${account("a", "codex", "g")},${account("b", "codex", "g")},${account("c", "codex", "x")},${account("d", "claudeAgent")},${account("e", "claudeAgent")}]}""").obj()!!), null, null)
        assertEquals(listOf("a", "b"), catalog.within("a").map { it.instanceId })
        assertEquals(listOf("d", "e"), catalog.within("d").map { it.instanceId })
        assertTrue(catalog.within("gone").isEmpty())
    }

    @Test
    fun `a triage draft links the playbook of its new computer`() {
        val text = "Read [triage-playbook.md](/a/one%29/triage-playbook.md) first. It crashes. See [triage-playbook.md](/a/x)."
        assertTrue(isTriage(text))
        assertEquals("Read [triage-playbook.md](/b/t) first. It crashes. See [triage-playbook.md](/b/t).", moveTriage(text, "Use [triage-playbook.md](/b/t) now"))
        assertEquals("the other computer sent no link", text, moveTriage(text, "Use it"))
        assertEquals("the user took the link out", "It crashes", moveTriage("It crashes", "[triage-playbook.md](/b/t)"))
        assertEquals("a link without its end", "[triage-playbook.md](/a", moveTriage("[triage-playbook.md](/a", "[triage-playbook.md](/b)"))
    }
}
