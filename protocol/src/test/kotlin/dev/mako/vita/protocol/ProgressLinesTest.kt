package dev.mako.vita.protocol

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressLinesTest {
    private fun item(json: String) = helperItem(json)
    private fun run(json: String) = helperRun(json)

    private val state = ThreadState(
        runs = listOf(run("""{"id":"r1","status":"running","startedAt":"2026-11-29T10:00:00Z"}""")),
        items = listOf(
            item("""{"id":"u","runId":"r1","ordinal":1,"type":"user_message","text":"Fix the failing login test"}"""),
            item("""{"id":"a","runId":"r1","ordinal":2,"type":"command_execution","input":"npm test -- login","status":"completed","exitCode":1,"startedAt":"2026-11-29T10:00:05Z"}"""),
            item("""{"id":"b","runId":"r1","ordinal":3,"type":"reasoning","text":"The token check is wrong."}"""),
            item("""{"id":"c","runId":"r1","ordinal":4,"type":"assistant_message","text":"The test fails\non the expiry check."}"""),
            item("""{"id":"d","runId":"r1","ordinal":5,"type":"file_change","fileName":"src/auth.ts","additions":3,"deletions":1,"status":"completed","startedAt":"2026-11-29T10:01:10Z"}"""),
            item("""{"id":"e","runId":"r1","ordinal":6,"type":"command_execution","input":"npm test -- login","status":"running","startedAt":"2026-11-29T10:01:30Z"}"""),
            item("""{"id":"f","runId":"r1","ordinal":7,"type":"reasoning","text":"If this passes, run the whole suite."}"""),
            item("""{"id":"x","runId":"r0","ordinal":0,"type":"command_execution","input":"ls","status":"completed"}"""),
        ),
    )

    @Test fun logIsTimedAndEndsWithTheNewestThinking() {
        assertEquals(
            listOf(
                "+0:05 ran: npm test -- login (exit 1)",
                "said: \"The test fails on the expiry check.\"",
                "+1:10 edited: src/auth.ts (+3 -1)",
                "+1:30 running: npm test -- login",
                "thinking: \"If this passes, run the whole suite.\"",
            ),
            ProgressLines.log(state, "r1"),
        )
        assertEquals("Fix the failing login test", ProgressLines.request(state, "r1"))
        assertTrue(ProgressLines.log(state, "nope").isEmpty())
    }

    @Test fun sharedRunIdsNeverAdmitAnotherChatsRequestActivityOrThought() {
        val foreign = listOf(
            state.items.first().copy(threadId = "elsewhere", ordinal = 0, text = "Draw the spaceship"),
            state.items[1].copy(threadId = "elsewhere", ordinal = 89),
            state.items[2].copy(threadId = "elsewhere", ordinal = 90, text = "Foreign thought"),
        )
        val owner = buildJsonObject { put("id", "t") }
        val mixed = state.copy(thread = owner, items = foreign + state.items)
        assertEquals(ProgressLines.request(state, "r1"), ProgressLines.request(mixed, "r1"))
        assertEquals(ProgressLines.log(state, "r1"), ProgressLines.log(mixed, "r1"))
        val onlyForeign = mixed.copy(items = foreign)
        assertTrue(ProgressLines.request(onlyForeign, "r1").isEmpty())
        assertTrue(ProgressLines.log(onlyForeign, "r1").isEmpty())
    }

    @Test fun theLogLeavesOutT3sOwnPreparation() {
        assertEquals(ProgressLines.log(state, "r1"), ProgressLines.log(state.copy(items = state.items + workspacePreparation), "r1"))
        assertTrue(ProgressLines.log(ThreadState(runs = state.runs, items = listOf(workspacePreparation)), "r1").isEmpty())
    }

    @Test fun failedAndPlanSteps() {
        assertEquals("ran: make (failed)", ProgressLines.entry(item("""{"id":"1","type":"command_execution","input":"make","status":"failed","exitCode":2}""")))
        assertEquals("plan: 1 of 3 done, on: Write the test",
            ProgressLines.entry(item("""{"id":"1","type":"todo_list","steps":[{"id":"a","text":"Read","status":"completed"},{"id":"b","text":"Write the test","status":"running"},{"id":"c","text":"Ship","status":"pending"}]}""")))
        assertNull(ProgressLines.entry(item("""{"id":"1","type":"checkpoint"}""")))
    }

    @Test fun oneLineFoldsAndCuts() {
        assertEquals("a b c", ProgressLines.oneLine(" a\n\tb  c ", 20))
        assertEquals("abcd…", ProgressLines.oneLine("abcdefgh", 5))
        assertEquals("1:05", ProgressLines.clock(65_000))
    }

    @Test fun fitKeepsTheNewest() {
        assertEquals(listOf("ccc", "dd"), ProgressLines.fit(listOf("aaaa", "bbb", "ccc", "dd"), 8))
        assertTrue(ProgressLines.fit(listOf("way too long"), 4).isEmpty())
    }

    @Test fun promptCarriesThePreviousLine() {
        val p = ProgressLines.prompt("Fix it", listOf("ran: ls"), ProgressLine("Reading auth.ts"))
        assertEquals("Request: Fix it\nYour line now: Reading auth.ts\nActivity so far (oldest first):\nran: ls\nWrite the two lines, or SAME.", p)
        assertTrue(ProgressLines.prompt("", emptyList(), null).contains("(nothing yet)"))
        // A long log keeps its newest lines.
        val long = (1..400).map { "ran: step $it" }
        val q = ProgressLines.prompt("x", long, null, most = 600)
        assertTrue(q.length <= 650 && q.contains("step 400") && !q.contains("step 1\n"))
    }

    @Test fun parseIsTolerant() {
        assertEquals(ProgressLine("Running the login test"), ProgressLines.parse("Currently: Running the login test\nNext: Run the whole suite"))
        assertEquals(ProgressLine("Editing auth.ts"), ProgressLines.parse("**Currently:** Editing auth.ts\n- **Next** — Rerun npm test"))
        assertEquals(ProgressLine("Reading the diff"), ProgressLines.parse("Reading the diff; Next: Commit"))
        assertEquals(ProgressLine("Checking the build"), ProgressLines.parse("currently - \"Checking the build\" | next: Push"))
        assertEquals(ProgressLine("Just one sentence"), ProgressLines.parse("Just one sentence"))
        assertNull(ProgressLines.parse("Next: only next"))
        assertNull(ProgressLines.parse("  \n "))
    }

    @Test fun theShortFormIsReadAndOnlyKeptWhenItFits() {
        assertEquals(ProgressLine("Running the login test", "Testing the login"), ProgressLines.parse("Short: Testing the login.\nCurrently: Running the login test\nNext: Run all"))
        assertEquals(ProgressLine("Running the login test"), ProgressLines.parse("Short: ${"word ".repeat(12)}\nCurrently: Running the login test"))
    }

    @Test fun whatAnAgentSaysHasNoShellAndNoLongPaths() {
        assertEquals("Running npm", spokenProgress("Running cd /Users/me/work/shop && npm test"))
        assertEquals("Running npm", spokenProgress("/bin/zsh -lc 'cd /Users/me/work/shop && npm test --watch'"))
        assertEquals("Running git", spokenProgress("git status --short"))
        assertEquals("Running gradlew", spokenProgress("./gradlew :home:test"))
        assertEquals("Drawing the mesh in one call", spokenProgress("Drawing the mesh in one call"))
        assertEquals("Read the tests; now fixing them", spokenProgress("Read the tests; now fixing them"))
        assertEquals("Read peeks and the sheet", spokenProgress("Running Read peeks and the sheet"))
        assertEquals("Reading effort-corners.png", spokenProgress("Reading /private/tmp/show/effort-corners.png"))
        assertEquals("Running git status", spokenProgress("Running git status"))
        assertEquals("Reading https://example.com/a/b/c", spokenProgress("Reading https://example.com/a/b/c"))
        assertEquals("Editing src/main/App.kt", spokenProgress("Editing src/main/App.kt"))
    }

    @Test fun aLineStandsUntilTheWorkMovesOn() {
        val now = ProgressLine("Fixing the login on the settings page")
        assertEquals("the first one", now, ProgressLines.after("Currently: Fixing the login on the settings page", null))
        for (same in listOf("SAME", "same.", "**SAME**", "\nSAME\n")) assertEquals(same, now, ProgressLines.after(same, now))
        assertEquals("only other words", now, ProgressLines.after("Currently: Fixing the settings page login", now))
        assertEquals("nothing readable", now, ProgressLines.after("Next: something", now))
        assertEquals(ProgressLine("Measuring how fast the list scrolls", "Measuring the list"), ProgressLines.after("Short: Measuring the list\nCurrently: Measuring how fast the list scrolls", now))
        assertNull("nothing stood there", ProgressLines.after("SAME", null))
    }

    @Test fun pacerWaitsThenAsksOnlyWhenTheLogMoves() {
        val p = ProgressPacer()
        val t0 = 1_000_000L
        val log = listOf("ran: ls")
        assertFalse(p.ask(t0 + 1_000, "r1", t0, log, 30))          // too early
        assertFalse(p.ask(t0 + 7_000, "r1", t0, emptyList(), 30))  // nothing to say
        assertTrue(p.ask(t0 + 7_000, "r1", t0, log, 30))           // first line after 6 s
        assertFalse(p.ask(t0 + 20_000, "r1", t0, log + "x", 30))   // not due yet
        assertFalse(p.ask(t0 + 40_000, "r1", t0, log, 30))         // due, but nothing changed
        assertTrue(p.ask(t0 + 40_000, "r1", t0, log + "x", 30))    // due and changed
        assertFalse(p.ask(t0 + 90_000, "r1", t0, log + "y", 0))    // off
        // A new run starts over: its own first-line wait, from when it was first seen if its start is unknown.
        assertFalse(p.ask(t0 + 91_000, "r2", null, log, 30))
        assertTrue(p.ask(t0 + 97_000, "r2", null, log, 30))
    }

    @Test fun dueSaysWhenALineCouldBeAsked() {
        val p = ProgressPacer()
        val t0 = 1_000_000L
        assertFalse(p.due(t0, "r1", t0, 30))                        // looking at a turn this young would be for nothing
        assertTrue(p.due(t0, "r1", null, 30))                       // nobody knows its age: ask decides
        assertFalse(p.ask(t0 + 1_000, "r1", t0, listOf("a"), 30))
        assertFalse(p.due(t0 + 2_000, "r1", t0, 30))                // the first line waits
        assertTrue(p.due(t0 + 7_000, "r1", t0, 30))
        assertTrue(p.ask(t0 + 7_000, "r1", t0, listOf("a"), 30))
        assertFalse(p.due(t0 + 20_000, "r1", t0, 30))               // then every 30 s
        assertTrue(p.due(t0 + 37_000, "r1", t0, 30))
        assertFalse(p.due(t0 + 37_000, "r1", t0, 0))                // off
    }

    @Test fun backgroundLinesComeRarerAsATurnGoesOn() {
        assertEquals(120, ProgressLines.backgroundEvery(30, 0))
        assertEquals(180, ProgressLines.backgroundEvery(180, 5 * 60_000L))
        assertEquals(300, ProgressLines.backgroundEvery(30, 45 * 60_000L))
        assertEquals(600, ProgressLines.backgroundEvery(30, 3 * 3_600_000L))
        assertEquals(0, ProgressLines.backgroundEvery(0, 3 * 3_600_000L))
    }


    @Test fun aNarrowLineNamesFilesWithoutTheirFolders() {
        assertEquals("Editing ThreadList.kt", withoutFolders("Editing home/ui/ThreadList.kt"))
        assertEquals("Reading before.png", withoutFolders("Reading /Users/me/shots/before.png"))
        assertEquals("Reading https://example.com/a/b", withoutFolders("Reading https://example.com/a/b"))
        assertEquals("Compare the client/server split", withoutFolders("Compare the client/server split"))
    }

    @Test fun longRunsKeepOnlyTheUsefulTailIncludingTheLastThought() {
        val template = state.items.first()
        val rows = List(5_000) { i ->
            template.copy(id = "s$i", ordinal = i.toLong() + 2, type = "web_search", title = "item $i", startedAt = null)
        }
        // Snapshot items need not arrive in ordinal order. Even a thought before the visible suffix belongs at the end.
        val first = template.copy(id = "t", ordinal = 1, type = "reasoning", text = "Check on a phone")
        val unrelated = rows.last().copy(runId = "r0", id = "u0", title = "unrelated")
        val thread = state.copy(items = rows.reversed() + unrelated + first)
        val entries = ProgressLines.log(thread, "r1")
        val reference = rows.map { "searched the web: " + it.title } + "thinking: \"Check on a phone\""
        val previous = ProgressLine("Reading the results")
        assertEquals(ProgressLines.prompt("Check", reference, previous), ProgressLines.prompt("Check", entries, previous))
        assertTrue(entries.sumOf { it.length + 1 } <= 3_000)
        assertEquals(ProgressLines.fit(reference, 3_000), entries)
    }

    @Test fun oneLinePreservesWordBoundariesAndWholeEmojiAtTheLimit() {
        assertEquals("a b c", ProgressLines.oneLine(" \t\u0000a\n\u007f b \t c   ", 5))
        assertEquals("a…", ProgressLines.oneLine("a\uD83D\uDC4B more", 3))
        assertEquals("a\uD83D\uDC4B", ProgressLines.oneLine("a\uD83D\uDC4B     ", 3))
        assertEquals("a…", ProgressLines.oneLine("a   b", 2))
        assertEquals("a b", ProgressLines.oneLine("a " + " \t".repeat(4_000) + "b", 3))
        assertEquals("", ProgressLines.oneLine("abc", 0))
    }

    @Test fun anUnchangedCommandIsNotRereadOnEachTimerTick() {
        var reads = 0
        val tracked = object : AbstractList<TurnItem>() {
            override val size = state.items.size
            override fun get(index: Int) = state.items[index].also { reads++ }
        }
        val screen = state.copy(items = tracked)
        val pacer = ProgressPacer()
        val now = screen.activeRun!!.startedAt!! + 10_000
        assertEquals(ProgressLines.log(state, "r1"), pacer.reserve(now, screen, 30)?.entries)
        val first = reads
        assertTrue(first > 0)
        repeat(30) { assertNull(pacer.reserve(now + 31_000 + it * 1_000L, screen, 30)) }
        assertEquals(first, reads)
        val edited = state.items.first().copy(id = "new", ordinal = 42, type = "web_search", title = "layout", requestId = "q", startedAt = null)
        val waiting = screen.copy(items = state.items + edited, requests = listOf(RuntimeRequest("q", "approval", "pending", createdAt = now)))
        assertNull(pacer.reserve(now + 70_000, waiting, 30))
        val answered = waiting.copy(requests = emptyList())
        assertTrue("approval cleared without a sequence change", pacer.reserve(now + 71_000, answered, 30)!!.entries.contains("searched the web: layout"))
    }

    @Test fun aSummaryFollowsTheWorkSeenWhenItWasRequested() {
        val task = PlanStep(text = "Run tests", status = "running")
        val item = state.items.last().copy(type = "todo_list", runId = "r1", ordinal = 10, steps = listOf(task))
        val working = state.copy(items = state.items + item)
        val now = working.activeRun!!.startedAt!! + 10_000
        val pacer = ProgressPacer()
        val offer = pacer.reserve(now, working, 30)!!
        val line = ProgressLine("Checking the login", position = offer.position)
        fun plan(vararg steps: PlanStep) = TaskList("r1", steps.toList(), null, item.updatedAt, item.ordinal).position
        assertEquals(line, line.at(plan(task.copy(durationMs = 900))))
        assertNull("the first plan replaced the guess", ProgressLine("Reading").at(plan(task)))
        assertNull("same count but new work", line.at(plan(task.copy(text = "Read logs"))))
        assertNull("same name but the next task", line.at(plan(task.copy(status = "completed"), task)))
        val retry = working.copy(items = working.items + item.copy(id = "retry", ordinal = item.ordinal + 1))
        assertNull("another attempt in the same millisecond", line.at(retry.taskList()?.position))
        assertNull("a later attempt in the same item", line.at(plan(task).copy(updatedAt = item.updatedAt + 1)))
        assertNull("the plan was cleared", line.at(null))
        val next = working.copy(items = state.items + item.copy(steps = listOf(task.copy(text = "Read logs"))))
        assertNull("changing steps does not spend another request", pacer.reserve(now + 1_000, next, 30))
        assertEquals(plan(task.copy(text = "Read logs")), pacer.reserve(now + 30_000, next, 30)?.position)
    }

    @Test fun aRunWithoutAStartTimeGetsItsFirstLineWhenOldEnough() {
        val screen = state.copy(runs = listOf(state.activeRun!!.copy(startedAt = null)))
        val pacer = ProgressPacer()
        assertNull(pacer.reserve(20_000, screen, 30))
        assertNull(pacer.reserve(20_000 + ProgressLines.FirstAfterMs - 1, screen, 30))
        assertEquals(ProgressLines.log(screen, "r1"), pacer.reserve(20_000 + ProgressLines.FirstAfterMs, screen, 30)?.entries)
    }

    @Test fun liveProgressKeepsACompleteLastThoughtWhenItsStartIsClipped() {
        val tail = "a".repeat(319)
        val thought = state.items.first { it.type == "reasoning" }
        val run = state.copy(items = listOf(thought.copy(text = "Earlier 👋$tail")))
        assertEquals("thinking: \"$tail\"", ProgressLines.log(run, "r1").single())
        val fits = run.copy(items = listOf(thought.copy(text = "👋" + tail.drop(1))))
        assertEquals("thinking: \"👋${tail.drop(1)}\"", ProgressLines.log(fits, "r1").single())
    }

    @Test fun anUnsentUpdateCanBeRetriedWithoutLosingTheLastRealRequest() {
        val pacer = ProgressPacer()
        val now = state.activeRun!!.startedAt!! + 10_000
        val first = pacer.reserve(now, state, 30)!!
        assertNull(pacer.reserve(now + 1, state, 30))
        first.notSent()
        val retry = pacer.reserve(now + 2, state, 30)!!
        assertEquals(first.entries, retry.entries)
        first.notSent()
        assertFalse("a late release cannot undo the retry", pacer.due(now + 3, "r1", now, 30))
        val moved = state.copy(items = state.items + state.items.first { it.type == "file_change" }.copy(id = "f2", ordinal = 500, fileName = "notes.kt"))
        val next = pacer.reserve(now + 31_000, moved, 30)!!
        next.notSent()
        assertNull("the earlier request still counts", pacer.reserve(now + 31_001, state, 30))
        assertEquals(next.entries, pacer.reserve(now + 31_002, moved, 30)?.entries)
    }
}
