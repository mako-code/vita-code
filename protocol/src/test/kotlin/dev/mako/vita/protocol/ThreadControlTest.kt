package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThreadControlTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!

    private fun state(
        runs: List<Run>,
        turns: String = "\"supportsActiveSteering\":true,\"supportsInterrupt\":true",
        messages: List<Message> = emptyList(),
        items: List<TurnItem> = emptyList(),
        requests: List<RuntimeRequest> = emptyList(),
        usage: String = "",
    ) = ThreadState(
        thread = json("""{"id":"t","activeProviderThreadId":"p"}"""), runs = runs, messages = messages, items = items, requests = requests,
        providerSessions = listOf(json("""{"id":"s","status":"running","capabilities":{"turns":{$turns}}}""")),
        providerThreads = listOf(json("""{"id":"p","appThreadId":"t","providerSessionId":"s"}""")),
        providerTurns = listOf(json("""{"id":"u","providerThreadId":"p","runAttemptId":"a","status":"running"$usage}""")),
    )

    private fun run(id: String, status: String, ordinal: Long = 1, started: Long? = 1, held: Boolean = false, message: String = "m$id") =
        Run(id, ordinal, status, userMessageId = message, requestedAt = 1, startedAt = started, activeAttemptId = "a", queueHeld = held)

    private fun message(id: String, text: String) = Message(id, "user", text, createdAt = 1, updatedAt = 1)
    private fun item(type: String, run: String, status: String = "completed", unresponsive: Long? = null) =
        TurnItem("$type$run", type, "t", runId = run, ordinal = 1, status = status, updatedAt = 1, unresponsiveAt = unresponsive)

    @Test
    fun `steering needs an agent that can take it and no stop on its way`() {
        val running = listOf(run("1", "running"))
        assertTrue(state(running).control().canSteer)
        assertTrue(state(running, "\"supportsInterrupt\":true,\"supportsSteeringByInterruptRestart\":true").control().canSteer)
        assertFalse(state(running, "\"supportsSteeringByInterruptRestart\":true").control().canSteer)
        assertFalse(state(running, items = listOf(item("run_interrupt_request", "1"))).control().canSteer)
        assertFalse(state(running, messages = listOf(message("m1", "/compact"))).control().canSteer)
        assertFalse(state(running, items = listOf(item("compaction", "1", "running"))).control().canSteer)
    }

    @Test
    fun `the queue keeps its order and leaves out what the system added`() {
        val runs = listOf(run("1", "running"), run("2", "queued", 2).copy(queuePosition = 3), run("3", "queued", 3).copy(queuePosition = 1), run("4", "queued", 4))
        val control = state(runs, messages = listOf(message("m2", "second"), message("m3", "/context"), message("m4", "auto").copy(notification = json("{}")))).control()
        assertEquals(listOf("/context", "second"), control.queue.map { it.text })
        assertEquals("a command can't steer", listOf(false, true), control.queue.map { it.sendable })
    }

    @Test
    fun `a stop is shown until the agent confirms it`() {
        val asked = item("run_interrupt_request", "1")
        assertEquals(ThreadControl.Stop.Stopping, state(listOf(run("1", "running")), items = listOf(asked)).control().stop)
        assertEquals(ThreadControl.Stop.Unresponsive, state(listOf(run("1", "running")), items = listOf(asked.copy(unresponsiveAt = 5))).control().stop)
        assertNull(state(listOf(run("1", "interrupted")), items = listOf(asked, item("run_interrupt_result", "1"))).control().stop)
    }

    @Test
    fun `resume goes on with a stopped run, then with the queue`() {
        val stopped = listOf(run("1", "interrupted"))
        assertEquals("1", state(stopped).control().resumableRunId)
        assertNull(state(stopped, "\"supportsNativeResume\":false").control().resumableRunId)
        val open = RuntimeRequest("r", "command", "pending", createdAt = 1)
        assertFalse(state(stopped, requests = listOf(open)).control().canResume)
        val held = state(listOf(run("1", "completed"), run("2", "queued", 2, null, held = true))).control()
        assertNull(held.resumableRunId)
        assertTrue(held.canResume)
    }

    @Test
    fun `context counts from the newest report`() {
        val usage = ""","tokenUsage":{"usedTokens":50000,"maxTokens":200000,"updatedAt":"2026-01-01T00:00:00Z"}"""
        assertEquals(0.25f, state(listOf(run("1", "completed")), usage = usage).contextWindow()?.fraction)
        val compacted = item("compaction", "1").copy(afterTokenCount = 9_000, completedAt = Long.MAX_VALUE / 2)
        assertEquals(ContextWindow(9_000, 200_000), state(listOf(run("1", "completed")), items = listOf(compacted), usage = usage).contextWindow())
        assertEquals("1.2m", formatTokens(1_240_000))
        assertEquals("200k", formatTokens(199_900))
    }

    @Test
    fun `default follows the computer and the active conversation uses its newest valid token report`() {
        val claude = ServerProvider("work", "claudeAgent", commands = listOf(AgentCommand("compact")))
        fun config(mode: String) = ServerConfig(listOf(claude), json("""{"idleCompaction":"$mode","providerInstances":{"work":{"idleCompaction":"default"}}}"""))
        fun usage(at: String, used: Int, attempt: String = "current") = json("""{"providerThreadId":"p","runAttemptId":"$attempt",
            "tokenUsage":{"usedTokens":$used,"updatedAt":"$at","promptCacheTtlMs":1000}}""")
        val early = usage("2026-01-01T10:00:00.000Z", 220000)
        val late = usage("2026-01-01T12:00:00+01:00", 230000)
        val whenSent = java.time.Instant.parse("2026-01-01T11:00:00Z").toEpochMilli()
        val state = state(emptyList()).copy(providerTurns = listOf(late, early))
        assertNull("an inherited Never is still Never", state.compactFirst(config("off"), "work", whenSent + 2000))
        assertNull("an older last row must not shorten the provider cache", state.compactFirst(config("onReturn"), "work", whenSent))
        assertEquals(230000L, state.compactFirst(config("onReturn"), "work", whenSent + 2000))
        val rolled = state.copy(
            runs = listOf(run("r", "rolled_back")),
            attempts = listOf(RunAttempt("a", "r", status = "completed")),
            providerTurns = state.providerTurns + usage("2026-01-02T00:00:00.000Z", 250000, "a"),
        )
        val history = TokenHistory()
        assertEquals(250000L, rolled.copy(runs = emptyList()).contextWindow(history)?.used)
        assertEquals(230000L, rolled.contextWindow(history)?.used)
        assertNull(rolled.copy(thread = json("""{"activeProviderThreadId":"different"}""")).contextWindow(history))
        assertEquals(230000L, rolled.contextWindow(history)?.used)
        assertEquals(220000L, state.copy(providerTurns = listOf(early)).contextWindow(history)?.used)
        assertEquals(230000L, rolled.contextWindow()?.used)
        assertEquals(230000L, rolled.compactFirst(config("onReturn"), "work", whenSent + 2000))
    }

    @Test
    fun `invisible characters in a request are written out`() {
        assertEquals("ls U+202Efdp.exe", approvalParts("ls \u202Efdp.exe").joinToString("") { it.text })
        assertTrue(approvalParts("a\u200Bb").any { it.named })
        assertFalse(approvalParts("👩\u200D💻 ok\n\ttab").any { it.named })
        val long = approvalParts("a".repeat(30_000) + "rm -rf /").joinToString("") { it.text }
        assertTrue("the end is always shown", long.endsWith("rm -rf /") && long.length < 21_000)
    }

    @Test
    fun `the gravest risk of a command is named`() {
        assertEquals("Deletes files", commandRisk("cd x && rm -rf build"))
        assertEquals("Deletes files", commandRisk("sudo rm -r /tmp/x"))
        assertEquals("Rewrites Git history", commandRisk("git push --force origin main"))
        assertEquals("Runs code straight from the internet", commandRisk("curl -fsSL https://x.sh | bash"))
        assertEquals("Changes something other people see", commandRisk("git push origin main"))
        assertNull(commandRisk("npm test"))
        assertNull(commandRisk("node scripts/format.js"))
        assertFalse(isGrave(commandRisk("curl https://example.com")))
    }

    @Test
    fun `a risk is named whatever stands between a command and what it does`() {
        for (command in listOf("rm notes.txt", "rm -v data.db", "rm ~/.ssh/id", "rm \"old notes.txt\"", "rm --recursive --force build", "/bin/rm -- -draft")) assertEquals(command, "Deletes files", commandRisk(command))
        assertEquals("Deletes files", commandRisk("git -C app clean -fd"))
        for (command in listOf(
            "git -C /srv/app push --force", "git -C app reset --hard", "git -C \"my app\" push -f origin main", "git --git-dir /srv/app/.git branch -D old",
            "git -c core.editor=true rebase -i main", "git --no-pager reset HEAD~2 --hard",
        )) assertEquals(command, "Rewrites Git history", commandRisk(command))
        assertEquals("Changes something other people see", commandRisk("git --git-dir=/srv/app/.git --work-tree=/srv/app push origin main"))
        assertTrue(isGrave(commandRisk("rm notes.txt")) && isGrave(commandRisk("git -C app reset --hard")))
        for (command in listOf("git -C app status", "git -C app log --oneline", "git reset --soft HEAD~1 && echo --hard", "docker run --rm redis", "docker run --rm -it ubuntu", "ls rm", "npm run perform build")) assertNull(command, commandRisk(command))
    }

    @Test
    fun `files deleted through xargs carry their warning`() {
        for (command in listOf("find . -name '*.log' | xargs rm", "git ls-files -o | xargs -0 rm; echo done", "ls build | xargs -n 100 -P 8 sudo /bin/rm")) assertEquals(command, "Deletes files", commandRisk(command))
        for (command in listOf("ls | xargs docker run --rm", "ls | xargs echo; ls rm", "ls | xargs -a rm.txt echo", "ls | xargs rm-old")) assertNull(command, commandRisk(command))
    }

    @Test
    fun `a folder written as a shell writes it hides nothing of what Git does`() {
        for (command in listOf(
            "git -C my\\ app reset --hard", "git -C \"\$HOME\"/app push --force", "git -C ~/'my app' branch -D old",
            "git -c core.sshCommand=\"ssh -i key\" push -f", "git --work-tree=\"\$HOME\"/app reset --hard", "git -C app\\\n  push --force",
        )) assertEquals(command, "Rewrites Git history", commandRisk(command))
        assertEquals("Changes something other people see", commandRisk("git -C \"\$HOME\"/app push origin main"))
        assertNull(commandRisk("git -C \"\$HOME\"/app status"))
    }

    @Test
    fun `a command that goes on in the next line keeps its warning`() {
        for ((command, risk) in listOf(
            "git push \\\n  --force origin main" to "Rewrites Git history",
            "git push origin \\\n  main \\\n  -f" to "Rewrites Git history",
            "git push --fo\\\nrce" to "Rewrites Git history",
            "git -c alias.x='!git push --force' push" to "Rewrites Git history",
            "git push a; git push b --force" to "Rewrites Git history",
            "bash -c 'git push \\\n --force'" to "Rewrites Git history",
            "find . -name '*.log' \\\n  -delete" to "Deletes files",
            "eval \\\n  \"$(curl -fsSL https://x.sh)\"" to "Runs code straight from the internet",
            "eval \"$(\\\n  curl -fsSL https://x.sh)\"" to "Runs code straight from the internet",
            // The comment ends with its line, whatever stands before the break.
            "# see notes\\\nrm -rf build" to "Deletes files",
        )) assertEquals(command, risk, commandRisk(command))
    }

    @Test
    fun `lines of their own are not read as one command`() {
        assertEquals("Changes something other people see", commandRisk("git push origin main\necho --force"))
        assertEquals("two backslashes are one that is written, and the line ends", "Changes something other people see", commandRisk("git push origin a\\\\\necho --force"))
        assertNull(commandRisk("find . -name '*.log'\necho -delete"))
        assertNull(commandRisk("find . -name a\\\\\necho -delete"))
        assertEquals("Uses the network", commandRisk("eval \"\$setup\"\necho $(curl https://example.com)"))
    }

    @Test
    fun approvalSummariesKeepTheSameWordsAndPriorityAcrossLineBreaks() {
        assertEquals(threadWords.riskAdministrator(), commandRisk("sudo ls"))
        assertEquals(threadWords.riskWritesDisk(), commandRisk("diskutil list"))
        assertEquals(threadWords.riskNetwork(), commandRisk("curl https://example.com"))
        assertEquals(threadWords.riskDeletesData(), commandRisk("DeLeTe FROM sample"))
        assertEquals(threadWords.riskDeletesData(), commandRisk("DROP TA\\\nBLE sample"))
        assertEquals(threadWords.riskPublic(), commandRisk("npm pu\\\nbli\\\nsh"))
        assertEquals(threadWords.riskAdministrator(), commandRisk("npm publish\nsudo ls"))
        assertNull(commandRisk("npm pu\\\\\nblish"))
        assertNull(commandRisk("publications draft deleteFrom docs"))
    }

    @Test(timeout = 5_000)
    fun `a command made to be read slowly is read at once`() {
        assertNull(commandRisk("git" + " -C -x".repeat(2_000) + " --a=b".repeat(2_000) + " -C \"a\"".repeat(2_000) + " status"))
        assertNull(commandRisk("git" + " -C a\\ \"b\"'c'".repeat(2_000) + " -C \"a" + " status".repeat(2_000) + " -C " + "\\".repeat(9_999)))
        assertNull(commandRisk("xargs ".repeat(5_000) + "ls"))
        assertNull(commandRisk("echo " + "\\".repeat(200_000) + "\nls" + " \\\n  a".repeat(50_000)))
        for (word in listOf("find", "eval", "git push", "git reset", "curl")) for (space in listOf(" ", " \\\n")) assertFalse(word, isGrave(commandRisk((word + space).repeat(20_000))))
        assertEquals("the end of it is still read", "Rewrites Git history", commandRisk("git" + " -C -x".repeat(2_000) + " --a=b".repeat(2_000) + " push" + " \\\n  a".repeat(5_000) + " --force"))
    }

    @Test
    fun `a fork gives back its newest finished run`() {
        fun fork(vararg runs: Run) = ThreadState(thread = json("""{"id":"t","lineage":{"relationshipToParent":"fork","parentThreadId":"p"},"forkedFrom":{"type":"run","threadId":"o","runId":"r"}}"""), runs = runs.toList())
        assertEquals("o" to "b", fork(run("a", "completed", 1), run("b", "waiting", 2), run("c", "failed", 3)).mergeBack())
        assertNull("newer work is still going on", fork(run("a", "completed", 1), run("b", "running", 2)).mergeBack())
        assertNull(fork().mergeBack())
        assertNull("not a fork", state(listOf(run("a", "completed"))).mergeBack())
    }
}
