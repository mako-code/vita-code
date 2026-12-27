package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnFoldsTest {
    private val hour = 3_600_000L
    private val began = 1_790_000_000_000L
    private var at = 0L

    private inner class Chat {
        val items = ArrayList<TurnItem>()
        val runs = ArrayList<Run>()
        private var run = ""

        fun turn(prompt: String?, status: String = "completed", ended: Long = began + runs.size * hour, change: (TurnItem) -> TurnItem = { it }) = apply {
            run = "r${runs.size + 1}"
            runs += Run(run, runs.size + 1L, status, requestedAt = began, startedAt = began, completedAt = ended.takeIf { status != "running" }, userMessageId = if (prompt != null) "mi${at + 1}" else "wake-$run")
            if (prompt != null) add("user_message") { change(it.copy(messageId = "m${it.id}", text = prompt, createdBy = "user", inputIntent = "turn_start")) }
        }
        fun add(type: String, status: String = "completed", change: (TurnItem) -> TurnItem = { it }) = apply { at++; items += change(TurnItem("i$at", type, "t", run, ordinal = at, status = status, startedAt = began + at, updatedAt = began + at)) }
        fun says(text: String, change: (TurnItem) -> TurnItem = { it }) = add("assistant_message") { change(it.copy(messageId = "m${it.id}", text = text)) }
        fun works(command: String = "true") = add("command_execution") { it.copy(input = workJson("\"$command\"")) }
        fun woken(by: String) = add("notification") { it.copy(summary = by, source = workJson("""{"kind":"subagent"}""")) }

        fun state() = ThreadState(sequence = 1, runs = runs.toList(), items = items.toList(), rows = items.map { TimelineRow(it.ordinal, "local", "t", it.id, it) })
        fun turns(state: ThreadState = state()) = turnsOf(buildThreadFeed(state), state, state.feedRun())
    }

    private fun Chat.folding(state: ThreadState = state()) = turns(state).filter { it.folds }.map { it.id }
    private fun three() = Chat().apply { repeat(3) { turn("Do $it").works().says("Did $it.") } }

    @Test fun `every turn that is over folds, but never the latest`() {
        assertEquals(listOf("r1", "r2"), three().folding())
        for (status in listOf("failed", "interrupted", "cancelled")) assertEquals(status, listOf("r1", "r2"), Chat().apply { turn("One").works().says("Yes."); turn("Two", status).works(); turn("Three").says("Yes.") }.folding())
        // Who began it does not matter either.
        assertEquals(listOf("r1", "r2"), Chat().apply { turn("One").says("Yes."); turn("Check the build") { it.copy(scheduledTaskId = "s") }.says("Green."); turn("Three").says("Yes.") }.folding())
        assertEquals("one turn alone stays", emptyList<String>(), Chat().apply { turn("One").works().says("Yes.") }.folding())
        assertEquals("entries without a run belong to none", emptyList<String>(), ThreadState(items = emptyList()).let { turnsOf(buildThreadFeed(it), it, null) })
    }

    @Test fun `what goes on, waits or has nothing to hide stays open`() {
        fun second(status: String = "completed", more: Chat.() -> Unit) = Chat().apply { turn("One").works().says("Yes."); turn("Two", status); more(); turn("Three").says("Yes.") }
        assertEquals(listOf("r1", "r2"), second { works().says("Yes.") }.folding())
        assertEquals("it runs", listOf("r1"), second("running") { works().says("Yes.") }.folding())
        assertEquals("it is still written", listOf("r1"), second { says("Yes") { it.copy(streaming = true) } }.folding())
        assertEquals("its agent goes on", listOf("r1"), second { add("subagent", "running").says("Started.") }.folding())
        assertEquals("a secret is asked for", listOf("r1"), second { add("secret_request") { it.copy(secretStatus = "pending") }.says("I need a key.") }.folding())
        assertEquals("only the question", listOf("r1"), second { }.folding())
        val asks = second { add("approval_request") { it.copy(requestId = "q") }.says("May I?") }
        assertEquals("it waits", listOf("r1"), asks.folding(asks.state().copy(requests = listOf(RuntimeRequest("q", "command", "pending", createdAt = 0)))))
        assertEquals("it was answered", listOf("r1", "r2"), asks.folding(asks.state().copy(requests = listOf(RuntimeRequest("q", "command", "resolved", createdAt = 0)))))
    }

    @Test fun `turns that said nothing go with the one before them, and the last answer stays`() {
        val chat = Chat().apply {
            turn("Look at everything").works().says("Three agents look at it.")
            turn(null).woken("Rows finished"); turn(null).woken("Bar finished").works()
            turn(null).woken("All finished").works().says("Everything holds.")
            turn("/compact").add("compaction")
            turn(null).woken("Late one finished")
        }
        val turns = chat.turns()
        assertEquals(listOf(listOf("r1", "r2", "r3"), listOf("r4"), listOf("r5"), listOf("r6")), turns.map { it.runs })
        assertEquals("the newest answer is what somebody comes back for", listOf("r1"), chat.folding())
        chat.turn("And now?").says("Now it is done.")
        assertEquals(listOf(listOf("r1", "r2", "r3"), listOf("r4", "r5", "r6"), listOf("r7")), chat.turns().map { it.runs })
        assertEquals("All finished", chat.turns()[1].woke)
        assertNull(chat.turns()[1].asked)
        // One that went wrong speaks for itself.
        assertEquals(listOf("r1", "r2"), Chat().apply { turn("One").says("Yes."); turn(null, "failed").woken("Rows finished").works(); turn("Three").says("Yes.") }.folding())
    }

    @Test fun `a turn whose beginning is not here yet stays open, unless the messages know it`() {
        val whole = Chat().apply { turn("The first one").works().says("Half of it.").says("All of it."); turn("Two").says("Yes.") }
        val state = whole.state()
        val part = state.copy(rows = state.rows.drop(2), historyCursor = "older")
        assertEquals(emptyList<String>(), whole.folding(part))
        val known = part.copy(messages = listOf(Message(state.rows[0].item.messageId!!, "user", "The first one", "r1", createdAt = 1, updatedAt = 1)))
        assertEquals("The first one", whole.turns(known).first { it.folds }.asked)
        assertEquals("its answer is still on the computer", emptyList<String>(), Chat().apply { turn("One").add("command_execution") { it.copy(deferredWork = DeferredWork("c", 4, 9)) }; turn("Two").says("Yes.") }.folding())
    }

    @Test fun `what was sent into a turn never stands for what was asked`() {
        fun Chat.steers(text: String) = add("user_message") { it.copy(messageId = "m${it.id}", text = text, createdBy = "user", inputIntent = "steer") }
        val whole = Chat().apply { turn("Make the list smooth").works().says("Half of it."); steers("Also run the tests").works().says("All of it."); turn("Two").says("Yes.") }
        val state = whole.state()
        assertEquals("Make the list smooth", whole.turns(state).first { it.folds }.asked)
        val steer = Message(state.rows[3].item.messageId!!, "user", "Also run the tests", "r1", createdAt = 2, updatedAt = 2)
        val part = state.copy(rows = state.rows.drop(2), historyCursor = "older", messages = listOf(steer))
        assertEquals("nobody knows yet what was asked", emptyList<String>(), whole.folding(part))
        val known = part.copy(messages = listOf(Message(state.rows[0].item.messageId!!, "user", "Make the list smooth", "r1", createdAt = 1, updatedAt = 1), steer))
        assertEquals("Make the list smooth", whole.turns(known).first { it.folds }.asked)
        // Another agent asked for it, and what the user sent into it first is known from the messages alone.
        val others = part.copy(messages = listOf(Message(state.rows[0].item.messageId!!, "user", "Make the list smooth", "r1", createdAt = 1, updatedAt = 1, createdBy = "agent"), Message("early", "user", "Without a library", "r1", createdAt = 2, updatedAt = 2, createdBy = "user"), steer))
        assertEquals("a word of the user is not what the other agent asked", emptyList<String>(), whole.folding(others))
        // A turn that nobody asked for is headed by the same words before and after the older ones load.
        val woken = Chat().apply { turn("One").says("Yes."); turn(null).woken("Rows finished").works(); steers("Also run the tests").says("All of it."); turn("Three").says("Yes.") }
        val late = woken.state().let { it.copy(rows = it.rows.drop(2), historyCursor = "older") }
        for (turns in listOf(woken.turns(), woken.turns(late))) {
            val second = turns.first { it.folds && it.id == "r2" }
            assertEquals("Rows finished", second.woke)
            assertNull("a later steer must not replace the notification in the heading", second.asked)
            assertTrue("the steer is still in the folded turn", woken.items.single { it.text == "Also run the tests" }.messageId in second.messages)
        }
    }

    @Test fun `an answer to a question never stands for what was asked`() {
        val whole = Chat().apply {
            turn("Make the list smooth").works()
            add("user_input_request") { it.copy(questionAnswer = workJson("""{"requestId":"q"}""")) }
            add("user_message") { it.copy(messageId = "async-answer:q", text = "The second one", createdBy = "user") }
            works().says("All of it."); turn("Two").says("Yes.")
        }
        val state = whole.state()
        val answer = Message("async-answer:q", "user", "The second one", "r1", createdAt = 2, updatedAt = 2)
        assertEquals(emptyList<String>(), whole.folding(state.copy(rows = state.rows.drop(2), historyCursor = "older", messages = listOf(answer))))
    }

    @Test fun `one entry stands for the whole turn, where it began`() {
        val chat = Chat().apply { turn("One").works().says("Yes."); turn("Two").works().says("Yes."); turn("Three").says("Yes.") }
        val state = chat.state(); val feed = buildThreadFeed(state); val turns = chat.turns(state)
        assertSame(feed, foldTurns(feed, turns, emptySet()))
        val folded = foldTurns(feed, turns, setOf("r1"))
        assertEquals(listOf("turn:r1"), folded.filterIsInstance<FeedEntry.Turn>().map { it.id })
        assertEquals(feed.filter { it.runId != "r1" }, folded.drop(1))
        val rows = presentThreadFeed(foldTurns(feed, turns, setOf("r1", "r2")), state.feedRun(), null, false, FeedDisplay())
        assertEquals(listOf("turn:r1", "turn:r2", "mi7", "mi8"), rows.map { it.id })
        // An agent that was resumed keeps its first place, in the middle of the turn before.
        val resumed = feed.toMutableList().also { list -> list.add(1, list.first { it.runId == "r2" && it is FeedEntry.Group }.also(list::remove)) }
        assertEquals(listOf("r1", "r1", "r1", "turn:r2"), foldTurns(resumed, turns, setOf("r2")).take(4).map { if (it is FeedEntry.Turn) it.id else it.runId })
    }

    private val late = began + 100 * 24 * hour
    private fun TurnFolder.on(turns: List<FeedTurn>, after: FoldTurns = FoldTurns.Hour, now: Long = late, vararg seen: String) = decide(turns, after, now) { seen.toSet() }

    @Test fun `each choice waits as long as it says`() {
        val turns = three().turns()
        val end = turns[1].endedAt
        fun folded(after: FoldTurns, passed: Long) = TurnFolder().on(turns, after, end + passed).size
        assertEquals(0, folded(FoldTurns.Never, 1000 * 24 * hour))
        assertEquals(2, folded(FoldTurns.Next, 0))
        assertEquals("the one before it ended an hour earlier", 1, folded(FoldTurns.Hour, hour - 1)); assertEquals(2, folded(FoldTurns.Hour, hour))
        assertEquals(0, folded(FoldTurns.Day, 22 * hour)); assertEquals(2, folded(FoldTurns.Day, 24 * hour))
        assertEquals(0, folded(FoldTurns.Week, 6 * 24 * hour)); assertEquals(2, folded(FoldTurns.Week, 7 * 24 * hour))
    }

    @Test fun `it is decided as the chat opens and as a turn begins, and never for what is in sight`() {
        val chat = three(); val folder = TurnFolder()
        val end = chat.turns()[1].endedAt
        assertEquals(setOf("r1"), folder.on(chat.turns(), now = end))
        assertEquals("an hour went by while somebody reads", setOf("r1"), folder.on(chat.turns(), now = late))
        chat.turn("Four").says("Yes.")
        assertEquals("the third is on the screen", setOf("r1", "r2"), folder.on(chat.turns(), FoldTurns.Hour, late, "r3"))
        assertEquals("it has been scrolled away, but nothing began", setOf("r1", "r2"), folder.on(chat.turns()))
        chat.turn("Five").says("Yes.")
        assertEquals(setOf("r1", "r2", "r3", "r4"), folder.on(chat.turns()))
        assertEquals("the next visit", setOf("r1", "r2", "r3", "r4"), TurnFolder().on(chat.turns()))
        assertEquals("a longer time was chosen", emptySet<String>(), folder.on(chat.turns(), FoldTurns.Never))
    }

    @Test fun `older turns that load come folded, and one that was seen open does not fold with them`() {
        val chat = Chat().apply { repeat(4) { turn("Do $it").works().says("Did $it.") } }
        val state = chat.state(); val folder = TurnFolder()
        // Of the second turn only the end is here.
        val part = state.copy(rows = state.rows.filter { it.item.runId!! >= "r2" }.drop(1), historyCursor = "older")
        assertEquals(setOf("r3"), folder.on(chat.turns(part)))
        assertEquals(setOf("r1", "r3"), folder.on(chat.turns(state)))
    }

    @Test fun `a row says what was asked and what came of it, without any marks`() {
        fun said(reply: String) = Chat().apply { turn("One").says(reply); turn("Two").says("Yes.") }.turns().first().said
        assertEquals("Fixed it. All 12 tests pass.", said("**Fixed it.** All `12` tests pass."))
        val long = " More about it follows here.".repeat(20)
        assertEquals("The list holds 120 Hz now, measured over 1,900 frames.", said("## Result\n\nThe list **holds** [120 Hz](https://example.com) now, measured over `1,900` frames.$long"))
        assertEquals("a mere word tells nothing", "Done. The list keeps its place.", said("Done. The list keeps its place.$long"))
        assertEquals("I changed two things: The list keeps its place.", said("I changed two things:\n\n- The list keeps its place.\n- Rows are prepared earlier.$long"))
        assertEquals("一覧の読み込みを直しました。スクロールしても位置が変わらず、画面の外にある行の高さが変わっても動きません。", said("一覧の読み込みを直しました。スクロールしても位置が変わらず、画面の外にある行の高さが変わっても動きません。" + "ほかの行もあとから読み込みます。".repeat(30)))
        assertEquals("val a = 1", said("```\nval a = 1\n```"))
        assertEquals("names keep their lines below", "snake_case_name and 2 * 3 stay as they are.", said("snake_case_name and 2 * 3 stay as they are."))
        assertNull(Chat().apply { turn("One", "failed").works(); turn("Two").says("Yes.") }.turns().first().said)
        fun asked(text: String) = Chat().apply { turn(text).says("Yes."); turn("Two").says("Yes.") }.turns().first().asked
        assertEquals("Make the list smooth. No new libraries.", asked("Make the **list** smooth.\nNo new `libraries`."))
        assertTrue(asked("word ".repeat(9_000))!!.length < 700)
        fun recapped(length: Int) = Chat().apply { turn("One").says("a".repeat(length)); turn("Two").says("Yes.") }.turns().first().wantsRecap
        assertFalse(recapped(ShortReply))
        assertTrue(recapped(ShortReply + 1))
    }

    @Test fun `folding a long conversation skips the old work and keeps the latest turn intact`() {
        val chat = Chat().apply { repeat(400) { turn("Question $it"); repeat(20) { step -> works("step $step") }; says("Answer $it. " + "It goes on for a while. ".repeat(40)) } }
        val state = chat.state()
        val latest = state.feedRun()
        val whole = buildThreadFeed(state)
        val shown = FeedCache()
        val folder = TurnFolder()
        fun folded(feed: List<FeedEntry>): List<FeedEntry> {
            val turns = turnsOf(feed, state, latest)
            return foldTurns(feed, turns, folder.on(turns))
        }
        fun present(feed: List<FeedEntry>) = presentThreadFeed(feed, latest, null, false, FeedDisplay(), shown)

        // Count visits, including the cost of finding the turns. On a shared runner two
        // short wall-clock measurements can be ordered by compiler work or scheduling.
        class Counted(private val entries: List<FeedEntry>) : AbstractList<FeedEntry>() {
            var reads = 0
            override val size get() = entries.size
            override fun get(index: Int): FeedEntry {
                reads++
                return entries[index]
            }
        }
        val expanded = Counted(whole)
        val open = present(expanded)
        val collapsed = Counted(whole)
        val reduced = folded(collapsed)
        val compact = Counted(reduced)
        val after = present(compact)
        assertEquals((1..399).map { "r$it" }, after.filterIsInstance<FeedEntry.Turn>().map { it.runId })
        assertEquals(whole.filter { it.runId == "r400" }, reduced.drop(399))
        assertEquals(open.filter { it.runId == "r400" }, after.filter { it.runId == "r400" })
        assertTrue(reduced.size * 2 < whole.size)
        val visits = collapsed.reads + compact.reads
        assertTrue("$visits visits folded, ${expanded.reads} open", visits < expanded.reads)

        if (System.getenv("VITA_MEASURE_FOLDING") == "1") {
            val samples = Array(2) { LongArray(41) }
            repeat(71) { round ->
                for (offset in 0..1) {
                    val mode = (round + offset) % 2
                    val start = System.nanoTime()
                    present(if (mode == 0) whole else folded(whole))
                    if (round >= 30) samples[mode][round - 30] = System.nanoTime() - start
                }
            }
            val (normal, less) = samples.map { it.sorted()[it.size / 2] / 1_000 }
            println("400 turns, ${state.rows.size} entries: $normal µs open, $less µs folded")
            assertTrue("$less µs folded, $normal µs open", less < normal)
        }
    }
    @Test
    fun `new are the answers since the last look, from the last question on, and none that was seen or went wrong`() {
        val chat = Chat().turn("One", ended = 100).says("First").turn("Two", ended = 200).says("Second").turn(null, ended = 300).woken("A test ended").says("It passed")
        val turns = chat.turns()
        fun new(visited: Long, known: String? = null) = turns.answeredSince(visited, known).map { it.reply }
        assertEquals("what stands before the last question was read by whoever asked", listOf("Second", "It passed"), new(0))
        assertEquals(listOf("It passed"), new(200)); assertEquals(emptyList<String>(), new(300))
        assertEquals("seen at the end of the chat", listOf("It passed"), new(0, known = "r2")); assertEquals(emptyList<String>(), new(0, known = "r3"))
        assertEquals("a turn nobody here knows says nothing", 2, new(0, known = "gone").size)
        assertEquals(emptyList<FeedTurn>(), Chat().turn("One", status = "failed", ended = 100).says("Half").turns().answeredSince(0, null))
        assertEquals(emptyList<FeedTurn>(), Chat().turn("One", status = "running").says("Half").turns().answeredSince(0, null))
        assertEquals("the answer is known by its message", chat.items.last { it.text == "Second" }.messageId, turns[1].answer)
    }
}
