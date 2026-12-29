package dev.mako.vita.code.thread

import android.app.Application
import android.content.ClipboardManager
import android.provider.Settings
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.HistoryLoad
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.FoldTurns
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.MessageAttribution
import dev.mako.vita.protocol.ThreadState
import java.lang.management.ManagementFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val First = "The chats list stutters when I scroll fast. Find out why and make it smooth. No new libraries."
private const val Second = "Does that hold for a chat with two thousand rows as well?"
/** The line of the work in the second turn. */
private const val Work = "Worked for 43s"
private const val Third = "Subagent Menus and rows finished"

private fun ThreadStage.gone(words: String): Boolean {
    val end = System.currentTimeMillis() + 10_000
    while (words in words()) if (System.currentTimeMillis() > end) return false else turn(30)
    return true
}

private fun ThreadStage.top(words: String) = places(words).last().top

/** Up to the first turn of the chat. */
private fun ThreadStage.toStart() = repeat(4) { scroll(-3_000f) }

/** A chat whose finished turns are rows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldedTurnsTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    /** All in one, because Compose draws only for the first test of a process. */
    @Test fun `finished turns are the contents of a chat, and each opens in its place`() = with(stage) {
        `older turns are rows and the latest is open`()
        `a row opens and closes without anything above it moving`()
        `its menu copies the answer and opens all of them`()
        `whoever comes back finds it as it was`()
        `every way into a turn opens it first`()
        `earlier turns come in folded above whoever reads`()
        `without folding everything is as it was before`()
        `nothing folds under the eyes of somebody who reads`()
    }

    private fun ThreadStage.`older turns are rows and the latest is open`() {
        recaps("r1" to "Found the cause of the stutter and fixed it.")
        show(Script.shell(), days().state())
        assertTrue("${words()}", sees("Good. Commit all of it"))
        assertTrue("${words()}", sees("Try again, the disk was full"))
        assertTrue("the latest answer is there", words().any { "Nothing is pushed." in it })
        assertEquals("the work of the latest turn alone", 1, words().count { it.startsWith("Worked for") })
        toStart()
        assertTrue("without its marks: ${words()}", sees(First))
        assertTrue("a summary that was kept stands before the answer: ${words()}", "Found the cause of the stutter and fixed it." in words())
        assertFalse(words().any { it.startsWith("A fast fling") })
        val short = "Yes. With 2,000 rows it drops 2 frames out of 1,900, both while the first picture loads."
        assertFalse("an answer waits until somebody asks for it: ${words()}", short in words())
        assertTrue("nobody asked for it", Third in words())
        assertTrue("Failed before it answered" in words()); assertTrue("Stopped before it answered" in words())
        val (said, state, touch) = told(Second)
        assertTrue("how it ended comes with what was asked: $said", say(R.string.thread_done) in said)
        assertEquals("Folded", state); assertEquals("Unfold", touch)
        // The preview opens in the row, and the turn stays folded.
        val row = checkNotNull(host.requestMap).model.view.value.lines.filterIsInstance<Line.Turn>().single { it.turn.id == "r2" }
        checkNotNull(host.requestMap).model.toggleLine(row.key); turn(900)
        assertTrue("${words()}", sees(short)); assertEquals("Folded", told(Second).second)
        tap(say(R.string.thread_detail_hide_preview))
        assertTrue("it is put away again", gone(short))
    }

    /** Rows below [below] go one way and never at once, and [above] stays. */
    private fun ThreadStage.glides(what: String, above: String, below: String, act: () -> Unit) {
        val rest = top(above)
        act()
        val tops = ArrayList<Float>()
        repeat(130) { frame(); assertEquals("$what: “$above” in picture $it", rest, top(above), 0.6f); places(below).lastOrNull()?.let { place -> tops += place.top } }
        val steps = tops.zipWithNext { a, b -> b - a }.filter { kotlin.math.abs(it) > 0.6f }
        assertTrue("$what: it made room, $tops", steps.size > 6)
        assertTrue("$what: one way, $tops", steps.all { it > 0 } || steps.all { it < 0 })
        assertTrue("$what: never at once, $tops", steps.maxOf { kotlin.math.abs(it) } < 160 && steps.first().let { kotlin.math.abs(it) } < 60)
    }

    private fun ThreadStage.`a row opens and closes without anything above it moving`() {
        val began = top(Second)
        glides("unfold", First, Third) { tap(Second, wait = 0) }
        assertTrue("its question, its work and its answer: ${words()}", (Work in words()))
        assertEquals("its neighbours stay rows", "Folded", told(First).second)
        assertTrue(say(R.string.thread_turn_fold) in words())
        glides("fold", First, Third) { tap(say(R.string.thread_turn_fold), wait = 0) }
        assertEquals("Folded", told(Second).second); assertEquals(began, top(Second), 1f)
        assertFalse((Work in words()))
    }

    private fun ThreadStage.`its menu copies the answer and opens all of them`() {
        tap(Second, long = true)
        tap(say(R.string.thread_copy_answer), wait = 1_500)
        assertTrue(graph.context.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.startsWith("Yes. With 2,000 rows"))
        if (host.menus.isOpen) goBack()
        val place = top(Second)
        tap(Second, long = true)
        tap(say(R.string.thread_turns_unfold_all), wait = 1_500)
        assertTrue("${words()}", (Work in words()))
        assertEquals("what was held stays under the finger", place, places(say(R.string.thread_turn_fold)).minOf { kotlin.math.abs(it.top - place) } + place, 60f)
        tap(say(R.string.thread_turn_fold), long = true)
        tap(say(R.string.thread_turns_fold_all), wait = 1_500)
        assertFalse((Work in words()))
        assertEquals("Folded", told(Second).second)
    }

    private fun ThreadStage.`whoever comes back finds it as it was`() {
        show(Script.shell(), days().state()); toStart(); assertTrue(sees(Second))
        tap(Second)
        // A new visit to the same chat, from the first picture on.
        val view = FeedModel(host).view.value
        val turns = view.lines.filterIsInstance<Line.Turn>()
        assertEquals("only the one that was opened by hand", listOf("r2"), turns.filter { it.open }.map { it.turn.id })
        assertTrue(turns.count { !it.open } >= 5)
        assertEquals(listOf(true, true), turns.first().place.let { listOf(it.first, it.last) })
        tap(say(R.string.thread_turn_fold))
        assertTrue(FeedModel(host).view.value.lines.filterIsInstance<Line.Turn>().none { it.open })
    }

    private fun ThreadStage.jump(entry: String) = OpenChat.of(host.key)!!.jump(entry)

    private fun ThreadStage.`every way into a turn opens it first`() {
        val script = days(); val state = script.state()
        show(Script.shell(), state)
        fun item(what: (dev.mako.vita.protocol.TurnItem) -> Boolean) = state.items.first(what)
        // A link, a search and a picture all lead to an entry.
        jump(item { it.text?.startsWith("Yes. With 2,000") == true }.messageId!!)
        assertTrue("an answer: ${words()}", sees("Yes. With 2,000 rows it drops 2 frames out of 1,900, both while the first picture loads.")); turn(900)
        assertTrue("its turn is open around it: ${words()}", Work in words()); assertEquals("and no other", "Folded", told(Third).second)
        jump(item { it.description == "Find where rows are made" }.id)
        assertTrue("a step inside of its work: ${words()}", sees("Find where rows are made")); turn(900)
        val opened = FeedModel(host).view.value.lines.filterIsInstance<Line.Turn>().filter { it.open }
        assertEquals("what a jump opened folds with the next visit", emptyList<String>(), opened.map { it.turn.id })

        // Words that are only on this phone.
        show(Script.shell(), state)
        val model = FeedModel(host); val find = FindState(host, model).apply { start(); query = "first picture loads" }
        val scope = CoroutineScope(Dispatchers.Default)
        // Asked while there is only what the chat showed the last time.
        scope.launch { model.view.first { it.loaded }; find.go(0) }
        scope.launch { delay(300); model.run(graph.context, colors) }
        val end = System.currentTimeMillis() + 15_000
        while (find.marks.isEmpty() && System.currentTimeMillis() < end) turn(30)
        assertEquals(1, find.total); assertEquals("the hit is marked in its open turn", 1, find.marks.size)
        assertTrue(model.view.value.lines.filterIsInstance<Line.Turn>().single { it.open }.turn.id == "r2")
        scope.cancel()

        // What the user had asked, for the words at the upper edge.
        val view = model.view.value
        val answer = view.lines.indexOfFirst { it is Line.Block && "2,000 rows" in it.block.plainText }
        assertTrue(view.askedBefore(answer) is Line.Sent)
        val woken = view.lines.indexOfFirst { (it as? Line.Turn)?.turn?.id == "r3" }
        assertEquals("a row says itself what it is about", null, view.askedBefore(woken))
        val begins = view.lines.indexOfFirst { (it as? Line.Turn)?.open == true }
        assertEquals("nor does the beginning of an open turn answer the one before it", null, view.askedBefore(begins))
        val last = view.lines.indexOfLast { it is Line.Block }
        assertTrue(view.askedBefore(last) is Line.Sent)
    }

    private fun ThreadStage.`earlier turns come in folded above whoever reads`() {
        val whole = days().state()
        fun from(run: String, more: Boolean) = whole.copy(rows = whole.rows.filter { it.item.runId!! >= run }, items = whole.items.filter { it.runId!! >= run }, historyCursor = "older".takeIf { more }, partial = more)
        show(Script.shell(), from("r5", more = true)); toStart()
        val held = "Try again, the disk was full"
        assertTrue("${words()}", sees(held)); assertEquals("Folded", told(held).second)
        val place = top(held)
        state(from("r1", more = false), wait = 0)
        val tops = List(60) { frame(); top(held) }
        assertTrue("it stays where it is, $place: $tops", tops.all { kotlin.math.abs(it - place) < 2f })
        toStart(); assertTrue("${words()}", sees(First))
        assertEquals("Folded", told(First).second); assertFalse(Work in words())
    }

    private fun ThreadStage.`without folding everything is as it was before`() {
        graph.prefs[DevicePrefs.foldTurns] = FoldTurns.Never
        recaps("r2" to "It holds for long chats, too.")
        show(Script.shell(), days().state()); toStart()
        assertTrue("${words()}", sees(First))
        assertFalse(say(R.string.thread_turn_fold) in words())
        scroll(700f)
        assertTrue("the summary keeps its old place: ${words()}", sees("It holds for long chats, too."))
        // And with folding it is not said twice in a turn that is open.
        graph.prefs[DevicePrefs.foldTurns] = FoldTurns.Hour
        recaps("r2" to "It holds for long chats, too.")
        show(Script.shell(), days().state()); toStart(); assertTrue(sees("It holds for long chats, too."))
        tap(Second)
        assertTrue(gone("It holds for long chats, too.")); assertTrue(words().any { it.startsWith("Worked for") })
        // Turns of this hour stay.
        show(Script.shell(), Script().apply { repeat(3) { turn("Question $it"); ran("true"); say("Answer $it."); done() } }.state())
        assertTrue(sees("Answer 2."))
        assertEquals(words().toString(), 3, words().count { it.startsWith("Worked for") })
        toStart()
        assertTrue(sees("Question 0"))
        assertTrue(sees("Answer 0."))
        assertTrue("the first question is still open", told("Question 0").second != "Folded")
    }

    private fun ThreadStage.`nothing folds under the eyes of somebody who reads`() {
        graph.prefs[DevicePrefs.foldTurns] = FoldTurns.Next
        val long = "It goes on for some lines, so that a few of them fill the page. ".repeat(6)
        fun chat(turns: Int) = Script(System.currentTimeMillis() - 3 * Day).apply { repeat(turns) { turn("Question $it"); ran("true $it"); say("Answer $it. $long"); done() } }
        val now = chat(14).state()
        // The first time nothing has ended yet: everything is open.
        begin(Script.shell(), now.copy(runs = now.runs.map { it.copy(status = "running", completedAt = null) }), ThreadPhase.Live); turn(1_500)
        scroll(-3_500f)
        val held = words().filter { it.startsWith("Answer ") }.let { it[it.size / 2] }
        state(now, wait = 0)
        val place = top(held)
        repeat(60) { frame(); assertEquals("they are over, and nothing begins", place, top(held), 0.6f) }
        val next = chat(15).state()
        state(next, wait = 0)
        repeat(90) { frame(); assertEquals("a turn begins", place, top(held), 0.6f) }
        turn(600)
        assertTrue("it is still there", held in words())
        toStart()
        assertTrue("those out of sight are rows now: ${words()}", sees("Question 0")); assertEquals("Folded", told("Question 0").second)
    }
}

/** With animations off a turn stands open at once. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FoldedTurnsStillTest {
    @Test fun `without animations it is there at once`() {
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val stage = ThreadStage()
        try {
            with(stage) {
                show(Script.shell(), days().state()); toStart(); assertTrue(sees(Second))
                val rest = top(First)
                tap(Second, wait = 0)
                val tops = List(60) { frame(); assertEquals(rest, top(First), 0.6f); top(Third) }
                assertTrue("no way between: $tops", tops.map { it.toInt() }.distinct().size <= 3 && tops.drop(12).distinct().size == 1)
            }
        } finally { stage.end() }
    }
}

/** Works out the lines of a state right here, as [FeedModel.run] does it in the background. */
private fun FeedModel.buildForTest(): (ThreadState) -> FeedView = kotlinx.coroutines.runBlocking {
    val around = FeedModel::class.java.getDeclaredMethod("around").apply { isAccessible = true }.invoke(this@buildForTest) as Flow<*>
    val now = around.first()!!
    val build = FeedModel::class.java.declaredMethods.single { it.name == "build" }.apply { isAccessible = true };
    { state -> build.invoke(this@buildForTest, state, opened.value, emptyMap<String, Boolean>(), now, HistoryLoad(), ThreadPhase.Live) as FeedView }
}

/** Build the same feed again as the computer supplies updates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
class FoldedTurnsCostTest {
    @Test fun `a prompt gets its task attribution even if the words do not change`() {
        val stage = ThreadStage()
        try {
            val state = Script().apply { turn("Check the build") }.state()
            stage.begin(Script.shell(), state, ThreadPhase.Live)
            val build = FeedModel(stage.host).buildForTest()
            fun prompt(input: ThreadState) = build(input).lines.filterIsInstance<Line.Sent>().single()
            val original = prompt(state)
            val item = state.items.single().copy(scheduledTaskId = "nightly")
            val updated = prompt(state.copy(items = listOf(item), rows = listOf(state.rows.single().copy(item = item))))
            assertEquals(original.key, updated.key)
            assertEquals(MessageAttribution.Automation, updated.attribution)
            assertEquals("nightly", updated.taskId)
            assertEquals(original, prompt(state))
        } finally { stage.end() }
    }

    @Test fun `unchanged words pick up final status, image sizes and actions for an older reply`() {
        val stage = ThreadStage()
        try {
            val start = System.currentTimeMillis() - 60_000
            val sizes = mapOf("a.png" to MediaSize(300, 240))
            fun chat(streaming: Boolean, more: Boolean = false) = Script(start).apply {
                turn("Preview")
                say("The picture\n\n![Sample](a.png)", streaming, if (streaming) null else sizes)
                if (!streaming) done()
                if (more) { turn("Describe it"); say("A blue square"); done() }
            }.state()
            val active = chat(streaming = true)
            stage.begin(Script.shell(), active, ThreadPhase.Live)
            val build = FeedModel(stage.host).buildForTest()
            val first = build(active)
            val done = build(chat(streaming = false))
            assertEquals(false, first.reply?.done)
            assertEquals(true, done.reply?.done)
            assertNull(first.lines.filterIsInstance<Line.Pictures>().single().sizes)
            assertEquals(sizes, done.lines.filterIsInstance<Line.Pictures>().single().sizes)
            assertFalse(done.lines.filterIsInstance<Line.Block>().first().offers)
            val more = build(chat(streaming = false, more = true))
            val blocks = more.lines.filterIsInstance<Line.Block>()
            assertTrue(blocks.first().offers)
            assertFalse(blocks.last().offers)
            assertEquals(sizes, more.lines.filterIsInstance<Line.Pictures>().single().sizes)
            // Look up old snapshots after the second turn arrived and then disappeared again.
            val back = build(chat(streaming = false))
            for (view in listOf(first, done, more, back)) {
                view.lines.forEachIndexed { index, line -> assertEquals(index, view.indexOf(line.key)) }
            }
            assertNull(back.indexOf(blocks.last().key))
        } finally { stage.end() }
    }

    @Test fun `folding history keeps old replies out of layout and reduces allocations as new text arrives`() {
        val stage = ThreadStage()
        try {
            val answer = (1..12).joinToString("\n\n") { "## Part $it\n\nThe list **keeps** its place while `rows` above it [change](https://example.com) their height, and nobody waits for it.\n\n- One\n- Two" }
            val script = Script(System.currentTimeMillis() - 9 * Day).apply { repeat(300) { at -> turn("Question **$at**"); repeat(6) { ran("step $at $it") }; say("Answer $at. $answer"); done() }; turn("The newest"); say("It begins", streaming = true) }
            val state = script.state()
            val last = state.items.last().copy(text = "It begins and goes on")
            val next = state.copy(items = state.items.dropLast(1) + last, rows = state.rows.dropLast(1) + state.rows.last().copy(item = last))
            // The test runner can be paused for another worker at any point. Count only this thread's work.
            val threads = ManagementFactory.getThreadMXBean() as com.sun.management.ThreadMXBean
            fun bytes() = threads.currentThreadAllocatedBytes
            fun costs(after: FoldTurns): Pair<Long, Long> {
                stage.graph.prefs[DevicePrefs.foldTurns] = after
                stage.begin(Script.shell(), state.copy(sequence = -1, rows = emptyList(), items = emptyList(), runs = emptyList()), ThreadPhase.Live)
                val build = FeedModel(stage.host).buildForTest()
                val start = bytes()
                val first = build(state)
                val opened = bytes()
                val updated = build(next)
                val end = bytes()
                val folded = after == FoldTurns.Hour
                if (folded) {
                    val ids = updated.lines.filterIsInstance<Line.Turn>().mapTo(HashSet()) { it.turn.id }
                    assertSame("reopening a folded history keeps its index", updated, updated.folding(ids))
                    assertSame("syncing identical rows preserves the list", updated.lines, build(next).lines)
                }
                for (view in listOf(first, updated)) {
                    assertEquals(if (folded) 300 else 0, view.lines.count { it is Line.Turn && !it.open })
                    val replies = view.lines.filterIsInstance<Line.Block>().map { it.messageId }.toSet()
                    assertEquals(if (folded) 1 else 301, replies.size)
                    assertEquals(view.lines.lastIndex, view.indexOf(view.lines.last().key))
                }
                assertEquals("It begins", first.reply?.text)
                assertEquals(last.text, updated.reply?.text)
                return (opened - start) to (end - opened)
            }
            costs(FoldTurns.Never)
            costs(FoldTurns.Hour)
            val (coldOpen, warmOpen) = costs(FoldTurns.Never)
            val (coldFolded, warmFolded) = costs(FoldTurns.Hour)
            assertTrue("$coldFolded bytes folded, $coldOpen open", coldFolded in 1 until coldOpen / 2)
            assertTrue("$warmFolded bytes folded, $warmOpen open", warmFolded in 1 until warmOpen)
        } finally { stage.end() }
    }
}
