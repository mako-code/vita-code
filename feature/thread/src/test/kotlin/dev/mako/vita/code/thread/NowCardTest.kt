package dev.mako.vita.code.thread

import dev.mako.vita.code.data.NoSmart
import dev.mako.vita.code.data.Smart
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.protocol.BackgroundTask
import dev.mako.vita.protocol.ProgressLine
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.taskList
import kotlinx.coroutines.flow.StateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What goes on now, on a page without the bar of the app: it stands over the box there too, and Back takes it away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowCardTest {
    private val stage by lazy { ThreadStage() }

    @After fun close() = stage.end()

    @Test
    fun `the last line leads to all that goes on, and back`() = with(stage) {
        val script = Script().apply {
            turn("Make it smooth"); say("I look for the cause.")
            agent("Rounding of totals", "Runs the tests of the checkout"); agent("Translations", null)
            read("/Users/me/Dev/pocket/ThreadList.kt", "running")
        }
        show(Script.shell(), script.state())
        val line = "Reading ThreadList.kt"
        assertTrue("${words()}", sees(line))
        tap(line, wait = 0); assertTrue("${words()}", sees("Now")); turn(900); shot("now-alone")
        assertTrue("${words()}", sees("Runs the tests of the checkout"))
        val (description, _, action) = told("Rounding of totals")
        assertEquals(1, description.count { "Rounding of totals" in it })
        assertEquals(1, description.count { "Runs the tests of the checkout" in it })
        assertEquals(say(R.string.thread_open_this_agents_thread), action)
        val (name, status) = told("Translations")
        assertEquals(1, name.count { "Translations" in it })
        assertEquals(say(R.string.thread_working), status)
        goBack(); assertFalse("${words()}", "Now" in words()); assertTrue(line in words())

        // Work that runs on after the turn leads there as well.
        show(Script.shell(listOf(BackgroundTask("b", command = "tools/measure.sh pixel --every 5", description = "Measure scrolling"))), Script().apply { turn("Measure it"); say("It runs."); done() }.state())
        assertTrue("${words()}", sees("Measure scrolling"))
        tap("Measure scrolling"); assertTrue("${words()}", sees("Now"))
    }

    @Test
    fun `the plan belongs to its request, stays live without a helper and survives the next turn`() = with(stage) {
        val script = Script().apply {
            turn("Prepare search")
            plan("Index chats" to "completed", "Match words" to "running", "Check results" to "pending")
            read("/project/Search.kt", "running")
        }
        show(Script.shell(), script.state().copy(providerSessions = emptyList()))
        val first = say(R.string.thread_of_done, 1, 3)
        assertTrue("${words()}", sees(first))
        assertFalse(words().toString(), words().any { it.startsWith("Starting") })
        assertTrue(places(first).first().top > places("Prepare search").first().top)
        shot("steps-conversation")
        tap(first)
        assertTrue(host.stepsCard.shown)
        assertTrue("${words()}", sees("Check results"))
        val dockTop = places(say(R.string.thread_detail_current_step)).maxOf { it.top }
        assertTrue("Checklist ${places("Check results")} above composer at $dockTop",
            places("Check results").any { it.height > 0 && it.bottom <= dockTop })
        shot("steps-direct")
        script.plan("Index chats" to "completed", "Match words" to "completed", "Check results" to "running")
        state(script.state())
        assertTrue("${words()}", sees(say(R.string.thread_of_done, 2, 3)))
        goBack()
        assertFalse(host.stepsCard.shown)
        tap("Reading Search.kt")
        assertTrue(host.nowCard.shown)
        shot("steps-now")
        tap(say(R.string.thread_of_done, 2, 3))
        assertEquals(1, host.nowCard.level)
        goBack()
        assertTrue(host.nowCard.shown)
        assertEquals(0, host.nowCard.level)
        goBack()

        script.plan("Index chats" to "completed", "Match words" to "completed", "Check results" to "completed")
        script.done()
        script.turn("Publish")
        script.plan("Confirm tag" to "running")
        state(script.state())
        val finished = say(R.string.thread_of_done, 3, 3)
        assertTrue("${words()}", sees(finished))
        tap(finished)
        assertTrue("${words()}", sees("Index chats"))
        assertTrue("${words()}", sees("Match words"))
        assertEquals("r1", host.stepsRun)
        assertTrue("The checklist belongs to an earlier request", sees("Earlier steps"))
        goBack()
        val menu = "Smooth chats list"
        val steps = say(R.string.thread_steps)
        tap(menu)
        assertTrue(placeInPane(menu, steps).height > 0)
        tap(steps, pane = menu)
        assertFalse("The header has its own panel", host.stepsCard.shown)
        assertTrue(placeInPane(steps, "Confirm tag").height > 0)
        shot("steps-header")
        goBack()
        goBack()

        // In the absence of a summary or running tool the story already describes the step.
        // Look up a single occurrence inside Now, independent of the text in the composer.
        tap("Confirm tag")
        val now = say(R.string.thread_now)
        assertTrue(placeInPane(now, "Confirm tag").height > 0)
        script.done()
        script.turn("Describe the changes")
        script.read("/project/Notes.md", "running")
        state(script.state())
        assertTrue(placeInPane(now, "Reading Notes.md").height > 0)
        assertTrue("The new request has no plan of its own", placesInPane(now, steps).isEmpty())
        goBack()
        assertTrue("The earlier plan stays in chat", sees(say(R.string.thread_of_done, 0, 1)))
        script.done()
        state(script.state())
        tap(menu)
        assertTrue("A completed follow-up still has no plan", placeInPane(menu, "Earlier steps").height > 0)
        assertTrue("A previous checklist cannot open an empty Now card", placesInPane(menu, now).isEmpty())
    }

    @Test
    fun `reading a short visible reply does not cost another Back press`() = with(stage) {
        val script = Script().apply { turn("Check the changelog"); read("/project/Notes.md", "running") }
        show(Script.shell(), script.state())
        tap("Reading Notes.md")
        val reply = "The keyboard fix is in the changelog."
        script.say(reply)
        script.done()
        state(script.state())
        val map = requireNotNull(host.requestMap)
        val first = map.model.view.value.lines.first { it is Line.Block }.key
        val before = map.scroll.list.layoutInfo.visibleItemsInfo.first { it.key == first }
        assertTrue(before.offset >= 0)
        tap(reply, pane = say(R.string.thread_now))
        assertFalse(host.nowCard.shown)
        assertTrue(places(reply).any { it.height > 0 })
        assertFalse("There is nowhere else to return to", map.canReturn)
    }

    @Test
    fun `Now shows the reply to work that just ended and takes the reader there`() = with(stage) {
        val script = Script().apply {
            turn("Check the changelog")
            ran("./gradlew check", ms = 156_000)
            read("/project/Notes.md", "running")
        }
        show(Script.shell(), script.state())
        val now = say(R.string.thread_now)
        val reply = "The keyboard fix is in the changelog."
        tap("Reading Notes.md")
        assertTrue(host.nowCard.shown)
        val answer = reply + (1..48).joinToString("") { "\n\nCheck $it also passed." }
        script.say(answer)
        script.done()
        state(script.state())
        val map = requireNotNull(host.requestMap)
        map.scroll.toEnd()
        turn(1_200)
        val start = map.model.view.value.lines.first { it is Line.Block }.key
        fun firstLineVisible() = map.scroll.list.layoutInfo.visibleItemsInfo.any { it.key == start }
        assertFalse("The reader is at the end of the long reply", firstLineVisible())
        assertTrue("${words()}", placesInPane(now, say(R.string.thread_completed_2)).any { it.height > 0 })
        assertTrue(placeInPane(now, reply).height > 0)
        // 158.71 s rounds up in the conversation. The timer in Now must agree.
        assertTrue("Use the same duration as the chat", placesInPane(now, "2m 39s").any { it.height > 0 })
        shot("now-reply-ready")
        assertTrue(placesInPane(now, say(R.string.thread_nothing_goes_on)).isEmpty())
        tap(reply, pane = now)
        assertFalse(host.nowCard.shown)
        assertTrue("The beginning of the reply is visible", firstLineVisible())
        assertTrue("Back can still return to the bottom", map.canReturn)
        assertTrue(places(reply).any { it.height > 0 })

        host.openNow()
        turn(900)
        assertTrue("A new visit must not replay old work", placesInPane(now, reply).isEmpty())
        assertTrue(placesInPane(now, say(R.string.thread_completed_2)).isEmpty())
    }

    @Test
    fun `Now distinguishes a lost connection, stopped work and a failed follow up`() = with(stage) {
        val script = Script().apply { turn("Inspect"); read("/project/Notes.md", "running") }
        show(Script.shell(), script.state())
        val now = say(R.string.thread_now)
        tap("Reading Notes.md")
        state(script.state().copy(live = false))
        assertTrue(placesInPane(now, say(R.string.thread_completed_2)).isEmpty())
        state(script.state())
        script.done(status = "interrupted")
        state(script.state())
        assertTrue("${words()}", placesInPane(now, say(R.string.thread_stopped)).any { it.height > 0 })
        script.turn("Another check")
        script.read("/project/Build.kt", "running")
        state(script.state())
        assertTrue(placesInPane(now, say(R.string.thread_stopped)).isEmpty())
        assertTrue(placeInPane(now, "Reading Build.kt").height > 0)
        script.done(status = "failed")
        state(script.state())
        assertTrue("${words()}", placesInPane(now, say(R.string.thread_failed)).any { it.height > 0 })
        assertTrue(placesInPane(now, say(R.string.thread_completed_2)).isEmpty())
    }

    @Test
    fun `reading above a running summary shows it in the dock and Now ahead of older progress`() = with(stage) {
        val began = System.currentTimeMillis() - 60_000
        fun snapshot(status: String) = Script(began).apply {
            turn("Check the release")
            say((1..48).joinToString("\n\n") { "Check $it passed." })
            summedUp(148_000, null, status)
            told("Build finished", kind = "background")
        }.state()
        val helper = ProgressLine("Checking the signature", "Signing")
        val probe = object : Smart by NoSmart {
            override fun progress(thread: ThreadKey, runId: String?) = helper
        }
        graph.javaClass.getDeclaredField("smart").apply { isAccessible = true }.set(graph, probe)
        show(Script.shell(), snapshot("running"))
        val summary = say(R.string.thread_summary_active)
        assertTrue("The running summary takes priority over the helper", waitFor { host.doing?.text == summary })
        scroll(-1_500f)
        assertTrue(requireNotNull(host.requestMap).scroll.offersEnd)
        assertTrue("${words()}", sees(summary))

        host.openNow()
        turn(900)
        val now = say(R.string.thread_now)
        assertTrue(placeInPane(now, summary).height > 0)
        assertTrue(placesInPane(now, helper.current).isEmpty())

        state(snapshot("completed"), wait = 0)
        assertTrue("The same run returns to its progress line", waitFor {
            host.doing?.text == helper.short && placesInPane(now, helper.current).any { it.height > 0 }
        })
        assertTrue(placesInPane(now, summary).isEmpty())
    }

    @Test
    fun `a step change moves the previous summary into history without waiting for another one`() = with(stage) {
        val script = Script().apply {
            turn("Check the release")
            plan("Verify release" to "running", "Check TalkBack" to "pending")
            read("/project/App.kt", "running")
        }
        val original = script.state().taskList()!!.position
        val probe = object : Smart by NoSmart {
            override fun progress(thread: ThreadKey, runId: String?) =
                ProgressLine("Checking the signature", "Signing", original)
            override fun earlierProgress(thread: ThreadKey, runId: String) = listOf("Built the app", "Read the changes")
        }
        graph.javaClass.getDeclaredField("smart").apply { isAccessible = true }.set(graph, probe)
        show(Script.shell(), script.state())
        assertEquals("Signing", host.doing?.text)
        tap("Reading App.kt")
        val now = say(R.string.thread_now)
        assertTrue(placeInPane(now, "Checking the signature").top < placeInPane(now, "Built the app").top)
        script.plan("Verify release" to "completed", "Check TalkBack" to "running")
        state(script.state())
        assertEquals("Check TalkBack", host.doing?.text)
        assertTrue(placeInPane(now, "Check TalkBack").top < placeInPane(now, "Checking the signature").top)
        assertTrue(placeInPane(now, "Checking the signature").top < placeInPane(now, "Built the app").top)
        assertTrue(placeInPane(now, "Built the app").top < placeInPane(now, "Read the changes").top)
        shot("progress-current-and-history")
        script.plan("Verify release" to "running", "Check TalkBack" to "pending")
        state(script.state())
        assertEquals("a second attempt has no summary yet", "Verify release", host.doing?.text)
    }

    @Test
    fun `progress follows only live work and leaves the saved checklist accessible`() = with(stage) {
        var active = 0
        val probe = object : Smart by NoSmart {
            override fun follow(thread: ThreadKey, background: Boolean, state: StateFlow<ThreadState>?): () -> Unit {
                active++
                return { active-- }
            }
        }
        graph.javaClass.getDeclaredField("smart").apply { isAccessible = true }.set(graph, probe)
        val script = Script().apply { turn("Task"); plan("Search" to "running") }
        show(Script.shell(), script.state())
        assertTrue(sees("Search"))
        assertEquals(1, active)

        script.done()
        state(script.state())
        assertTrue("The checklist stays", sees(say(R.string.thread_of_done, 0, 1)))
        assertEquals("a finished thread has no live updates to follow", 0, active)
        script.turn("Follow up")
        state(script.state())
        assertEquals(1, active)
        state(script.state().copy(live = false))
        assertEquals("a cached run has no live updates", 0, active)
        state(script.state())
        assertEquals("a reconnect resumes the current run", 1, active)
    }
}
