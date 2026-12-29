package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.NoSmart
import dev.mako.vita.code.data.ProgressLine
import dev.mako.vita.code.data.Smart
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.PlanStep
import dev.mako.vita.protocol.TaskList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Now = "Prüft die Datenschutzhinweise in den Einstellungen und misst die Ladezeit"
private const val Next = "Schreibt die Messungen in den Pull Request"

/** The line about the turn in the box: what the agent is about, one sentence that stands still, with nothing the conversation shows itself. */
internal abstract class Told(private val look: String) : WritingTest(look = look) {

    protected val film by lazy { Film(stage) }
    protected var nowOpened = 0

    protected fun works() = mac.thread("t", parts = "{${StandInMac.Running}}")
    protected fun starts() = with(stage) {
        works(); smart.tells(null)
        film.open(host) { nowOpened++ }
        until("the box") { words().any { "Model:" in it } }; turn(900)
        // What the conversation itself shows at its end.
        film.now.line = NowLine(NowLine.Kind.Working, "Reading card.png", 1_000, 3); turn(700)
        assertFalse("${words()}", sees("card.png"))
    }

    /** The two lines as they are drawn at this moment. */
    protected fun seen(): Int = with(stage) {
        val at = place(Now.take(20))
        val one = Bitmap.createBitmap(at.width.toInt(), at.height.toInt(), Bitmap.Config.ARGB_8888)
        window().draw(Canvas(one).apply { translate(-at.left, -at.top) })
        val all = IntArray(one.width * one.height).also { one.getPixels(it, 0, one.width, 0, 0, one.width, one.height) }
        all.contentHashCode()
    }

    /** Whether the words look the same for [ms] of real time. */
    protected fun stands(ms: Long): Boolean {
        val before = seen()
        val from = System.currentTimeMillis()
        while (System.currentTimeMillis() - from < ms) { repeat(6) { stage.turn(1) }; if (seen() != before) return false }
        return true
    }

    /** Waits until the summary stands there, and no longer. */
    protected fun tells() = with(stage) { smart.tells(Now, position = film.now.steps?.plan?.position); until("the summary") { sees(Now) }; repeat(30) { turn(1) } }
}

/** Frames enough for a line to come. */
private const val Whole = 240

internal abstract class ToldLook(private val look: String) : Told(look) {
    @Test
    fun `two lines are enough for all of it, and the box holds still`() = with(stage) {
        starts()
        val name = "told " + look.replace(Regex("[^A-Za-z0-9.]+"), " ").trim()
        val low = film.taken()
        film.take("$name comes", count = Whole) { smart.tells(Now) }; shot("$name-1".replace(' ', '-'))
        val high = film.taken(); assertTrue("$low → $high", high > low + 40f)
        assertTrue("all of its words for a screen reader: ${spoken()}", spoken().any { Now in it })

        // From one summary to the next, through a short one, and with something wrong in between.
        fun still(what: String, act: () -> Unit) { val take = film.take("$name $what", count = Whole) { act() }; assertTrue("$take", take.top.all { it == high }) }
        still("to a short one") { smart.tells("Liest") }; shot("$name-2".replace(' ', '-'))
        still("and back") { smart.tells(Now) }
        still("to trouble") { film.now.line = NowLine(NowLine.Kind.Trouble, "Studio Mac ist nicht erreichbar") }; assertTrue(sees("Studio Mac ist nicht")); shot("$name-3".replace(' ', '-'))
        still("from trouble") { film.now.line = NowLine(NowLine.Kind.Working, "Running sleep 30") }
        assertFalse("a tool in the box: ${words()}", sees("sleep 30"))
        tells(); turn(700)

        // The keyboard, and the end of the turn.
        type("a"); type(""); turn(500)
        film.take("$name keyboard comes") { film.begin(true) }; shot("$name-4-keyboard".replace(' ', '-'))
        film.take("$name keyboard goes") { film.begin(false) }
        film.take("$name turn ends", count = Whole) { film.now.line = null; mac.thread("t", parts = "{${StandInMac.Finished}}") }
        smart.tells(null); turn(700); assertEquals("as before", low, film.taken(), 0.5f)
        film.tell(); assertTrue(film.takes.filterNot { it.calm }.joinToString("\n", "\n"), film.takes.all { it.calm })
    }
}

/** Navigation can replace the conversation in a single composer slot. The two runs share an ID. */
internal class ProgressOwnerTest : StandInTest(object : Smart by NoSmart {
    override fun progress(thread: ThreadKey, runId: String?) = if (runId != "r1") null else when (thread.threadId) {
        "t" -> ProgressLine("Drawing the icons")
        "files" -> ProgressLine("Moving the files")
        else -> null
    }
}) {
    @Test fun changingChatsDropsTheOutgoingLineBeforeTheFirstIncomingFrame() = with(stage) {
        val pages = listOf("t", "files", "waiting").associateWith { id ->
            mac.thread(id, parts = "{${StandInMac.Running}}")
            host.thread(id)
        }
        var chat by mutableStateOf("t")
        show {
            val current = chat
            ChatDock(host.id, current, pages.getValue(current), remember(current) { NowState() })
        }
        until("first chat") { sees("Drawing the icons") }
        turn(740)
        fun switch(id: String, previous: String) {
            chat = id
            repeat(12) {
                turn(16)
                assertFalse("frame $it in $id kept $previous", sees(previous))
            }
        }
        switch("files", "Drawing the icons")
        until("second chat") { sees("Moving the files") }
        switch("waiting", "Moving the files")
        turn(700)
        assertFalse(sees("Live progress"))
        chat = "t"
        until("original chat") { sees("Drawing the icons") }
        assertFalse(sees("Moving the files"))
    }
}

internal class ToldTest : ToldLook("+w412dp-h892dp")
internal class ToldSmallTest : ToldLook("+w320dp-h640dp")
internal class ToldWideTest : ToldLook("+w448dp-h997dp-480dpi")
internal class ToldLargeTest : ToldLook("2.0")
internal class ToldSmallLargeTest : ToldLook("+w320dp-h640dp,2.0,light") {
    @Test
    fun `the steps button never cuts off the denominator at double text size`() = with(stage) {
        starts()
        for (total in listOf(4, 37, 125)) {
            val steps = List(total) { i -> PlanStep("$i", "Check the latest changes", if (i == total - 1) "running" else "completed") }
            film.now.steps = DockSteps(TaskList(null, steps, null, Long.MAX_VALUE), "Current step", "Steps", "${total - 1} of $total done")
            turn(500)
            shot("steps-count-$total")
            val count = "${total - 1}/$total"
            assertTrue("The whole count $count must fit in the button", entireTextVisible(count))
        }

        mac.thread("t", parts = line(Waiting("r2", "Check the APK"), Waiting("r3", "Count the warnings")))
        until("the two queued messages are shown") { film.now.queued == 2 }
        turn(500)
        shot("steps-queued")
        assertTrue("Show the queue count without an ellipsis", "2" in words())
        assertTrue("Speak what it counts", spoken().any { "2 queued" in it })
        assertTrue("The progress count stays intact", entireTextVisible("124/125"))
        assertTrue("The field has a short prompt", sees("Reply"))
        assertTrue("The model is named for accessibility", spoken().any { "Model: Model One" in it })
        assertFalse("The name would fit only one letter", "Model One" in words())
    }
}

/** It is there to be glanced at: it does not move, and it does not hurry. */
internal class ToldStandsTest : Told("+w320dp-h640dp") {
    @Test
    fun `it stands still, and the next one waits until this one could be read`() = with(stage) {
        starts(); smart.tells(Now); until("the line") { sees(Now) }
        smart.tells(Next); turn(3_000); assertTrue("too soon", sees(Now)); assertFalse(sees(Next))
        until("the next one", 14_000) { sees(Next) }; repeat(30) { turn(1) }; assertFalse(sees(Now))
        smart.tells(Now); until("the first again", 14_000) { sees(Now) }; repeat(30) { turn(1) }; assertTrue("it moves by itself", stands(3_000))
        // The end of the turn is never late.
        smart.tells(null); turn(900); assertFalse("${words()}", sees(Next))
    }
}

internal class ToldTouchTest : Told("+w320dp-h640dp") {
    @Test
    fun `a live compaction replaces helper and step text but leaves alerts and the checklist available`() = with(stage) {
        fun summary(status: String) {
            val item = json("""{"id":"c","type":"compaction","threadId":"t","runId":"r1","ordinal":2,"status":"$status","updatedAt":"${StandInMac.Then}"}""")
            mac.thread("t", parts = """{${StandInMac.Running},"turnItems":[$item]}""", events = listOf("turn-item.updated" to item))
        }
        starts()
        val step = "Check exports"
        val plan = TaskList("r1", listOf(PlanStep("a", step, "running")), null, Long.MAX_VALUE)
        var stepsOpened = 0
        film.now.openSteps = { stepsOpened++ }
        film.now.steps = DockSteps(plan, "Current step", "Steps", "0 of 1 done")
        until("the current step") { sees(step) }
        tells()
        summary("running")
        until("summary progress replaces the helper") { sees("Summarizing") && !sees(Now) }
        assertFalse(sees("Live progress"))
        assertFalse(sees("Current step"))
        val saved = film.now.steps
        film.now.steps = null
        turn(800)
        assertTrue("the old helper does not return without a plan", sees("Summarizing") && !sees(Now))
        film.now.steps = saved
        until("the checklist returns") { sees("Steps") }
        finger("Steps", 1f, 1f)
        assertEquals(1, stepsOpened)

        smart.tells(null)
        film.now.line = NowLine(NowLine.Kind.Waiting, "Waiting for you")
        until("the question takes priority") { sees("Waiting for you") && !sees("Summarizing") }
        film.now.line = NowLine(NowLine.Kind.Trouble, "Connection lost")
        until("the alert takes priority") { sees("Connection lost") && !sees("Summarizing") }
        film.now.line = null
        until("summary progress replaces the step") { sees("Summarizing") && !sees("Connection lost") }
        assertFalse(sees(step))
        smart.tells(Next, position = plan.position)
        summary("completed")
        until("the latest helper returns") { sees(Next) && !sees("Summarizing") }
        smart.tells(null)
        until("the plan is still current") { sees(step) && !sees(Next) }
    }

    @Test
    fun `a touch opens the window about now`() = with(stage) {
        starts(); tells(); finger(Now.take(20), 3f, 2f); assertEquals(1, nowOpened)
    }
    @Test
    fun `a local plan offers a separate button with and without a live summary`() = with(stage) {
        starts()
        var stepsOpened = 0
        val plan = TaskList(null, listOf(PlanStep("a", "Prepare", "completed"), PlanStep("b", "Validate the screenshots", "running")), null, Long.MAX_VALUE)
        film.now.openSteps = { stepsOpened++ }
        film.now.steps = DockSteps(plan, "Current step", "Steps", "1 of 2 done")
        turn(800)
        assertTrue("${words()}", sees("Validate the screenshots"))
        assertFalse(sees("Live progress"))
        shot("progress-local")
        finger("Steps", 1f, 1f)
        assertEquals(1, stepsOpened)
        assertEquals(0, nowOpened)
        tells()
        assertTrue("${words()}", sees("Live progress"))
        shot("progress-with-plan")
        finger(Now.take(20), 1f, 1f)
        assertEquals(1, nowOpened)
        finger("Steps", 1f, 1f)
        assertEquals(2, stepsOpened)
        // Reading time belongs to this step. The checklist can move on before the next summary.
        val next = plan.copy(steps = listOf(PlanStep("b", "Validate the screenshots", "completed"), PlanStep("c", "Check screen reader labels", "running")))
        film.now.steps = DockSteps(next, "Current step", "Steps", "1 of 2 done")
        turn(800)
        assertTrue("current step: ${words()}", sees("Check screen reader labels"))
        assertFalse("The previous summary is now history", sees(Now))
        assertFalse(sees("Live progress"))
        shot("progress-step-changed")
        smart.tells(Next, position = next.position)
        turn(800)
        assertTrue("The new step has its own update: ${words()}", sees(Next))
        smart.tells(null)
        turn(800)
        assertTrue("${words()}", sees("Check screen reader labels"))
        film.now.steps = null
        turn(800)
        assertFalse(sees("Check screen reader labels"))
    }
}
