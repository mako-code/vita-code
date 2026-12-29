package dev.mako.vita.code.thread

import android.content.ComponentName
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.MutatePriority
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.arriving
import dev.mako.vita.code.ui.motion.rememberArrival
import dev.mako.vita.protocol.LiveActivityRowId
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

class FeedOpeningFitTest {
    @Test fun `a turn that only fits above the estimated draft never fits the measured page`() {
        val used = 70 + 300
        val padding = 6 + 20
        assertEquals(null, turnFits(used, 420 - padding, complete = true, correction = null))
        for (height in 420 downTo 300) {
            assertEquals(false, turnFits(used, height - padding, complete = true, correction = height - 300))
        }
        assertEquals(true, turnFits(used, 420 - padding, complete = true, correction = 0))
    }
}

/** Where the conversation stands, in a list whose height changes as with a keyboard. One pixel is one dp. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1600dp-mdpi")
class FeedScrollTest {
    private class Row(val key: String, val tall: Int, val joined: Boolean = false)

    private val list = LazyListState()
    private var flying by mutableStateOf<String?>(null)
    private val scroll = FeedScroll(list) { flying }
    private var rows by mutableStateOf(List(5) { Row("old $it", 90) })
    private var high by mutableIntStateOf(420)
    private var correction by mutableStateOf<Int?>(0)
    private val built = HashSet<String>()
    private lateinit var scope: CoroutineScope
    private lateinit var controller: ActivityController<ComponentActivity>
    private val activity get() = controller.get()

    @Before fun open() {
        // Otherwise all frames of an animation pass at once.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    @After fun close() {
        controller.pause().stop().destroy()
        frames(3)
    }

    private fun show(pictures: Int = 40) {
        activity.setContent {
            scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                val now = rows
                KeepPlace(scroll, now.size, joined = { key -> now.any { it.key == key && it.joined } }) { key -> now.indexOfFirst { it.key == key }.takeIf { it >= 0 } }
                LazyColumn(Modifier.fillMaxWidth().height(high.dp).guardedBy(FeedGuard()) { scroll.onHeight(it, correction) }.arriving(rememberArrival(scroll)), list, PaddingValues(top = 6.dp, bottom = 20.dp)) {
                    items(now, key = { it.key }) { row ->
                        SideEffect { built += row.key }
                        Box(Modifier.fillMaxWidth().height(row.tall.dp))
                    }
                    room(scroll)
                }
            }
        }
        frames(pictures)
    }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun frames(count: Int = 1, each: (Int) -> Unit = {}) = repeat(count) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        roots(activity.window.decorView).forEach { it.measureAndLayoutForTest() }
        each(it)
    }

    /** Whether the last line ends where the page does. There can be empty room after it. */
    private fun ends() = list.layoutInfo.visibleItemsInfo.any { it.key == rows.last().key && it.offset + it.size in high - 27..high - 25 }

    private fun top(key: String) = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset

    private fun rests(what: String) {
        assertEquals("$what, ${list.layoutInfo.visibleItemsInfo.map { it.key to it.offset }} moving ${list.isScrollInProgress}", 0, top("sent"))
        assertFalse("$what: the button covers it", scroll.offersEnd)
    }

    private fun send() {
        rows += Row("sent", 70)
        frames()
        scroll.rest("sent", animate = true)
        frames(60) { assertFalse("the button shows on the way", scroll.offersEnd) }
        rests("after sending")
    }

    private fun answer(tall: Int) { rows = rows.filter { it.key != "answer" } + Row("answer", tall) }

    @Test fun `the message box makes up its mind once, wherever near the end somebody stops`() {
        rows = List(12) { Row("old $it", 90) }
        show()
        // What the box gives up when it gets low.
        val low = 70

        /** How often the box changes in more than a second, with somebody who stops [stop] pixels above the end, and what it ends as. */
        fun turns(stop: Int, rule: (Boolean) -> Boolean): Pair<Int, Boolean> {
            high = 420
            scroll.toEnd()
            frames(60)
            scroll.letGo()
            list.dispatchRawDelta(-stop.toFloat())
            frames(2)
            var reads = false
            var turns = 0
            frames(80) {
                val now = rule(reads)
                if (now != reads) { turns++; reads = now; high = if (now) 420 + low else 420 }
            }
            return turns to reads
        }
        val before = (0..200 step 14).maxOf { turns(it) { scroll.offersEnd }.first }
        assertTrue("by the button alone it would flutter: $before", before > 10)
        for (stop in 0..400 step 14) {
            val (turns, reads) = turns(stop) { scroll.readsAbove(it, 170) }
            assertTrue("$stop px above the end it changed $turns times", turns <= 1)
            if (stop < 28 || stop > 250) assertEquals("$stop px above the end", stop > 250, reads)
        }
    }

    @Test fun `a sent message rests at the top of a low list while everything around it changes`() {
        show()
        send()
        for (tall in 20..240 step 20) { answer(tall); frames(2) { rests("answer of $tall") } }
        // The line that says "working" goes away.
        answer(60)
        frames(4) { rests("a shorter answer") }
        while (high < 1400) { high = (high + 70).coerceAtMost(1400); frames(1) { rests("list of $high") } }
        while (high > 420) { high = (high - 70).coerceAtLeast(420); frames(1) { rests("list of $high") } }
    }

    @Test fun `a sent message that takes its place before the running step still rests at the top`() {
        for (after in listOf(1, 4, 12, 30)) {
            rows = List(12) { Row("old $it", 90) } + Row("live", 40)
            if (after == 1) show() else frames(20)
            scroll.release()
            rows += Row("sent", 70)
            frames()
            scroll.rest("sent", animate = true)
            frames(after)
            rows = List(12) { Row("old $it", 90) } + Row("sent", 70) + Row("live", 40)
            frames(60)
            rests("after $after pictures")
        }
    }

    @Test fun `something else that scrolls does not leave the sent message half way`() {
        show()
        rows += Row("sent", 70)
        frames()
        scroll.rest("sent", animate = true)
        frames(4)
        assertTrue("still on its way", (top("sent") ?: 1) > 0)
        list.requestScrollToItem(2)
        frames(40)
        rests("after an interruption")
    }

    /** Every picture until all is still. The message only ever comes nearer to its place, and nothing else comes down or goes far at once. */
    private fun climbs(what: String, count: Int = 70, each: (Int) -> Unit = {}) {
        var before = emptyMap<Any, Int>()
        var at = 0
        frames(count) {
            val now = list.layoutInfo.visibleItemsInfo.filter { row ->
                // The preceding bubble can come back into view when its footer shrinks.
                // A row entirely above the content can still be in the list's top padding.
                val key = row.key.toString()
                key.startsWith("old") || key == "sent" || (key == "first" && row.offset + row.size > 0)
            }.associate { it.key to it.offset }
            val moves = now.filterKeys { it in before }.mapValues { (key, offset) -> offset - before.getValue(key) }
            assertTrue("$what, picture $at: $moves", moves.values.all { it in -high / 3..1 })
            assertTrue("$what, picture $at: the message is gone, $now", "sent" !in before || "sent" in now || rows.none { it.key == "sent" })
            before = now
            each(at++)
        }
        rests(what)
    }

    @Test fun `older messages that come in while a sent one is on its way change nothing`() {
        for (at in listOf(0, 1, 3, 8, 15, 30)) for (many in listOf(4, 40, 240)) for (left in listOf(true, false)) {
            scroll.release()
            rows = listOf(Row("earlier", 48)) + List(3) { Row("old $it", 110) }
            if (at == 0 && many == 4 && left) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows += Row("sent", 70)
            scroll.rest("sent", animate = true)
            climbs("$many after $at pictures, more of them $left") { if (it == at) rows = rows.take(if (left) 1 else 0) + List(many) { n -> Row("older $n", 60) } + rows.drop(1) }
        }
    }

    @Test fun `a sent message passes the running step without a jump`() {
        for (at in listOf(1, 4, 10, 18, 26, 32, 45)) {
            scroll.release()
            val old = List(12) { Row("old $it", 90) }
            rows = old + Row(LiveActivityRowId, 44)
            if (at == 1) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows = old + Row(LiveActivityRowId, 44) + Row("sent", 70)
            scroll.rest("sent", animate = true)
            climbs("after $at pictures") { if (it == at) rows = old + Row("sent", 70) + Row(LiveActivityRowId, 44) }
        }
    }

    @Test fun `a sent message with nothing above it but the running step comes up while lines change`() {
        for (at in 0..12) {
            scroll.release()
            rows = listOf(Row(LiveActivityRowId, 300), Row("sent", 70))
            if (at == 0) show() else frames(30)
            scroll.rest("sent", animate = true)
            climbs("lines change after $at pictures") { if (it == at) rows = listOf(Row(LiveActivityRowId, 300), Row("sent", 70), Row("later", 40)) }
        }
    }

    @Test fun `nothing comes down when a message above gets lower because the next one joins it`() {
        val old = List(12) { Row("old $it", 90) }
        // A normal join keeps its timestamp. A delivery change can shrink the row further.
        for (reduction in listOf(SentEnd.value.toInt(), 60)) for (at in 1..30) {
            scroll.release()
            rows = old + Row("first", 130)
            if (!::scope.isInitialized) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows = old + Row("first", 130) + Row("sent", 70)
            scroll.rest("sent", animate = true)
            climbs("joined after $at pictures, losing $reduction") { if (it == at) rows = old + Row("first", 130 - reduction, joined = true) + Row("sent", 70) }
        }
    }

    @Test fun `nothing comes down when steps above a sent message fold into a row much lower than one of them`() {
        high = 1_400
        val old = List(20) { Row("old $it", 90) }
        var met = 0
        for (at in 1..24) {
            scroll.release()
            rows = old + Row("step 1", 100) + Row("step 2", 100)
            if (at == 1) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows = old + Row("step 1", 100) + Row("step 2", 100) + Row("sent", 70)
            scroll.rest("sent", animate = true)
            climbs("folded after $at pictures") {
                // Where there is as much left as really goes, and older rows are in sight above the steps.
                if (it >= at && rows.any { row -> row.key == "step 1" } && top("sent")!! in 215..272) { met++; rows = old + Row("fold", 10) + Row("sent", 70) }
            }
        }
        assertTrue("it never had that far to go", met > 0)
    }

    @Test fun `what the agent still writes above a sent message on its way does not push it back`() {
        val old = List(12) { Row("old $it", 90) }
        for (at in 1..30) {
            scroll.release()
            rows = old + Row("answer", 90)
            if (at == 1) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows = old + Row("answer", 90) + Row("sent", 70)
            scroll.rest("sent", animate = true)
            climbs("more above after $at pictures") { if (it == at) rows = old + Row("answer", 170) + Row("sent", 70) }
        }
    }

    @Test fun `a sent message that joins the one before it never goes past its place`() {
        val old = List(12) { Row("old $it", 90) }
        val wrong = ArrayList<String>()
        for (at in 1..30) {
            scroll.release()
            rows = old + Row("first", 125)
            if (at == 1) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows = old + Row("first", 125) + Row(LiveActivityRowId, 60) + Row("sent", 70)
            scroll.rest("sent", animate = true)
            val way = ArrayList<Int>()
            // The running step moves below the message while the preceding footer shrinks.
            climbs("joined after $at pictures") {
                top("sent")?.let { now -> way += now }
                if (it == at) rows = old + Row("first", 90, joined = true) + Row("sent", 70) + Row(LiveActivityRowId, 60)
            }
            if (way.min() < 0) wrong += "after $at pictures: $way"
        }
        assertEquals("${wrong.size} of 30:\n${wrong.joinToString("\n")}\n", 0, wrong.size)
    }

    @Test fun `a sent message that comes to its place at once, because just that much above it goes, stays there`() {
        val old = List(12) { Row("old $it", 90) }
        val wrong = ArrayList<String>()
        var met = 0
        for (tall in 56..200 step 3) {
            scroll.release()
            rows = old + Row(LiveActivityRowId, tall)
            if (tall == 56) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows = old + Row(LiveActivityRowId, tall) + Row("sent", 70)
            scroll.rest("sent", animate = true)
            var passed = false
            val way = ArrayList<Int>()
            frames(70) {
                val at = top("sent") ?: return@frames
                way += at
                // The running step goes below the message when the message has just as far to go as the step is tall.
                if (!passed && at == tall) { passed = true; met++; rows = old + Row("sent", 70) + Row(LiveActivityRowId, tall) }
            }
            if (passed && (way.min() < 0 || way.last() != 0)) wrong += "a step of $tall: $way"
        }
        assertTrue("it never had just as far to go", met > 0)
        assertEquals("${wrong.size} of $met:\n${wrong.joinToString("\n")}\n", 0, wrong.size)
    }

    @Test fun `a message longer than the page comes up while the box below it gets lower`() {
        show()
        rows += Row("sent", 900)
        scroll.rest("sent", animate = true)
        var before = Int.MAX_VALUE
        var still = 0
        frames(30) {
            high += 6
            val at = top("sent") ?: return@frames
            assertTrue("picture $it: $before, then $at", at <= before)
            still = if (at == before) still + 1 else 0
            assertTrue("it stands still at $at", at <= 0 || still < 4)
            before = at
        }
        assertTrue("it came to $before", before <= 2)
        frames(60)
        assertTrue(scroll.following); assertTrue(ends())
    }

    @Test fun `a message above that gets lower does not pull the sent one past its place`() {
        for (at in listOf(5, 12, 20, 24, 28, 34)) {
            scroll.release()
            rows = List(6) { Row("old $it", 90) } + Row("before", 90)
            if (at == 5) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows += Row("sent", 70)
            scroll.rest("sent", animate = true)
            var before = Int.MAX_VALUE
            frames(70) {
                if (it == at) rows = rows.map { row -> if (row.key == "before") Row("before", 50) else row }
                val now = top("sent") ?: return@frames
                assertTrue("lower after $at pictures, in picture $it: $before, then $now", now in -1..maxOf(before, 1))
                before = now
            }
            rests("lower after $at pictures")
        }
    }

    @Test fun `a page that opens with a message on its way never puts it above its place, whenever it is told to rest`() {
        rows = listOf(Row("sent", 300))
        flying = "sent"
        show(0)
        // The page is low at first and grows, so its end alone would be in sight.
        frames(40) {
            if (it == 4) scroll.rest("sent", animate = true)
            top("sent")?.let { at -> assertEquals("picture $it", 0, at) }
        }
        rests("once it is open")
    }

    @Test fun `a message that fits without the bottom gap stays put when it lands`() {
        rows = listOf(Row("sent", 410))
        flying = "sent"
        show()
        flying = null
        frames(60) { rests("landed, picture $it") }
        high = 460
        frames(30)
        frames(20) { high -= 2; rests("the box grows, picture $it") }
        answer(60)
        frames(60)
        assertTrue("the reply is still followed", scroll.following && ends())
    }

    @Test fun `returning after Send cannot leave the list parked in the space below a short reply`() {
        high = 900
        rows = listOf(Row("sent", 70), Row("answer", 60))
        show()
        scroll.rest("sent", animate = true)
        frames(4)
        // The restored index can point at the trailing spacer before the answer is remeasured.
        list.requestScrollToItem(rows.size, 80)
        frames(12)
        rests("the prompt is at the top again")
        assertEquals(70, top("answer"))
    }

    @Test fun `an answer that has no room while the keyboard closes does not push the sent message out`() {
        show()
        rows = listOf(Row("sent", 300)); flying = "sent"
        frames(5)
        answer(200)
        frames(10) { rests("the keyboard is still there, picture $it") }
        while (high < 1000) { high += 40; frames(1) { rests("list of $high") } }
        flying = null
        frames(20) { rests("it has landed") }
    }

    @Test fun `an answer that still has no room once the message has landed takes the page along`() {
        show()
        rows = listOf(Row("sent", 300)); flying = "sent"
        frames(5)
        answer(200)
        frames(10) { rests("on its way, picture $it") }
        flying = null
        var before = 0
        frames(60) { val at = top("sent")!!; assertTrue("picture $it: $before, then $at", at <= before); before = at }
        assertTrue(scroll.following); assertTrue(ends()); assertTrue("it went up to $before", before < 0)
    }

    @Test fun `a burst of steps that folds at once cannot send the prompt off screen and back`() {
        show()
        send()
        val before = rows
        val burst = before + List(48) { Row("step $it", 80) } + Row("answer", 240)
        rows = burst
        val positions = mutableListOf<Int?>()
        frames(4) { positions += top("sent") }
        rows = before + Row("summary", 60) + Row("answer", 240)
        frames(50) { positions += top("sent") }
        assertTrue("the prompt disappeared or moved back down: $positions",
            positions.zipWithNext().all { (a, b) -> a != null && b != null && b <= a })
        assertTrue(scroll.following)
        rows = burst
        frames(80)
        assertTrue("the page follows a sustained stream", scroll.following && ends())
    }

    /** The answer fills the page by [over] pixels, [wait] pictures later the page gets [taller], and then the answer goes on. */
    private fun fills(over: Int, wait: Int, taller: Int, step: Int): String? {
        // A chat opens without the keyboard.
        high = 1_020
        scroll.release()
        rows = List(5) { Row("old $it", 90) }
        if (first) show() else frames(30)
        first = false
        high = 420
        scroll.toEnd(); frames(40)
        send()
        answer(394 - 70 + over)
        val way = ArrayList<Int>()
        fun look() { way += top("sent") ?: (way.last() - 1) }
        look()
        frames(wait) { look() }
        val end = high + taller
        while (high < end) { high = minOf(end, high + step); frames(1) { look() } }
        frames(30) { look() }
        for (more in 20..taller + 300 step 20) { answer(394 - 70 + over + more); frames(3) { look() } }
        frames(40) { look() }
        val moves = way.zipWithNext { a, b -> b - a }
        // One the answer has pushed out of sight comes back when the keyboard goes, or the page would be all but empty. Never past its place.
        val back = over > 70 && taller > 300
        val wrong = listOfNotNull("it came down by ${moves.max()}".takeIf { moves.max() > 1 && !back }, "it was below its place, at ${way.max()}".takeIf { way.max() > 0 }, "it went up by ${-moves.min()} at once".takeIf { moves.min() < -30 }, "the end is not followed".takeIf { !scroll.following || !ends() })
        return if (wrong.isEmpty()) null else "$over over, $wait pictures later $taller taller by $step: $wrong, $way"
    }
    private var first = true

    @Test fun `a page that gets taller just after the answer has filled it does not move the sent message`() {
        val wrong = ArrayList<String>()
        for (over in listOf(2, 30, 90)) for (wait in listOf(0, 1, 2, 5, 12, 40)) for (taller in listOf(60, 110, 600)) for (step in listOf(taller, 12)) fills(over, wait, taller, step)?.let { wrong += it }
        assertEquals("${wrong.size} of 108:\n${wrong.take(12).joinToString("\n")}\n", 0, wrong.size)
    }

    @Test fun `what a keyboard pushes up comes back with it, and the message never goes below its place`() {
        // An answer that stays in sight under the keyboard, one that does not, one that pushes the message out, and one that the whole page can't hold.
        for (tall in listOf(200, 340, 420, 700, 1_300)) for (step in listOf(40, 980)) for (grows in listOf(0, 90)) {
            high = 1_400
            scroll.release()
            rows = List(8) { Row("old $it", 90) }
            if (first) show() else frames(30)
            first = false
            scroll.toEnd(); frames(40)
            send(); answer(tall); frames(60)
            val was = top("sent")!!
            val what = "answer of $tall and $grows more, by $step"
            while (high > 420) { high = maxOf(420, high - step); frames(1) }
            frames(30)
            assertTrue("$what: its end is in sight above the keyboard", list.layoutInfo.visibleItemsInfo.first { it.key == "answer" }.let { it.offset + it.size } <= 395)
            answer(tall + grows); frames(40)
            while (high < 1_400) { high = minOf(1_400, high + step); frames(1) { top("sent")?.let { at -> assertTrue("$what: below its place at $at", at <= 0) } } }
            frames(40)
            assertEquals("$what: where it was, ${list.layoutInfo.visibleItemsInfo.map { it.key to it.offset }}", minOf(was, 1_374 - 70 - tall - grows, 0).takeIf { it > -70 }, top("sent"))
        }
    }

    @Test fun `many older messages move nobody who reads`() {
        rows = List(40) { Row("old $it", 90) }
        show()
        scroll.letGo()
        list.dispatchRawDelta(-2_000f); frames(3)
        val was = list.layoutInfo.visibleItemsInfo.map { it.key to it.offset }
        rows = List(400) { Row("older $it", 60) } + rows
        frames(5) { assertEquals(was, list.layoutInfo.visibleItemsInfo.map { it.key to it.offset }) }
    }

    @Test fun `what stands under the first message there is takes nobody along when older ones load`() {
        rows = listOf(Row("earlier", 48), Row("old 0", 90), Row("setup", 0)) + List(30) { Row("old ${it + 1}", 90) }
        show()
        scroll.letGo(); list.requestScrollToItem(0); frames(3)
        val was = top("old 1")
        rows = listOf(Row("earlier", 48), Row("older 0", 60), Row("setup", 0)) + List(200) { Row("older ${it + 1}", 60) } + rows.filter { it.key.startsWith("old ") }
        frames(5) { assertEquals(was, top("old 1")) }
    }

    @Test fun `the way to the end ends there, whatever loads above meanwhile`() {
        for (at in listOf(1, 5, 12, 25)) {
            rows = listOf(Row("earlier", 48)) + List(30) { Row("old $it", 90) }
            if (at == 1) show() else frames(30)
            scroll.letGo(); list.requestScrollToItem(20); frames(3)
            scroll.toEnd()
            frames(80) { if (rows.size < 60 && it == at) rows = rows.take(1) + List(200) { n -> Row("older $n", 60) } + rows.drop(1) }
            assertTrue(scroll.following); assertFalse("after $at pictures", list.canScrollForward)
        }
    }

    @Test fun `a follow-up queued during send leaves the previous answer in view`() {
        show()
        for (immediate in listOf(true, false)) {
            scroll.release()
            rows = List(5) { Row("old $it", 90) }
            frames(3)
            send()
            answer(100)
            frames(3)
            rests("before the follow-up")
            rows += Row("next", 70)
            scroll.rest("next", animate = true)
            frames(2)
            // Sometimes the previous prompt has already scrolled off the top, but
            // the answer is still in view when the computer queues the message.
            if (!immediate) {
                repeat(15) { if (top("sent") != null) frames() }
                assertEquals(null, top("sent"))
            }
            var previous = requireNotNull(top("answer"))
            rows = rows.dropLast(1)
            frames(60) { frame ->
                val y = requireNotNull(top("answer"))
                assertTrue("frame $frame: $previous to $y", kotlin.math.abs(y - previous) < high / 3)
                previous = y
            }
            assertTrue(scroll.following)
            assertTrue(ends())
            assertEquals(0, scroll.room)
            rows += Row("next", 70)
            frames(60)
            assertEquals(0, top("next"))
        }
    }

    @Test fun `a message that goes away leaves the end in sight in the same picture, and comes to the top once it is back`() {
        for (at in listOf(3, 12, 60)) for (old in listOf(12, 2)) {
            scroll.release()
            rows = List(old) { Row("old $it", 90) }
            if (at == 3 && old == 12) show() else frames(30)
            scroll.toEnd(); frames(40)
            rows += Row("sent", 70)
            scroll.rest("sent", animate = true)
            frames(at)
            rows = rows.dropLast(1)
            fun last() = list.layoutInfo.visibleItemsInfo.first { it.key == "old ${old - 1}" }.let { it.offset + it.size }
            frames(20) { assertEquals("$old lines, gone after $at pictures, picture $it", minOf(394, old * 90), last()) }
            assertTrue(scroll.following); assertEquals("no empty space is left", 0, scroll.room)
            rows += Row("sent", 70)
            climbs("$old lines, back after $at pictures")
        }
    }

    @Test fun `the end is followed once the answer fills the list`() {
        show()
        send()
        answer(300)
        frames(3)
        rests("almost full")
        answer(700)
        frames(4)
        assertTrue(scroll.following)
        frames(40)
        assertTrue(ends())
        answer(900)
        frames(40)
        assertTrue(ends())
    }

    @Test fun `the page glides after new words and a finger takes over`() {
        rows = List(20) { Row("old $it", 90) } + Row("answer", 40)
        show()
        assertFalse(list.canScrollForward)
        fun low() = list.layoutInfo.visibleItemsInfo.first { it.key == "answer" }.let { it.offset + it.size }
        val end = low()
        var before = end
        var largest = 0
        // A new line every few frames, as while an answer streams in.
        for (tall in 65..240 step 25) {
            answer(tall)
            frames(1)
            before = low()
            frames(9) {
                assertTrue("only ever upward", low() <= before)
                largest = maxOf(largest, before - low())
                before = low()
            }
        }
        assertTrue("no line at once, but $largest", largest in 1..14)
        frames(40)
        assertEquals(end, low())
        assertTrue(scroll.following)
        answer(340)
        frames(3)
        scroll.input.onPreScroll(Offset(0f, 60f), NestedScrollSource.UserInput)
        scope.launch { list.animateScrollBy(-60f) }
        frames(60)
        val held = low()
        answer(400)
        frames(20)
        assertFalse(scroll.following)
        assertEquals("the reader is left alone", held + 60, low())
    }

    /** So much of a finger's way of [by] on the page itself is held back. */
    private fun held(by: Float): Float {
        var held = Float.NaN
        scope.launch { list.scroll(MutatePriority.UserInput) { held = scroll.input.onPreScroll(Offset(0f, by), NestedScrollSource.UserInput).y } }
        frames(2)
        return held
    }

    @Test fun `a box in a row scrolls both ways below a message that rests, and never pushes the page`() {
        val box = LazyListState()
        rows += Row("box", 200)
        activity.setContent {
            scope = rememberCoroutineScope()
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                val now = rows
                KeepPlace(scroll, now.size) { key -> now.indexOfFirst { it.key == key }.takeIf { it >= 0 } }
                LazyColumn(Modifier.fillMaxWidth().height(high.dp).guardedBy(FeedGuard(), scroll::onHeight).arriving(rememberArrival(scroll)).nestedScroll(scroll.input), list, PaddingValues(top = 6.dp, bottom = 20.dp)) {
                    items(now, key = { it.key }) { row ->
                        Box(Modifier.nestedScroll(scroll.within).fillMaxWidth().height(row.tall.dp)) {
                            if (row.key == "box") LazyColumn(Modifier.fillMaxWidth().height(200.dp), box) { items(40) { Box(Modifier.fillMaxWidth().height(30.dp)) } }
                        }
                    }
                    room(scroll)
                }
            }
        }
        frames(40)
        rows = rows.filter { it.key != "box" } + Row("sent", 70) + Row("box", 200)
        frames()
        scroll.rest("sent", animate = true)
        frames(60)
        rests("after sending")
        val from = SystemClock.uptimeMillis()
        fun finger(action: Int, y: Float) {
            MotionEvent.obtain(from, SystemClock.uptimeMillis(), action, 200f, y, 0).let { activity.window.decorView.dispatchTouchEvent(it); it.recycle() }
            frames(2)
        }
        fun drag(start: Float, end: Float) {
            finger(MotionEvent.ACTION_DOWN, start)
            for (step in 1..10) finger(MotionEvent.ACTION_MOVE, start + (end - start) * step / 10)
            repeat(3) { finger(MotionEvent.ACTION_MOVE, end) }
            finger(MotionEvent.ACTION_UP, end)
            frames(30)
        }
        val top = top("box")!! + 1f
        val y = IntArray(2).also { activity.findViewById<View>(android.R.id.content).getLocationInWindow(it) }[1]
        drag(y + top + 180, y + top + 40)
        val down = box.firstVisibleItemIndex * 30 + box.firstVisibleItemScrollOffset
        assertTrue("the box scrolls down, to $down", down > 80)
        rests("while the box scrolls")
        repeat(14) { drag(y + top + 190, y + top + 5) }
        assertFalse("to its end", box.canScrollForward)
        rests("and what is left over does not push the page")
    }

    @Test fun `the reader can move away and back but not into the empty space`() {
        show()
        send()
        assertEquals(-50f, held(-50f))
        rests("after a swipe up")
        scroll.input.onPreScroll(Offset(0f, 200f), NestedScrollSource.UserInput)
        scope.launch { list.animateScrollBy(-200f) }
        frames(60)
        assertEquals(200, top("sent"))
        answer(100)
        frames(5)
        assertEquals("nothing moves for a reader elsewhere", 200, top("sent"))
        assertEquals("only up to the top", -20f, held(-220f))
        scroll.toEnd()
        frames(60)
        rests("after the button")
    }

    @Test fun `a screen reader that scrolls without touching is not pulled back to the end`() {
        rows = List(40) { Row("old $it", 90) }
        show()
        assertFalse(list.canScrollForward)
        scope.launch { list.animateScrollBy(-600f) }
        frames(80)
        assertFalse(scroll.following)
        assertTrue(list.canScrollForward)
        scope.launch { list.animateScrollBy(5_000f) }
        frames(120)
        assertTrue(scroll.following)
    }

    @Test fun `a thread opened at the last message stays there when its answer is long`() {
        rows = List(5) { Row("old $it", 90) } + Row("sent", 70) + Row("answer", 2_000)
        show()
        scroll.rest("sent", animate = false)
        frames(20)
        assertEquals(0, top("sent"))
        assertFalse(scroll.following)
    }

    @Test fun `a tall draft opening below the last message does not scroll to the end of its answer`() {
        rows += listOf(Row("sent", 70), Row("answer", 300))
        correction = null
        show()
        scroll.rest("sent", animate = false)
        frames(4)
        for (height in 420 downTo 300 step 10) {
            high = height
            correction = height - 300
            frames { assertEquals("height $height", 0, top("sent")) }
        }
        frames(40)
        assertEquals(0, top("sent"))
        assertFalse(scroll.following)
        assertTrue(scroll.offersEnd)
    }

    @Test fun `a draft matching the estimate still lets the keyboard take the answer up later`() {
        rows += listOf(Row("sent", 70), Row("answer", 300))
        correction = null
        show()
        scroll.rest("sent", animate = false)
        frames(4)
        correction = 0
        frames(4)
        high = 300
        frames(40)
        assertTrue(scroll.following && ends())
        high = 420
        frames(40)
        assertEquals(0, top("sent"))
    }

    @Test fun `an answer that fits above the measured draft is followed as it grows during entry`() {
        rows += listOf(Row("sent", 70), Row("answer", 120))
        correction = 120
        show()
        scroll.rest("sent", animate = false)
        frames(4)
        rests("the answer fits")
        answer(500)
        frames(60)
        assertTrue(scroll.following && ends())
    }

    private fun older(left: Boolean, from: Int) {
        rows = listOf(Row("earlier", 48)) + List(30) { Row("old $it", 90) }
        show()
        scope.launch { list.animateScrollBy(-9_000f) }
        frames(90)
        list.requestScrollToItem(0, from)
        frames(3)
        val was = top("old 0")
        rows = rows.take(if (left) 1 else 0) + List(25) { Row("older $it", 60) } + rows.drop(1)
        frames { assertEquals("in the first frame, from $from", was, top("old 0")) }
        frames(5)
        assertEquals("from $from", was, top("old 0"))
    }

    @Test fun `older messages push nothing away`() = older(left = true, from = 0)

    @Test fun `older messages push nothing away when half of the button shows`() = older(left = true, from = 20)

    @Test fun `the last older messages push nothing away`() = older(left = false, from = 0)

    @Test fun `older messages that come in under a finger push nothing away`() {
        rows = listOf(Row("earlier", 48)) + List(30) { Row("old $it", 90) }
        show()
        scroll.letGo()
        scope.launch { list.animateScrollBy(-9_000f) }
        frames(90)
        assertEquals("the reader is at the top", 0, list.firstVisibleItemIndex)
        val was = top("old 0")!!
        scope.launch { list.scroll(MutatePriority.UserInput) { repeat(30) { scrollBy(1f); withFrameNanos { } } } }
        frames(4)
        assertTrue(list.isScrollInProgress)
        rows = rows.take(1) + List(25) { Row("older $it", 60) } + rows.drop(1)
        frames(40) { assertTrue("only the finger moves it: $was, ${top("old 0")}", top("old 0")!! in was - 31..was) }
        assertEquals("and it keeps its hold", was - 30, top("old 0"))
        assertFalse(scroll.following)
    }

    @Test fun `text stays where it is when the work above it joins an older group`() {
        rows = listOf(Row("earlier", 48), Row("step", 48), Row("more", 48)) + List(30) { Row("old $it", 90) }
        show()
        scope.launch { list.animateScrollBy(-9_000f) }
        frames(90)
        val was = top("old 1")
        rows = List(25) { Row("older $it", 60) } + Row("step", 48) + rows.drop(3)
        frames(5) { assertEquals(was, top("old 1")) }
    }

    /** Goes to what stands at nine tenths of a message that is out of sight or in sight, and opens to 2000 only a moment later. */
    private fun deepIn(from: String) {
        rows = List(12) { Row("old $it", 90) } + Row("tall", 200) + List(12) { Row("new $it", 90) }
        show()
        scroll.show(from); frames(60)
        scroll.show("tall", 0.9f)
        rows = rows.map { if (it.key == "tall") Row("tall", 2_000) else it }
        frames(90)
        val at = top("tall")!! + 1_800
        assertTrue("from $from the hit is at $at of $high", at in 0..high - 40)
        frames(20); assertEquals("and stays", at, top("tall")!! + 1_800)
        scroll.letGo(); list.dispatchRawDelta(-300f); frames(20)
        assertEquals("nothing pulls the reader back", at + 300, top("tall")!! + 1_800)
    }

    @Test fun `what is far down in a tall message comes in sight`() = deepIn("old 0")
    @Test fun `what is far down in a tall message comes in sight without animations`() { still(); deepIn("old 0") }
    @Test fun `what is far down in a message that is in sight comes in sight without animations`() { still(); deepIn("old 11") }

    private fun still() { android.provider.Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 0f) }

    @Test fun `a long conversation is built over several frames`() {
        rows = List(80) { Row("old $it", 40) }
        high = 1500
        val steps = ArrayList<Int>()
        activity.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LazyColumn(Modifier.fillMaxWidth().height(high.dp).guardedBy(FeedGuard(), scroll::onHeight).arriving(rememberArrival(scroll)), list) {
                    items(rows, key = { it.key }) { row ->
                        SideEffect { built += row.key }
                        Box(Modifier.fillMaxWidth().height(row.tall.dp))
                    }
                }
            }
        }
        frames(12) { steps += built.size }
        assertTrue("$steps", steps.last() >= 37)
        assertTrue("too much at once: $steps", (listOf(0) + steps).zipWithNext { a, b -> b - a }.max() <= 20)
    }

    private var wide by mutableIntStateOf(400)
    private var font by mutableFloatStateOf(1f)

    /** A page whose rows are as high as words would be in its width and text size. */
    private fun words() {
        rows = List(3) { Row("old $it", 90) } + Row("tall", 2_000) + List(20) { Row("new $it", 90) }
        activity.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, font)) {
                val now = rows
                KeepPlace(scroll, now.size) { key -> now.indexOfFirst { it.key == key }.takeIf { it >= 0 } }
                LazyColumn(Modifier.width(wide.dp).height(high.dp).reflows(scroll).guardedBy(FeedGuard(), scroll::onHeight).arriving(rememberArrival(scroll)).nestedScroll(scroll.input), list, PaddingValues(top = 6.dp, bottom = 20.dp)) {
                    items(now, key = { it.key }) { row -> Box(Modifier.fillMaxWidth().height((row.tall * 400f / wide * font).dp)) }
                    room(scroll)
                }
            }
        }
        frames(40)
        scroll.letGo()
        list.requestScrollToItem(3, 1_200)
        frames(4)
        assertEquals(-1_200, top("tall"))
    }

    @Test fun `what is read in a tall message stays in sight when the page turns or the text grows`() {
        words()
        wide = 200; frames(8)
        assertEquals("narrower", -2_400f, top("tall")!!.toFloat(), 2f)
        // The same pixels would lie far below the message now.
        wide = 400; frames(8)
        assertEquals("and wide again", -1_200f, top("tall")!!.toFloat(), 2f)
        font = 2f; frames(8)
        assertEquals("larger text", -2_400f, top("tall")!!.toFloat(), 2f)
        assertFalse(scroll.following)
        frames(20); assertEquals("and it stays", -2_400f, top("tall")!!.toFloat(), 2f)
    }

    @Test fun `a place that was kept before the page turned leads to the same words`() {
        words()
        val kept = scroll.spots().first()
        assertEquals("tall", kept.line)
        scroll.show("new 19"); frames(60)
        wide = 200; frames(8)
        scroll.back(kept); frames(8)
        assertEquals(-2_400f, top("tall")!!.toFloat(), 2f)
    }

    /** The screen can't be built without a computer here, so this only makes sure that the list still asks for it. */
    @Test fun `the conversation arrives inside its guard`() {
        val source = File("src/main/kotlin/dev/mako/vita/code/thread/feed/FeedList.kt").readText()
        val guarded = source.indexOf(".guardedBy(guard)")
        assertTrue(guarded > 0 && source.indexOf(".arriving(arrival)") > guarded)
    }
}
