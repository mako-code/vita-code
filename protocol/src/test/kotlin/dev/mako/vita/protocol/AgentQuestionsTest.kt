package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

/** Answers as agents really write them, and what of them is asked of the user. */
class AgentQuestionsTest {
    private fun asks(answer: String, vararg questions: String) = assertEquals(answer, questions.toList(), AgentQuestions.find(answer.trimIndent()).map { it.text })
    private fun nothing(answer: String) = asks(answer)

    // Asked

    @Test fun `a numbered list under words that announce it`() = asks(
        """
        I looked through the export code. Before I start I have three questions:

        1. **Format**: should the export be CSV or JSON? JSON keeps nested fields, CSV opens in Excel.
        2. Do you want one file per customer, or everything in one?
        3. What about archived orders?

        Once I know, this is about an hour of work.
        """,
        "Format: should the export be CSV or JSON?", "Do you want one file per customer, or everything in one?", "What about archived orders?",
    )

    @Test fun `what an agent says beside a question goes with it`() {
        val found = AgentQuestions.find("Questions:\n\n1. Which database should I use?\n   - Room\n   - SQLDelight\n2. Should I migrate the old data? It is about 40 MB.")
        assertEquals(listOf(AgentQuestion("Which database should I use?", "Room · SQLDelight"), AgentQuestion("Should I migrate the old data?", "It is about 40 MB")), found)
    }

    @Test fun `questions in prose, two in one paragraph`() = asks(
        """
        The crash is fixed and all 212 tests pass. Two things are left for you. Should I also remove the old validator, which nothing uses any more? And do you want this on `main` directly, or as a pull request?
        """,
        "Should I also remove the old validator, which nothing uses any more?", "And do you want this on `main` directly, or as a pull request?",
    )

    @Test fun `questions at the end of separate paragraphs`() = asks(
        """
        Done. The list scrolls without late frames now.

        I left the header alone. Want me to do the same there?

        The benchmark needs a phone. Can you connect the Pixel, or should I skip it?
        """,
        "Want me to do the same there?", "Can you connect the Pixel, or should I skip it?",
    )

    @Test fun `words in angle brackets stay in a question`() = asks(
        "<b>Questions</b>\n\n1. Should I delete <branch-name>?<br>\n2. Should I keep List<String>?",
        "Should I delete <branch-name>?", "Should I keep List<String>?",
    )

    @Test fun `each under a heading of its own`() = asks(
        """
        ## Open questions

        ### 1. Where should the token be stored?
        Keystore is safer. Preferences are simpler.

        ### 2. How long should a session last?
        I'd say 30 days.
        """,
        "Where should the token be stored?", "How long should a session last?",
    )

    @Test fun `bold questions with choices below`() = asks(
        """
        I need two decisions from you.

        **1. Should drafts sync between devices?**
        - A) Yes, through the server
        - B) No, they stay on the phone

        **2. Which screen should open first?**
        - A) Home
        - B) The last thread
        """,
        "Should drafts sync between devices?", "Which screen should open first?",
    )

    @Test fun `a second half that begins with or is part of the first`() = asks(
        "Shall I commit this? Or open a pull request?\n\nShould the version go up as well?",
        "Shall I commit this? Or open a pull request?", "Should the version go up as well?",
    )

    @Test fun `questions a list of findings ends with`() = asks(
        """
        Findings:

        - The cache is never emptied.
        - The timeout is 30 s. Should I raise it to 60?
        - `retry()` has no limit. Do you want one?
        """,
        "Should I raise it to 60?", "Do you want one?",
    )

    @Test fun `german`() {
        asks(
            """
            Der Export läuft jetzt. Zwei Fragen habe ich noch:

            1. Soll ich die alten Dateien löschen oder behalten?
            2. Welches Format möchtest du für das Datum, z.B. 2026-12-23?
            """,
            "Soll ich die alten Dateien löschen oder behalten?", "Welches Format möchtest du für das Datum, z.B. 2026-12-23?",
        )
        asks("Alles grün. Soll ich das gleich committen? Und möchtest du danach noch den Header angehen?", "Soll ich das gleich committen?", "Und möchtest du danach noch den Header angehen?")
    }

    @Test fun `japanese`() {
        asks("修正が完了し、テストもすべて通りました。このままコミットしてもよろしいですか？また、古いバリデーターは削除しましょうか？", "このままコミットしてもよろしいですか？", "また、古いバリデーターは削除しましょうか？")
        asks("確認したい点があります：\n\n1. 保存先はどこにしますか？\n2. 古いデータも移行しますか？", "保存先はどこにしますか？", "古いデータも移行しますか？")
    }

    @Test fun `the other languages of the app`() {
        asks("Listo. ¿Quieres que lo suba a main? ¿Debo borrar también el validador antiguo?", "¿Quieres que lo suba a main?", "¿Debo borrar también el validador antiguo?")
        asks("C'est corrigé. Veux-tu que je crée une pull request ? Dois-je aussi supprimer l'ancien code ?", "Veux-tu que je crée une pull request ?", "Dois-je aussi supprimer l'ancien code ?")
        asks("Готово. Мне закоммитить это сейчас? Хотите, чтобы я удалил старый код?", "Мне закоммитить это сейчас?", "Хотите, чтобы я удалил старый код?")
        asks("Klart. Ska jag committa det här? Vill du ha en pull request?", "Ska jag committa det här?", "Vill du ha en pull request?")
        asks("Gotowe. Mam to zacommitować? Chcesz osobny pull request?", "Mam to zacommitować?", "Chcesz osobny pull request?")
        asks("Pronto. Devo fazer o commit agora? Você prefere um pull request?", "Devo fazer o commit agora?", "Você prefere um pull request?")
        asks("수정했습니다. 지금 커밋할까요? 이전 코드도 삭제할까요?", "지금 커밋할까요?", "이전 코드도 삭제할까요?")
        asks("已经修好了。需要我现在提交吗？旧的代码要不要删除？", "需要我现在提交吗？", "旧的代码要不要删除？")
    }

    // Not asked

    @Test fun `one question is not worth a card`() = nothing("All tests pass. Should I commit this?")

    @Test fun `questions the agent asks itself and answers`() {
        nothing("Why did it crash? Because the password was empty. How did that get past the validator? It only checked the length.")
        nothing("So what does this mean for the app? Nothing changes for users. Is it slower? No, it is about the same.")
        nothing("Should we cache this? No, the list is small. Should we load it earlier? I decided against it.")
        nothing("Warum ist das passiert? Weil der Cache leer war. Soll ich ihn füllen? Ja, das habe ich schon getan.")
    }

    @Test fun `questions inside code, quotes and tables`() {
        nothing("Added the dialog:\n\n```kotlin\nText(\"Do you want to delete this file?\")\n// Should I ask twice?\n```\n\nIt works.")
        nothing("The dialog now says \"Do you want to delete this?\" and then \"Are you sure you want to?\". Both are translated.")
        nothing("Der Dialog fragt jetzt „Möchtest du das löschen?“ und danach „Bist du sicher?“.")
        nothing("ダイアログは「削除しますか？」と「本当によろしいですか？」を表示します。")
        nothing("> Should I use Room?\n> Do you want tests?\n\nThat was your message. Both are done.")
        nothing("| Question | Answer |\n| --- | --- |\n| Should I cache? | yes |\n| Do you need Room? | no |")
        nothing("The condition is `if (user?.name == null)` and `val x = a ?: b`. See https://example.com/a?b=c and https://example.com/?q=should+I.")
    }

    @Test fun `texts that a list shows`() {
        nothing("New strings in all languages:\n\n- Do you want to delete this thread?\n- Are you sure you want to stop the agent?\n- Would you like to try again?")
        nothing("The onboarding now asks:\n\n1. Which computer do you use?\n2. What would you like to call it?")
        nothing("Test cases:\n\n- Can you open the page without a connection?\n- Do you see the list after going back?")
    }

    @Test fun `a list of things that were checked`() = nothing(
        """
        I checked these points:

        - Does the button wrap on a small screen? Yes.
        - Does it work with large text? Yes, up to 200 %.
        - Is the contrast enough? Not in light mode, fixed.
        """,
    )

    @Test fun `questions in a guide it wrote`() = nothing(
        """
        ## Frequently asked questions

        **What is a worktree?**
        A second folder of the same repository.

        **How does it get deleted?**
        By itself, once the branch is merged.
        """,
    )

    @Test fun `questions somebody else asked`() = nothing("The reviewer asked whether you have tests for this. You asked how long it takes? The issue asks why it does that?")

    @Test fun `a report without questions`() {
        nothing("Done. The build passes.")
        nothing("")
        nothing("Really?? It works?!")
    }

    @Test fun `far too many are a text about something else`() = nothing("Questions:\n\n" + (1..12).joinToString("\n") { "$it. Should I do step $it?" })

    @Test fun `the same question twice counts once`() = nothing("Should I commit this?\n\nEverything is ready. Should I commit this?")

    /** Whole answers, each under how many questions it has and what kind it is. */
    @Test fun `answers of many shapes`() {
        val all = javaClass.getResource("/agent-answers.txt")!!.readText().trimEnd().split("\n=====\n")
        assertEquals(34, all.size)
        for (one in all) {
            val (kind, answer) = one.split("\n", limit = 2)
            assertEquals(kind, kind.substringBefore(' ').toInt(), AgentQuestions.find(answer).size)
        }
    }

    @Test fun `a question as a heading with another heading after it`() {
        asks("**Which one do you want?**\n\n**Option A**\n\nFast. Should I start with it?", "Which one do you want?", "Should I start with it?")
        asks("## Should I merge it?\nBoth work. Do you want to wait?\n## Summary\n\nDone.", "Should I merge it?", "Do you want to wait?")
    }

    @Test fun `no order of lines is too much for it`() {
        val lines = listOf("", "## Which one?", "**Which one?**", "## Summary", "**Option A**", "- One?", "- Two", "  - under it", "   more of it", "Words. Or not?", "Words:", "> said", "```", "1.", "**?**")
        // Every order there is, some of them on each core.
        lines.parallelStream().forEach { a ->
            for (b in lines) for (c in lines) for (d in lines) {
                val answer = listOf(a, b, c, d, "", "Is it? Or not?").joinToString("\n")
                runCatching { AgentQuestions.find(answer) }.onFailure { throw AssertionError(answer, it) }
            }
        }
    }

    // The message

    @Test fun `the answers become one numbered message`() {
        val questions = listOf(AgentQuestion("CSV or JSON?"), AgentQuestion("One file per customer?"), AgentQuestion("What about archived orders?"))
        assertEquals("1. CSV or JSON?\n   CSV\n\n3. What about archived orders?\n   Leave them out.\n   They are too old.", AgentQuestions.message(questions, listOf("CSV ", " ", "Leave them out.\nThey are too old.")))
        assertEquals("", AgentQuestions.message(questions, listOf("", "", "")))
        val long = AgentQuestion("word ".repeat(60) + "or not?")
        assertEquals(true, AgentQuestions.message(listOf(long), listOf("Yes")).lines().first().let { it.length < 150 && it.startsWith("1. …") && it.endsWith("or not?") })
    }
}
