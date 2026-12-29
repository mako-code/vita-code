package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a conversation shows while the agent works, and what newer computers say about it. */
class ConversationTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text) as JsonObject
    private val at = "2026-12-23T10:00:00Z"

    private fun item(id: String, ordinal: Int, type: String, more: String = "", status: String = "completed", run: String = "r1"): TurnItem =
        WireJson.decodeFromJsonElement(TurnItem.serializer(), json("""{"id":"$id","type":"$type","threadId":"t","runId":"$run","ordinal":$ordinal,"status":"$status","startedAt":"$at","updatedAt":"$at"${if (more.isEmpty()) "" else ",$more"}}"""))

    private fun said(id: String, ordinal: Int, text: String, run: String = "r1", more: String = "") = item(id, ordinal, "assistant_message", """"messageId":"m-$id","text":"$text"$more""", run = run)
    private fun asked(id: String, ordinal: Int, run: String = "r1") = item(id, ordinal, "user_message", """"messageId":"m-$id","text":"Go on","inputIntent":"turn_start","createdBy":"user"""", run = run)
    private fun command(id: String, ordinal: Int, words: String, status: String = "running", run: String = "r1") = item(id, ordinal, "command_execution", """"input":"$words"""", status, run)
    private fun read(id: String, ordinal: Int, status: String = "running") = item(id, ordinal, "dynamic_tool", """"toolName":"Read","input":{"file_path":"/repo/$id.png"},"viewedImagePath":"/repo/$id.png"""", status)

    private fun state(vararg items: TurnItem) = ThreadState(sequence = 1, thread = json("""{"id":"t"}"""), items = items.toList(), rows = items.mapIndexed { index, one -> TimelineRow(index.toLong(), "local", "t", one.id, one) })

    private fun shown(state: ThreadState, run: String = "r1", status: String = "running", display: FeedDisplay = FeedDisplay(), cache: FeedCache = FeedCache()): List<FeedEntry> {
        val going = status == "running"
        return presentThreadFeed(buildThreadFeed(state, cache), FeedRun(run, status, 1_000, 2_000L.takeIf { !going }), 1_000L.takeIf { going }, false, display, cache)
    }

    @Test
    fun `a summary in progress already tells what the agent is doing`() {
        val prompt = asked("u", 1)
        val summary = item("s", 2, "compaction").copy(beforeTokenCount = 900, afterTokenCount = 120)
        for (status in listOf("pending", "running", "waiting")) {
            val active = summary.copy(status = status)
            val rows = shown(state(prompt, active))
            assertTrue(status, active.isCompactionActive())
            assertNull(status, contextCompactionTokenCounts(active))
            assertEquals(status, "Summarizing", rowLabel(rows.filterIsInstance<FeedEntry.Group>().single().first))
            assertFalse(status, rows.any { it is FeedEntry.Thinking })
        }
        assertTrue(shown(state(prompt, summary)).any { it is FeedEntry.Thinking })
        assertFalse(command("c", 2, "ls").isCompactionActive())
    }

    @Test
    fun `a replaced attempt no longer holds the composer or the progress line`() {
        val run = Run("r1", 1, "starting", requestedAt = 1, activeAttemptId = "a")
        val first = RunAttempt("a", "r1", "root", "running", providerTurnId = "turn")
        val summary = item("s", 2, "compaction", status = "waiting")
        for (one in listOf(summary.copy(nodeId = "root"), summary.copy(providerTurnId = "turn"))) {
            val cache = FeedCache()
            val old = state(asked("u", 1), one).copy(runs = listOf(run), attempts = listOf(first))
            assertTrue(old.control().compacting)
            assertFalse(shown(old, cache = cache).any { it is FeedEntry.Thinking })

            val next = old.copy(runs = listOf(run.copy(activeAttemptId = "b")))
            assertFalse(next.control().compacting)
            assertTrue(next.control().canSteer)
            val rows = shown(next, cache = cache)
            assertTrue(rows.any { it is FeedEntry.Thinking })
            assertEquals("interrupted", rows.filterIsInstance<FeedEntry.Group>().single().first.item.status)
            assertEquals("waiting", old.items.last().status)
        }
    }

    @Test
    fun `an interrupted summary reports the stop even when both counts arrived`() {
        val interrupted = item("s", 1, "compaction", """"beforeTokenCount":900,"afterTokenCount":120""", "interrupted")
        val step = shown(state(interrupted), status = "interrupted").filterIsInstance<FeedEntry.Group>().single().first
        assertEquals("The summary was stopped", rowLabel(step))
        assertFalse(step.item.isCompactionActive())
        assertNull(contextCompactionTokenCounts(step.item))
    }

    @Test
    fun `only completed summaries with two nonnegative counts show the comparison`() {
        val summary = item("s", 1, "compaction").copy(beforeTokenCount = 900, afterTokenCount = 0)
        assertEquals(CompactionTokenCounts("900", "0"), contextCompactionTokenCounts(summary))
        for (status in listOf("failed", "cancelled", "idle", "unknown", "")) {
            assertNull(status, contextCompactionTokenCounts(summary.copy(status = status)))
        }
        assertNull(contextCompactionTokenCounts(summary.copy(type = "command_execution")))
        assertNull(contextCompactionTokenCounts(summary.copy(beforeTokenCount = null)))
        assertNull(contextCompactionTokenCounts(summary.copy(afterTokenCount = null)))
        assertNull(contextCompactionTokenCounts(summary.copy(beforeTokenCount = -1)))
        assertNull(contextCompactionTokenCounts(summary.copy(afterTokenCount = -1)))
    }

    @Test
    fun `the live row names the running command and not a read that waits for it`() {
        val both = shown(state(asked("u", 1), command("c", 2, "vp check"), read("shot", 3)))
        val live = both.filterIsInstance<FeedEntry.Group>().single()
        assertEquals("Running vp", live.first.standIn?.label)
        assertEquals("what has not begun has no line", listOf("c"), live.activities.map { it.item.id })
        assertTrue(both.none { it is FeedEntry.Images })

        // The same with more before it. The line for earlier steps does not count the one that waits.
        val more = shown(state(asked("u", 1), command("a", 2, "ls", "completed"), command("c", 3, "vp check"), read("shot", 4), read("two", 5))).filterIsInstance<FeedEntry.Toggle>().single()
        assertEquals("Running vp", more.summary)
        assertEquals(listOf("a", "c"), more.tail.map { it.item.id })
        assertEquals(2, more.count)
        assertEquals(listOf("c"), more.tail.filter { it.live }.map { it.item.id })

        // Once the command is over the read goes on, and a read alone is named as before.
        val next = shown(state(asked("u", 1), command("c", 2, "vp check", "completed"), read("shot", 3))).filterIsInstance<FeedEntry.Toggle>().single()
        assertEquals(listOf("c", "shot"), next.tail.map { it.item.id })
        assertEquals("shot", next.tail.single { it.live }.item.id)
        // Two commands at once: the newest.
        val two = shown(state(asked("u", 1), command("c", 2, "vp check"), command("d", 3, "npm test"))).filterIsInstance<FeedEntry.Toggle>().single()
        assertEquals("Running npm", two.summary)
    }

    @Test
    fun `opened work lists every step, with the running one lit`() {
        val state = state(asked("u", 1), command("c", 2, "vp check"), read("shot", 3))
        val open = shown(state, display = FeedDisplay(openGroups = setOf("work-group:local:t:c"))).filterIsInstance<FeedEntry.Group>().single { it.first.grouped }
        assertEquals(listOf("c" to true, "shot" to false), open.activities.map { it.item.id to it.live })
    }

    @Test
    fun `hiding the first step keeps the group open and moves the clock to the first visible call`() {
        val hides = FeedDisplay(ToolCallVisibility.hideSuccessful, openGroups = setOf("work-group:local:t:a"))
        fun group(first: String) = shown(state(
            asked("u", 1),
            command("a", 2, "ls", first).copy(startedAt = 1_100),
            command("b", 3, "npm test").copy(startedAt = 1_200),
            command("c", 4, "vp check").copy(startedAt = 1_300),
        ), display = hides).filterIsInstance<FeedEntry.Toggle>().single()
        val before = group("running")
        val after = group("completed")
        assertTrue(before.expanded)
        assertTrue(after.expanded)
        assertEquals(1_100L, before.createdAt)
        assertEquals(1_200L, after.createdAt)
    }

    @Test
    fun `a replay reuses unchanged rows but releases removed work and replaces edited replies`() {
        val cache = FeedCache()
        val initial = state(asked("u", 1), command("check", 2, "npm test", "completed"), said("a", 3, "Old reply"))
        val display = FeedDisplay(ToolCallVisibility.showAll, openRuns = setOf("r1"))
        val before = shown(initial, status = "completed", display = display, cache = cache)
        assertTrue(cache.rows.isNotEmpty())
        val edited = initial.rows.last().copy(item = said("a", 3, "New reply"))
        val replay = initial.copy(rows = listOf(initial.rows.first(), edited), items = listOf(initial.items.first(), edited.item))
        val after = shown(replay, status = "completed", display = display, cache = cache)
        assertSame(before.first(), after.first())
        assertEquals("New reply", (after.last() as FeedEntry.Message).text)
        assertTrue(cache.rows.isEmpty())
    }

    @Test
    fun `a step that is being read stays while newer ones come`() {
        val steps = (1..6).map { command("c$it", it + 1, "make $it", if (it == 6) "running" else "completed") }.toTypedArray()
        val state = state(asked("u", 1), *steps)
        val cache = FeedCache()
        fun tail(open: Set<String>) = shown(state, display = FeedDisplay(openSteps = open), cache = cache).filterIsInstance<FeedEntry.Toggle>().single().tail.map { it.item.id }
        assertEquals(listOf("c4", "c5", "c6"), tail(emptySet()))
        assertEquals(listOf("c2", "c4", "c5", "c6"), tail(setOf("local:t:c2")))
        assertEquals("closed again, it goes", listOf("c4", "c5", "c6"), tail(emptySet()))
        // The agent speaks, so the work before it becomes one line, unless somebody reads in it.
        val spoke = state(asked("u", 1), *steps.map { it.copy(status = "completed") }.toTypedArray(), said("a", 8, "And now the rest"))
        fun open(steps: Set<String>) = shown(spoke, display = FeedDisplay(openSteps = steps), cache = cache).filterIsInstance<FeedEntry.Toggle>().single().expanded
        assertFalse(open(emptySet()))
        assertTrue(open(setOf("local:t:c2")))
    }

    @Test
    fun `an open request does not stand above newer replies`() {
        for ((type, field) in listOf("secret_request" to "secretStatus", "link_request" to "linkStatus", "handoff_request" to "handoffStatus", "feedback_request" to "feedbackStatus")) {
            fun rows(status: String, visibility: String = "local"): List<String> {
                val request = item("s", 2, type, """"label":"Deploy key","$field":"$status"""", "running")
                val all = state(asked("u", 1), request, said("a", 3, "I go on with the rest meanwhile"))
                return shown(all.copy(rows = all.rows.map { if (it.item.id == "s") it.copy(visibility = visibility) else it }), status = "completed").filterIsInstance<FeedEntry.Group>().map { it.first.item.id }
            }
            assertEquals("$type has its card at the message box", emptyList<String>(), rows("pending"))
            assertEquals("$type is told once it is over", listOf("s"), rows("declined"))
            assertEquals("$type of the thread this was forked from has no card here", listOf("s"), rows("pending", "inherited"))
        }
    }

    @Test
    fun `a turn that was opened stays open when the next begins`() {
        val first = arrayOf(asked("u", 1), command("c", 2, "vp check", "completed"), said("a", 3, "Done"))
        fun fold(state: ThreadState, run: String, status: String, open: Set<String>) = shown(state, run, status, FeedDisplay(openRuns = open)).filterIsInstance<FeedEntry.Fold>().first { it.runId == "r1" }.expanded
        assertFalse(fold(state(*first), "r1", "completed", emptySet()))
        assertTrue(fold(state(*first), "r1", "completed", setOf("r1")))
        val next = state(*first, asked("v", 4, "r2"), command("d", 5, "npm test", run = "r2"))
        assertTrue(fold(next, "r2", "running", setOf("r1")))
        assertFalse(fold(next, "r2", "running", emptySet()))
    }

    @Test
    fun `a side note is not the answer of its turn`() {
        val state = state(asked("u", 1), command("c", 2, "vp check", "completed"), said("a", 3, "The answer"), said("n", 4, "By the way", more = ""","delivery":"async""""))
        val rows = shown(state, status = "completed")
        assertEquals("both stay, and only the work folds", listOf("m-u", "run-fold:r1", "m-a", "m-n"), rows.map { it.id })
    }

    @Test
    fun `tells output that was cut from output that was not`() {
        fun saved(more: String) = item("c", 1, "command_execution", more).savedOutput
        assertNull(saved(""""input":"ls""""))
        assertEquals(SavedOutput("/logs/output.txt"), saved(""""savedOutputPath":"/logs/output.txt""""))
        assertEquals("cut, and nothing was kept", SavedOutput(null), saved(""""savedOutputPath":null"""))
        for (one in listOf(null, SavedOutput(null), SavedOutput("/logs/output.txt"))) {
            val item = command("c", 1, "ls").copy(savedOutput = one)
            val text = WireJson.encodeToString(TurnItem.serializer(), item)
            assertEquals("also from what the phone saved", item, WireJson.decodeFromString(TurnItem.serializer(), text))
        }
    }

    @Test
    fun `a deleted result says so, and older computers say nothing`() {
        assertFalse(item("x", 1, "dynamic_tool", """"toolName":"x"""").outputExpired)
        val gone = item("x", 1, "dynamic_tool", """"toolName":"x","outputOmitted":true,"outputExpired":true""")
        assertTrue(gone.outputExpired)
        assertTrue("it can still be opened", activityOf(TimelineRow(1, "local", "t", "x", gone), null).canExpand)
    }

    private fun transfer(status: String = "pending", type: String = "merge_back", target: String = "t", error: String = "null") =
        """{"id":"x1","type":"$type","sourceThreadId":"fork","targetThreadId":"$target","status":"$status","error":$error,"createdAt":"$at","sourcePoint":{"type":"run","runId":"r9"}}"""

    @Test
    fun `a fork that was merged back waits for the next message`() {
        fun waits(transfer: String) = threadStateOf(json("""{"snapshotSequence":1,"projection":{"thread":{"id":"t"},"contextTransfers":[$transfer]}}""")).mergeWaits
        assertTrue(waits(transfer()))
        assertFalse("the message took it", waits(transfer("consumed")))
        assertFalse("a fork began here", waits(transfer(type = "fork")))
        assertFalse("it went elsewhere", waits(transfer(target = "other")))
        assertFalse("it can never go", waits(transfer(error = "\"gone\"")))
        assertFalse(threadStateOf(json("""{"snapshotSequence":1,"projection":{"thread":{"id":"t"}}}""")).mergeWaits)

        // It shows without reading the thread again.
        val before = ThreadState(sequence = 1, thread = json("""{"id":"t"}"""))
        fun ThreadState.told(sequence: Int, type: String, transfer: String) = reduce(json("""{"kind":"event","sequence":$sequence,"event":{"type":"context-transfer.$type","payload":$transfer}}"""))
        val merged = before.told(2, "created", transfer())
        assertTrue(merged.mergeWaits)
        assertFalse(merged.told(3, "updated", transfer("consumed")).mergeWaits)
        assertEquals(1, merged.told(3, "updated", transfer("consumed")).transfers.size)
    }

    @Test
    fun `a fork starts from finished work, and not while newer work goes on`() {
        fun run(id: String, status: String, ordinal: Long, started: Long? = 1) = Run(id, ordinal, status, requestedAt = 1, startedAt = started)
        fun from(vararg runs: Run) = ThreadState(runs = runs.toList()).forkableRun()?.id
        assertNull(from())
        assertEquals("b", from(run("a", "completed", 1), run("b", "failed", 2)))
        for (status in listOf("preparing", "starting", "running")) assertNull(status, from(run("a", "completed", 1), run("b", status, 2)))
        assertEquals("the agent is done, only its files are being saved", "b", from(run("a", "completed", 1), run("b", "waiting", 2)))
        assertEquals("it has not begun", "a", from(run("a", "completed", 1), run("b", "queued", 2, null)))
        assertEquals("it never began", "a", from(run("a", "completed", 1), run("b", "cancelled", 2, null)))
    }

    @Test
    fun `a missing provider session cannot put a working checklist back at startup`() {
        val run = Run("r1", 1, "running", requestedAt = 1, startedAt = 2)
        val plan = item("plan", 2, "todo_list", status = "running").copy(
            steps = listOf(PlanStep("a", "Check phones", "running")), updatedAt = 3,
        )
        val empty = state(asked("u", 1)).copy(runs = listOf(run))
        val working = empty.copy(items = empty.items + plan)
        val agent = Subagent("child", "running", runId = "r1")
        assertEquals("Starting", empty.feedRun()?.starting)
        assertEquals("Starting", empty.copy(items = listOf(plan.copy(runId = "older", updatedAt = 2))).feedRun()?.starting)
        assertEquals("Starting", working.copy(runs = listOf(run.copy(status = "starting"))).feedRun()?.starting)
        assertEquals("Starting", empty.copy(subagents = listOf(agent.copy(runId = "older"))).feedRun()?.starting)
        assertNull(working.feedRun()?.starting)
        assertNull(empty.copy(subagents = listOf(agent)).feedRun()?.starting)
        val resuming = working.copy(providerSessions = listOf(json("""{"startupPhase":"resume","driver":"codex"}""")))
        assertEquals("Resuming Codex session", resuming.feedRun()?.starting)
    }

    @Test
    fun `a search says what was looked for and in which files`() {
        assertEquals("Searched TODO in *.kt", formatSearchToolLabel(json("""{"pattern":"TODO","glob":"*.kt"}""")))
        assertEquals("Searched TODO in src", formatSearchToolLabel(json("""{"pattern":"TODO","glob":"*.kt","path":"/repo/src"}""")))
    }

    @Test
    fun `an agent that looks for its tools says what it does`() {
        fun label(status: String) = activityOf(TimelineRow(1, "local", "t", "x", item("x", 1, "dynamic_tool", """"toolName":"ToolSearch","input":{"query":"select:Edit"}""", status)), null).let { listOf(it.summary, rowLabel(it), loneCallLabel(it, false), liveCallLabel(it, false)) }.distinct()
        assertEquals(listOf("Looking for tools"), label("running"))
        assertEquals(listOf("Looked for tools"), label("completed"))
    }

    @Test
    fun `a long name is not cut inside a letter`() {
        val family = "\uD83D\uDC68\u200D\uD83D\uDC69\u200D\uD83D\uDC67"
        assertEquals("a".repeat(195) + "…", shortLabel("a".repeat(195) + family + "b".repeat(20)))
    }

    @Test
    fun `lists of stations are text`() {
        fun card(name: String, type: String) = resolveUserMessageFileCards("", listOf(Attachment("file", "f", name, type)), null) != null
        assertTrue(card("radio.asx", "audio/x-ms-asx"))
        assertTrue(card("radio.pls", "audio/x-scpls; charset=utf-8"))
        assertFalse(card("song.mp3", "audio/mpeg"))
    }

    @Test
    fun `an agent that was left in the background can still ask for an approval`() {
        val asks = PendingRequest(id = "q", kind = "command", createdAt = 5)
        fun ask(kind: String, agents: Int, status: String = "completed") = ThreadShell(
            "c", "p", "x", ModelSelection("i", "m"), status = status, lineage = Lineage("t", "subagent"), pendingRuntimeRequest = asks.copy(kind = kind), runningSubagentCount = agents, createdAt = 0,
        ).childAsk()
        assertEquals(ChildRequest.Approval, ask("command", 1))
        assertNull("nothing runs any more", ask("command", 0))
        assertNull("its parent answers that", ask("user_input", 1))
        assertEquals(ChildRequest.Approval, ask("command", 0, "running"))
    }
}
