package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeBoardTest {
    private val now = 1_800_000_000_000L
    private val minute = 60_000L

    private fun shell(id: String, run: String = "completed", ended: Long? = now - minute, started: Long = now - 5 * minute) = ThreadShell(
        id = id, projectId = "p", title = id, modelSelection = ModelSelection("codex", "m"), latestRunId = "r", status = run,
        activeRunId = "r".takeIf { run == "running" }, activityRunStatus = "running".takeIf { run == "running" },
        latestRunRequestedAt = started, latestRunStartedAt = started, latestRunCompletedAt = ended.takeIf { run != "running" }, createdAt = started,
    )

    private fun board(vararg shells: ThreadShell, connected: Boolean = true) =
        homeBoard(shells.map { HomeThread("a", it) }, now, emptySet()) { it.shell.status(connected, connecting = false, it.child, it.remoteWorking) }

    private fun Board.names(section: BoardSection) = of(section).map { it.thread.id }

    @Test
    fun `every thread stands in the section of what it needs`() {
        val board = board(
            shell("asks", "running").copy(pendingRuntimeRequest = PendingRequest("q", "command", now)),
            shell("works", "running"), shell("done"), shell("failed", "failed"),
            shell("old", ended = now - 25 * 60 * minute), shell("settled").copy(settledOverride = "settled", settledAt = now),
            shell("asleep").copy(snoozedUntil = now + minute, snoozedAt = now), shell("quiet").copy(latestRunQuiet = true),
        )
        assertEquals(listOf("asks", "works"), board.names(BoardSection.Now))
        assertEquals(listOf(true, false), board.of(BoardSection.Now).map { it.asks })
        assertEquals(setOf("done", "failed"), board.names(BoardSection.Finished).toSet())
        assertEquals("the list below has all others", setOf("asks", "works", "done", "failed"), board.entries.map { it.thread.id }.toSet())
    }

    @Test
    fun `an agent on a computer that does not answer still counts as working`() {
        assertEquals(listOf("works"), board(shell("works", "running"), connected = false).names(BoardSection.Now))
    }

    @Test
    fun `who asked first comes first, and only the newest eight finished ones show`() {
        fun asks(id: String, at: Long) = shell(id, "running").copy(pendingRuntimeRequest = PendingRequest(id, "command", at))
        assertEquals(listOf("first", "second"), board(asks("second", now), asks("first", now - minute)).names(BoardSection.Now))
        val many = board(*Array(11) { shell("t$it", ended = now - it * minute) })
        assertEquals(List(8) { "t$it" }, many.names(BoardSection.Finished))
        assertEquals("t8", many.next?.id)
    }

    @Test
    fun `a finished group keeps its heading while an active request still comes to the top`() {
        val group = ThreadGroup("release", "Release")
        val rows = listOf(
            shell("done").copy(group = group), shell("also done").copy(group = group),
            shell("asking", "running").copy(group = group, pendingRuntimeRequest = PendingRequest("q", "command", now)),
            shell("unrelated"),
        )
        val board = board(*rows.toTypedArray())
        assertEquals(listOf("asking"), board.names(BoardSection.Now))
        assertEquals(listOf("unrelated"), board.names(BoardSection.Finished))
        val parts = homeParts(board, mapOf(ThreadSection.Active to rows.map { HomeThread("a", it) }))
        assertEquals(listOf("done", "also done"), parts.getValue(HomePart.Recent).map { it.id })
    }

    @Test
    fun `a pinned thread is not on the board, whatever it does, and takes its group along`() {
        val group = ThreadGroup("g", "Release")
        val board = board(
            shell("pin", "running").copy(pinnedAt = 1), shell("pinned", ended = now - minute).copy(pinnedAt = 1, group = group), shell("friend", "running").copy(group = group),
            shell("works", "running"), shell("done"),
        )
        assertEquals(listOf("works", "done"), board.entries.map { it.thread.id })
        assertEquals(setOf("pin", "pinned", "friend"), board.pinned.map { it.thread.id }.toSet())
        assertEquals(5, board.everyone.size)
    }

    @Test
    fun `what finished stands where the user has put it`() {
        val rows = listOf(shell("1", ended = now - minute), shell("2", ended = now - 2 * minute), shell("3", ended = now - 3 * minute)).map { HomeThread("a", it) }
        fun finished(rows: List<HomeThread>) = homeBoard(rows, now, emptySet(), InboxReturns().observe(rows, now)) { ThreadStatus.Ready }.of(BoardSection.Finished).map { it.thread.id }
        assertEquals(listOf("1", "2", "3"), finished(rows))
        val view = InboxReturns().observe(rows, now)
        val write = MovePlanner(rows, rows, pinned = false, now = now, order = view) { true }.plan("a:3", Move.Beside("a:1", after = false))!!.single()
        assertEquals(listOf("3", "1", "2"), finished(rows.map { if (it.id == "3") it.copy(shell = it.shell.copy(activeOrderKey = write.orderKey, activeOrderAt = now)) else it }))
    }

    private fun entry(id: String, section: BoardSection) = BoardEntry(HomeThread("a", shell(id)), section, ThreadStatus.Ready)
    private fun BoardPacer.Step.places() = rows.map { "${it.entry.thread.id}:${it.section}" + if (it.leaves) "!" else "" }

    @Test
    fun `a finished card shows it first and then goes, one at a time`() {
        val pacer = BoardPacer()
        pacer.step(listOf(entry("1", BoardSection.Now), entry("2", BoardSection.Now), entry("3", BoardSection.Now)), 10_000, held = false)
        // Both end at once. They stay in place and say so.
        val ended = listOf(entry("3", BoardSection.Now), entry("1", BoardSection.Finished), entry("2", BoardSection.Finished))
        val told = pacer.step(ended, 11_000, held = false)
        assertEquals(listOf("1:Now!", "2:Now!", "3:Now"), told.places())
        assertEquals(11_950L, told.nextAt)
        val one = pacer.step(ended, 11_950, held = false)
        assertEquals(listOf("2:Now!", "3:Now", "1:Finished"), one.places())
        assertEquals(12_430L, one.nextAt)
        val two = pacer.step(ended, 12_430, held = false)
        assertEquals(listOf("3:Now", "1:Finished", "2:Finished"), two.places())
        assertNull(two.nextAt)
    }

    @Test
    fun `who works keeps the place they have, whatever their steps say about since when`() {
        fun works(id: String, since: Long) = shell(id, "running", started = since)
        fun step(pacer: BoardPacer, at: Long, vararg shells: ThreadShell) = pacer.step(board(*shells).entries, at, held = false).places()
        val pacer = BoardPacer()
        assertEquals(listOf("a:Now", "b:Now", "c:Now"), step(pacer, now, works("a", now - 9 * minute), works("b", now - 6 * minute), works("c", now - 3 * minute)))
        // Each of them begins a new step, one after another. Sorted by that they would change places every time.
        assertEquals(listOf("a:Now", "b:Now", "c:Now"), step(pacer, now + 1_000, works("a", now), works("b", now - 6 * minute), works("c", now - 3 * minute)))
        assertEquals(listOf("a:Now", "b:Now", "c:Now"), step(pacer, now + 2_000, works("a", now), works("b", now + 500), works("c", now - 3 * minute)))
        assertEquals("a new one joins at the end", listOf("a:Now", "b:Now", "c:Now", "d:Now"), step(pacer, now + 3_000, works("d", now - 20 * minute), works("a", now), works("b", now + 500), works("c", now - 3 * minute)))
        // Home was out of sight for a while.
        pacer.forget()
        assertEquals("also after a look elsewhere", listOf("a:Now", "b:Now", "c:Now", "d:Now"), step(pacer, now + 60_000, works("c", now), works("d", now), works("b", now + 5_000), works("a", now + 9_000)))
    }

    @Test
    fun `an agent that asks stays where it is, and opens its question once no hand is near`() {
        fun step(pacer: BoardPacer, at: Long, held: Boolean, vararg entries: BoardEntry) = pacer.step(entries.toList(), at, held).rows.map { it.entry.thread.id + if (it.asks) "?" else "" }
        fun works(id: String) = BoardEntry(HomeThread("a", shell(id)), BoardSection.Now, ThreadStatus.Working)
        fun asks(id: String) = BoardEntry(HomeThread("a", shell(id)), BoardSection.Now, ThreadStatus.Approval)
        val pacer = BoardPacer()
        assertEquals(listOf("1", "2", "3"), step(pacer, 0, false, works("1"), works("2"), works("3")))
        assertEquals("a hand is there", listOf("1", "2", "3"), step(pacer, 1_000, true, asks("2"), works("1"), works("3")))
        assertEquals(listOf("1", "2?", "3"), step(pacer, 2_000, false, asks("2"), works("1"), works("3")))
        assertEquals("it stays open under the hand that answers", listOf("1", "2?", "3"), step(pacer, 3_000, true, works("1"), works("2"), works("3")))
        assertEquals(listOf("1", "2", "3"), step(pacer, 4_000, false, works("1"), works("2"), works("3")))
        // Whoever comes back to the page sees first who waits.
        step(pacer, 5_000, false, asks("3"), works("1"), works("2"))
        pacer.forget()
        assertEquals(listOf("3?", "1", "2"), step(pacer, 6_000, false, asks("3"), works("1"), works("2")))
        assertEquals("another computer answers later", listOf("3?", "4?", "1", "2", "5"), step(pacer, 6_500, false, asks("4"), asks("3"), works("5"), works("1"), works("2")))
        assertEquals("and there it stays", listOf("3", "4?", "1", "2", "5"), step(pacer, 7_000, false, asks("4"), works("1"), works("2"), works("3"), works("5")))
    }

    @Test
    fun `nothing moves under a finger, but the cards tell the truth`() {
        val pacer = BoardPacer()
        pacer.step(listOf(entry("1", BoardSection.Now), entry("2", BoardSection.Now)), 0, held = false)
        val next = listOf(entry("2", BoardSection.Now), entry("1", BoardSection.Finished), entry("new", BoardSection.Finished))
        assertEquals(listOf("1:Now!", "2:Now"), pacer.step(next, 60_000, held = true).places())
        val released = pacer.step(next, 61_000, held = false)
        assertEquals(listOf("1:Now!", "2:Now", "new:Finished"), released.places())
        assertEquals(61_950L, released.nextAt)
    }

    @Test
    fun `a turn that goes on right away never leaves its place`() {
        val pacer = BoardPacer()
        val working = listOf(entry("1", BoardSection.Now))
        pacer.step(working, 0, held = false)
        assertTrue(pacer.step(listOf(entry("1", BoardSection.Finished)), 5_000, held = false).rows.single().leaves)
        assertEquals(listOf("1:Now"), pacer.step(working, 5_400, held = false).places())
        // The next ending gets its own full moment.
        assertEquals(9_950L, pacer.step(listOf(entry("1", BoardSection.Finished)), 9_000, held = false).nextAt)
    }

    @Test
    fun `a flood comes in one go`() {
        val pacer = BoardPacer()
        pacer.step(List(5) { entry("$it", BoardSection.Now) }, 0, held = false)
        assertEquals(List(5) { "$it:Finished" }, pacer.step(List(5) { entry("$it", BoardSection.Finished) }, 100, held = false).places())
    }

    @Test
    fun `the end of a reply reads as plain words`() {
        assertEquals("Run the tests with npm test, then see the guide.", replyEnd("# Done\n\nI fixed it.\n\n- Run the **tests** with `npm test`, then see [the guide](https://x.y).\n\n```sh\nnpm test\n```\n\n| a | b |\n|---|---|"))
        assertEquals("", replyEnd("```\ncode\n```"))
        assertEquals("a_b stays, 2 * 3 too", replyEnd("a_b stays, 2 * 3 too"))
        // What stood on lines of its own stays apart.
        assertEquals("Two things you can decide. Top strip in the panels: it can go.", replyEnd("Done.\n\n## Two things you can decide\n**Top strip in the panels:** it can go."))
        assertEquals("Next. Top strip. It can go.", replyEnd("**Next**\n**Top strip**\nIt can go."))
        assertEquals("Still open: the date tests. Shall I commit? The guide, which I left alone", replyEnd("Still open:\n- the date tests\n- [ ] Shall I commit?\n1. The guide,\n   which I left alone"))
        assertEquals("One line that was wrapped.", replyEnd("> One line\n> that was wrapped."))
    }

    @Test
    fun `patterns, names and sums keep their characters`() {
        for (words in listOf(
            "I changed src/**/*.ts and lib/**/*.js", "**/*.ts, lib/**/*.js", "Look in src/**, lib/** or src/*.ts, lib/*.js", "Only *.ts,*.tsx and **/*.js",
            "MY__VAR__NAME is 2*3*4", "In foo/*/bar/*/baz", "See __init__.py",
        )) assertEquals(words, replyEnd(words))
        assertEquals("Renamed __init__ to __main__.", replyEnd("Renamed `__init__` to `__main__`."))
        assertEquals("Run a**b**c and [x](y) with `tick`", plainWords("Run **`a**b**c`** and `[x](y)` with `` `tick` ``"))
        assertEquals("Read \u0000123456789012\u0000 back", replyEnd("Read \u0000123456789012\u0000 back"))
        // Emphasis is still taken off.
        assertEquals("Yes/No, PRs, both, bold it, /clear in src/ gone", replyEnd("**Yes**/*No*, **PR**s, ***both***, **bold *it***, **/clear** in **src/** ~~gone~~"))
        assertEquals("这是重点内容", replyEnd("这是**重点**内容"))
    }

    @Test
    fun `an agent says itself what it is at`() {
        val now = 1_000_000_000L
        fun item(ordinal: Int, type: String, more: String, run: String = "r2") =
            WireJson.decodeFromString(TurnItem.serializer(), """{"id":"i$ordinal","threadId":"t","runId":"$run","ordinal":$ordinal,"type":"$type","status":"completed","updatedAt":"${java.time.Instant.ofEpochMilli(now)}"$more}""".replace(""""status":"completed",""", if ("status" in more) "" else """"status":"completed","""))
        fun said(ordinal: Int, text: String, run: String = "r2") = item(ordinal, "assistant_message", ""","text":"$text"""", run)
        fun runs(ordinal: Int, since: Long) = item(ordinal, "command_execution", ""","status":"in_progress","startedAt":"${java.time.Instant.ofEpochMilli(now - since)}","input":"npm test","description":"Run the tests of the shop"""")
        fun words(vararg items: TurnItem, active: Boolean = true) = ThreadState(
            runs = listOf(Run("r1", 1, "completed", requestedAt = 0), Run("r2", 2, if (active) "running" else "completed", requestedAt = 0, startedAt = 0)), items = items.toList(),
        ).ownWords(now)

        assertEquals("Now I'll run the tests", words(said(1, "The cart adds up again. Now I'll run the tests.")))
        assertEquals("without the folders, and no colon", "Let me look at Cart.kt", words(said(1, "Let me look at `src/shop/cart/Cart.kt`:")))
        assertEquals("a command that takes long says more", "Run the tests of the shop", words(said(1, "Let me check."), runs(2, since = 40_000)))
        assertEquals("a short one is over before anybody reads it", "Let me check", words(said(1, "Let me check."), runs(2, since = 3_000)))
        assertEquals("what it said since counts more", "Meanwhile I write the guide", words(runs(1, since = 40_000), said(2, "Meanwhile I write the guide.")))
        assertEquals("the turn before is over", null, words(said(1, "All done.", run = "r1")))
        assertEquals("nobody works", null, words(said(1, "All done."), active = false))
        assertEquals("only code", null, words(said(1, "```\\nx\\n```")))
    }
}

/** Those who work, put in order by hand. */
class WorkingOrderTest {
    private fun card(id: String) = BoardEntry(HomeThread("a", ThreadShell(id = id, projectId = "p", title = id, modelSelection = ModelSelection("codex", "m"), createdAt = 1)), BoardSection.Now, ThreadStatus.Working)
    private fun BoardPacer.see(ids: String, now: Long, placed: List<String> = emptyList()) = step(ids.split(" ").map(::card), now, held = false, placed = placed).rows.joinToString(" ") { it.entry.thread.id }

    @Test
    fun `they stand as the user has put them, and whoever joins comes last`() {
        val pacer = BoardPacer()
        assertEquals("1 2 3", pacer.see("1 2 3", 10_000))
        val placed = listOf("a:3", "a:1", "a:2")
        assertEquals("3 1 2", pacer.see("1 2 3", 11_000, placed))
        assertEquals("3 1 2 4", pacer.see("1 2 4 3", 12_000, placed))
        pacer.forget()
        assertEquals("also after another page", "3 1 2 4", pacer.see("1 2 4 3", 20_000, placed))
        assertEquals("and after a new start", "3 1 2", BoardPacer().see("1 2 3", 30_000, placed))
    }
}

/** The board and the list below it, as one page. */
class HomePacerTest {
    private val pacer = HomePacer<String> { it }
    private var turn = 1

    private fun card(id: String, section: BoardSection) = BoardEntry(HomeThread("a", ThreadShell(id = id, projectId = "p", title = id, modelSelection = ModelSelection("codex", "m"), createdAt = 1)), section, ThreadStatus.Ready)

    /** What stands where, the cards before the bar. */
    private fun step(cards: String, items: String, now: Long, held: Boolean = false): String {
        fun String.names() = split(" ").filter { it.isNotEmpty() }
        val step = pacer.step(cards.names().map { card(it, BoardSection.Now) }, items.names().map { "a:$it" }, turn, now, held)
        val all = step.cards.map { it.key } + step.items
        assertEquals("no thread stands there twice", all.distinct(), all)
        return step.cards.joinToString(" ") { it.key.drop(2) } + " | " + step.items.joinToString(" ") { it.drop(2) }
    }

    @Test
    fun `a thread that begins to work leaves the list as it comes to the top, and the other way round`() {
        assertEquals("w | a b c", step("w", "a b c", 10_000))
        assertEquals("the list has just moved", "w | b a c", step("w", "b a c", 11_000))
        // The list alone would wait for a while now.
        assertEquals("w b | a c", step("w b", "a c", 11_100))
        assertEquals("b | w a c", step("b", "w a c", 11_200))
    }

    @Test
    fun `under a hand everybody stays, and is still there once`() {
        step("w", "a b", 10_000)
        assertEquals("w | a b", step("a", "w b", 20_000, held = true))
        assertEquals("w | a b", step("", "a w b", 20_100, held = true))
        assertEquals("a | w b", step("a", "w b", 21_000))
    }

    @Test
    fun `an empty list under a hand takes nobody the board still shows`() {
        step("w", "", 10_000)
        assertEquals("w | ", step("", "w", 20_000, held = true))
        turn++
        assertEquals("the user did it, so it shows", " | w", step("", "w", 20_100, held = true))
    }
}

class ListPacerTest {
    private val pacer = ListPacer<String> { it.take(1) }
    private fun step(items: String, turn: Int, now: Long, held: Boolean = false) = pacer.step(items.split(" "), turn, now, held).let { it.items.joinToString(" ") to it.nextAt }

    @Test
    fun `rows go together, and not again for a while`() {
        assertEquals("a b c" to null, step("a b c", 1, 10_000))
        assertEquals("the first news is not kept waiting", "b a c" to null, step("b a c", 1, 11_000))
        assertEquals("what a row says is always new", "b a c1" to 13_500L, step("c1 b a", 1, 12_000))
        assertEquals("c2 a" to null, step("c2 a", 1, 13_500))
    }

    @Test
    fun `nothing moves near a hand but what it did itself`() {
        step("a b c", 1, 10_000)
        assertEquals("a1 b c" to null, step("d a1 c", 1, 20_000, held = true))
        assertEquals("the user settled b", "d a1 c" to null, step("d a1 c", 2, 20_100, held = true))
        assertEquals("and after it is gone", "e d a c" to null, step("e d a c", 2, 25_000))
    }
}
