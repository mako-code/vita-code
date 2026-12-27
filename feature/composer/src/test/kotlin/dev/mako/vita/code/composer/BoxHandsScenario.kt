package dev.mako.vita.code.composer

import android.os.SystemClock
import android.view.MotionEvent
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private const val Row = """{"latestRunId":"r1","latestRunCompletedAt":"${StandInMac.Then}"}"""
private val Everything = """
    Now: ${"The chats list no longer stutters when you scroll fast, and all of its tests pass on every phone we have. ".repeat(4).trim()}
    Asks: Commit to main, or open a pull request with the measurements in it?
    Changed: ThreadList.kt | each row keeps its own state and is drawn again only when something in it is new
    Changed: ThreadStore.kt | one message redraws one row and leaves the others as they are
    Changed: Scrolling | measured on a slow phone for a minute, with no late frames at all
    Changed: Search | finds words inside of code as well, and forgets nothing on the way back
    Changed: Settings | there is a switch for the old order, which is off at first
    Next: Open a pull request | Open a pull request with this.
    Next: Commit to main | Commit this to main.
    Next: Measure it on the oldest phone | Measure it on the oldest phone.
""".trimIndent()

/** A long answer in a box with little room, under a finger that reads. */
internal abstract class LongAnswer(private val look: String) : WritingTest(look = look) {

    @Test
    fun `all of it can be read, and only a pull from its beginning closes it`() = with(stage) {
        mac.thread("t", Row, "{${StandInMac.Finished}}")
        val film = Film(this)
        film.open(host); until("the box") { sees("Reply") }; turn(500)
        val about = Help.of(draft(), smart, ThreadKey(host.id, "t")).catchUp!!
        about.open("long"); smart.writes("long", Everything.take(200)); turn(400)
        // Closed while it was written, and there again as a whole.
        about.close(); turn(700); assertFalse(sees("Where it stands")); smart.finishes("long", Everything); turn(200); assertFalse("it does not open by itself", sees("Where it stands"))
        about.open("long"); until("all of it") { sees("Measure it on the oldest phone") }; turn(900); shot("long$look-1")
        keyboard(true); turn(700); shot("long$look-2-keyboard")
        val field = place("Reply")
        assertTrue("the field stays above the keyboard: $field of $tall", field.height > 30 && field.bottom < tall * 0.62f)

        fun top() = lies("The chats list no longer").top
        val from = top()
        var moves = 0
        // From the middle of what can be seen of it, whatever stands there.
        val seen = (place("Where it stands").bottom + field.top) / 2
        fun read(by: Float) = finger("Where it stands", 0f, by, from = seen, wait = 500)
        while (moves < 60) { val before = top(); read(-45f); moves++; if (top() == before) break }
        turn(500); shot("long$look-3-end")
        assertTrue("its last line can be reached, moved by ${from - top()}", from - top() > 0 && lies("Measure it on the oldest phone").bottom <= field.top)
        assertTrue("still open", sees("Where it stands"))

        // Back up in one long move, and further than its beginning.
        repeat(60) { if (top() < from - 1) read(45f) }
        assertEquals("its beginning", from, top(), 1f); read(-30f); assertTrue("reading back up closed it", sees("Where it stands"))
        finger("Where it stands", 0f, -25f, from = seen, back = 300f); turn(900)
        assertTrue("a finger that read on and came back closed it", sees("Where it stands")); shot("long$look-4-back")
        drag("Where it stands", 200f); assertFalse("pulled down", sees("Where it stands"))
    }
}

internal class LongAnswerTest : LongAnswer("")
internal class LongAnswerSmallTest : LongAnswer("+w320dp-h640dp,2.0")

/** Two quick taps mean one. */
internal class SecondTapTest : StandInTest() {
    @Test
    fun `a message goes once, however often the button is touched`() = with(stage) {
        thread(host, "t"); until("the box") { sees("Reply") || sees("Ask anything") }
        fun taps(times: Int) {
            val at = place("Send").center
            repeat(times) {
                val start = SystemClock.uptimeMillis()
                for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) window().dispatchTouchEvent(MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, at.x, at.y, 0)).also { turn(1) }
                turn(100)
            }
        }
        type("Hello again"); taps(3); until("sent") { mac.asked("message.dispatch").isNotEmpty() }; turn(700)
        assertEquals(1, mac.asked("message.dispatch").size)

        // A fork takes a while, and its words stay until it is there.
        val touched = java.util.concurrent.CountDownLatch(1)
        mac.answers["thread.fork"] = { touched.await(20, java.util.concurrent.TimeUnit.SECONDS); json("""{"sequence":1}""") }
        type("/fork "); taps(3); touched.countDown(); until("the fork is open") { opened.isNotEmpty() }
        assertEquals("forks", 1, mac.asked("thread.fork").size); assertEquals(1, opened.size); assertTrue(draft().blank)
    }
}
