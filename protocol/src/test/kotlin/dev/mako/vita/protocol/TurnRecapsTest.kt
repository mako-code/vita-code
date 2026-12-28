package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnRecapsTest {
    private var at = 0
    private fun item(id: String, type: String, run: String?, more: String = "") = helperItem("""{"id":"$id","type":"$type","ordinal":${at++}${run?.let { ""","runId":"$it"""" } ?: ""}$more}""")
    private fun run(id: String, status: String, ordinal: Int) = helperRun("""{"id":"$id","status":"$status","ordinal":$ordinal}""")
    private fun turn(run: String, reply: String = "Done.") = listOf(
        item("u-$run", "user_message", run, ""","text":"Do $run""""),
        item("c-$run", "command_execution", run, ""","input":"gradle test\nmore","exitCode":1"""),
        item("a-$run", "assistant_message", run, ""","text":"$reply""""),
    )

    @Test fun `the newest turn counts once it is over and nothing waits`() {
        val items = turn("r1") + turn("r2") + turn("r3")
        val runs = listOf(run("r1", "completed", 1), run("r2", "failed", 2), run("r3", "completed", 3))
        assertEquals("r3", TurnRecaps.latest(ThreadState(items = items, runs = runs))?.turn?.runId)
        assertNull(TurnRecaps.latest(ThreadState(items = items, runs = runs.dropLast(1) + run("r3", "running", 3))))
        val asks = RuntimeRequest("q", "command", "pending", createdAt = 0)
        assertNull(TurnRecaps.latest(ThreadState(items = items + item("ask", "approval_request", "r3", ""","requestId":"q""""), runs = runs, requests = listOf(asks))))
        assertTrue(TurnRecaps.finished(ThreadState(items = items, runs = runs), runs[1]))
    }

    private fun silent(run: String, type: String = "compaction") = listOf(item("u-$run", "user_message", run, ""","text":"/compact""""), item("k-$run", type, run), item("p-$run", "checkpoint", run))
    private fun ended(id: String, ordinal: Int, status: String = "completed") = helperRun("""{"id":"$id","status":"$status","ordinal":$ordinal,"completedAt":"2026-11-29T1$ordinal:00:00Z"}""")

    @Test fun `turns that say nothing are passed over, but not one that did something`() {
        val runs = listOf(ended("r1", 1), ended("r2", 2), ended("r3", 3))
        val latest = TurnRecaps.latest(ThreadState(items = turn("r1") + silent("r2") + silent("r3", "handoff"), runs = runs))!!
        assertEquals("r1", latest.turn.runId)
        assertEquals(runs[2].completedAt, latest.until)
        assertNull("still compacting", TurnRecaps.latest(ThreadState(items = turn("r1") + silent("r2"), runs = listOf(runs[0], ended("r2", 2, "running")))))
        val before = turn("r1")
        val worked = listOf(item("u-r2", "user_message", "r2", ""","text":"Go on""""), item("c-r2", "command_execution", "r2", ""","input":"rm x""""))
        assertNull("stopped in the middle of work", TurnRecaps.latest(ThreadState(items = before + worked, runs = listOf(runs[0], ended("r2", 2, "interrupted")))))
        assertNull("nothing was ever said", TurnRecaps.latest(ThreadState(items = silent("r1"), runs = runs.take(1))))
    }

    /** A turn that began when a background task finished: nobody wrote a message. */
    private fun woken(run: String) = listOf(item("n-$run", "notification", run, ""","summary":"Command finished""""), item("c-$run", "command_execution", run, ""","input":"cat log""""), item("d-$run", "dynamic_tool", run, ""","toolName":"Read""""), item("r-$run", "reasoning", run, ""","text":"hm""""), item("a-$run", "assistant_message", run, ""","text":"The build is green.""""))

    @Test fun `a turn that went on by itself has what the user asked for last`() {
        val items = turn("r1") + turn("r2") + silent("r3") + woken("r4") + woken("r5")
        val latest = TurnRecaps.latest(ThreadState(items = items, runs = (1..5).map { ended("r$it", it) }))!!
        assertEquals("r5", latest.turn.runId)
        assertEquals("Do r2", latest.turn.prompt)
        assertEquals("itself, after background work finished", latest.turn.startedBy)
        assertEquals("The build is green.", latest.turn.reply)
        // Only the end of a long thread is at hand.
        val said = Message("m", "user", "Ship the app", runId = "r0", createdAt = 0, updatedAt = 0)
        assertEquals("Ship the app", TurnRecaps.turns(ThreadState(items = woken("r4"), messages = listOf(said))).single().prompt)
        assertNull(TurnRecaps.turns(ThreadState(items = woken("r4"))).single().prompt)
    }

    @Test fun `a turn that a schedule or another thread started says so`() {
        fun by(more: String) = listOf(item("u-r2", "user_message", "r2", ""","text":"Check the build",$more"""), item("a-r2", "assistant_message", "r2", ""","text":"Green.""""))
        fun started(more: String) = (turn("r1") + by(more)).let { items -> TurnRecaps.turns(ThreadState(items = items + woken("r3"))) }
        assertEquals(listOf(null, "a schedule", "itself, after background work finished"), started(""""scheduledTaskId":"s","createdBy":"user"""").map { it.startedBy })
        assertEquals("another thread", started(""""senderThreadId":"x","createdBy":"agent"""")[1].startedBy)
        assertEquals("another agent", started(""""createdBy":"agent"""")[1].startedBy)
        // A message the user queued is the user's own.
        assertNull(started(""""createdBy":"user","inputIntent":"turn_start"""")[1].startedBy)
        // What it was started with is its prompt, but the user did not ask for it.
        assertEquals(listOf("Do r1", "Check the build", "Do r1"), started(""""scheduledTaskId":"s"""").map { it.prompt })
    }

    @Test fun `steps are commands, edits and tools in a few words`() {
        val span = TurnRecaps.turns(ThreadState(items = turn("r1") + item("f", "file_change", "r1", ""","fileName":"App.kt","additions":3,"deletions":1"""))).single()
        assertEquals(listOf("ran: gradle test (exit 1)", "edited: App.kt (+3 -1)"), span.steps())
        assertEquals("Do r1", span.prompt)
        assertEquals("Done.", span.reply)
        assertEquals("all of them fit", span.steps(), span.steps(2))
        val longer = TurnRecaps.turns(ThreadState(items = span.items + item("g", "file_change", "r1", ""","fileName":"B.kt"""") + item("s", "web_search", "r1"))).single()
        assertEquals(listOf("ran: gradle test (exit 1)", "edited: App.kt (+3 -1)", "edited: B.kt", "searched the web"), longer.steps(4))
        assertEquals(listOf("ran: gradle test (exit 1)", "edited: App.kt (+3 -1)", "…and 2 more steps"), longer.steps(3))
        assertEquals(listOf("ran: gradle test (exit 1)", "…and 3 more steps"), longer.steps(2))
    }

    @Test fun `T3's own preparation is no step`() {
        val span = TurnRecaps.turns(ThreadState(items = turn("r1") + workspacePreparation)).single()
        assertEquals(listOf("ran: gradle test (exit 1)"), span.steps())
        assertFalse("workspace" in WritingPrompts.recap(span.prompt!!, span.steps(), span.reply!!, "completed").whole.substringAfter("<turn status"))
    }

    @Test fun `recaps are tidied`() {
        assertEquals("Renamed the parser.", TurnRecaps.clean("Recap: **Renamed** the\nparser."))
        assertEquals("Explained the cache.", TurnRecaps.clean("<recap>Explained the cache.</recap>"))
        assertNull(TurnRecaps.clean("  "))
    }

    @Test fun `they come back from disk, without what can't be read`() {
        val recaps = mapOf("r1" to TurnRecap("Fixed the \"login\" crash.\nTests pass.", 1_000, 3), "r2" to TurnRecap("Explained it.", null, 4))
        assertEquals(recaps, TurnRecaps.decode(TurnRecaps.encode(recaps)))
        assertEquals(emptyMap<String, TurnRecap>(), TurnRecaps.decode(""))
        assertEquals(mapOf("ok" to TurnRecap("x", null, 0)), TurnRecaps.decode("""{"bad":1,"ok":{"t":"x"}}"""))
    }

    @Test fun `lists show the newest only while it is about the latest turn`() {
        val older = TurnRecap("older", 10_000, 1)
        val newer = TurnRecap("newer", 60_000, 2)
        assertEquals(newer, TurnRecaps.newest(listOf(older, newer), null))
        assertEquals(newer, TurnRecaps.newest(listOf(older, newer), 62_000))
        assertNull(TurnRecaps.newest(listOf(older, newer), 120_000))
        assertNull(TurnRecaps.newest(listOf(TurnRecap("no time", null, 1)), 1))
        assertNull(TurnRecaps.newest(emptyList(), null))
        assertEquals("newer", TurnRecaps.newest(listOf(older, newer.copy(until = 118_000)), 120_000)?.text)
        assertNull(TurnRecaps.newest(listOf(newer.copy(until = 118_000)), 300_000))
    }

    @Test fun recapLimitsKeepWholeCharactersAndCountOnlyDisplayedKinds() {
        val file = item("a", "file_change", "r").copy(fileName = "a".repeat(131) + "📄.txt")
        val unrelated = item("u", "user_message", "r")
        val span = TurnSpan("r", List(200) { if (it % 2 == 0) file else unrelated })
        assertEquals(listOf("edited: " + "a".repeat(131), "…and 99 more steps"), span.steps(2))
        assertEquals(listOf("…and 100 more steps"), span.steps(1))
        assertTrue(span.steps(0).isEmpty())
        val text = "字".repeat(419)
        assertEquals("$text…", TurnRecaps.clean("$text📄。"))
    }
}
