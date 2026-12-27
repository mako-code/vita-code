package dev.mako.vita.code.home

import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import dev.mako.vita.code.testing.Office
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalNavigator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val Middle = Offset(200f, 500f)

private fun stage(office: Office, page: @Composable (PaddingValues) -> Unit) = HomeStage(*office.macs.toTypedArray(), tracks = true, page = page).apply {
    until("the agents") { sees("Task ") }
    watch(1_500)
}

/** Thirty threads on two computers, with news several times a second. */
private fun busy(most: Int, page: @Composable (PaddingValues) -> Unit) = Office(7).use { office ->
    stage(office, page).use { stage ->
        var next = 0L
        fun news(every: Long): () -> Unit = { if (stage.seen.now > next) { office.next(); next = stage.seen.now + every } }
        stage.watch(6_000, news(500))
        stage.seen.tell("nobody touches it")
        val times = stage.seen.times()
        repeat(2) {
            stage.finger(MotionEvent.ACTION_DOWN, Middle)
            stage.watch(250)
            val before = stage.seen.all.size
            stage.watch(1_500, news(200))
            stage.finger(MotionEvent.ACTION_CANCEL, Middle)
            // By the clock the page goes by, which runs faster than the one on the wall here.
            val calm = SystemClock.uptimeMillis() + 700
            while (SystemClock.uptimeMillis() < calm) stage.frame()
            stage.seen.tell("held", before)
            assertEquals("nothing moves under a hand, nor right after it", emptyList<String>(), stage.seen.since(before))
            stage.watch(1_200)
        }
        assertTrue("it moved $times times in six seconds", times <= most)
    }
}

/** One of two computers falls asleep and wakes up. */
private fun away(page: @Composable (PaddingValues) -> Unit) = Office(3).use { office ->
    stage(office, page).use { stage ->
        val before = stage.order()
        val count = stage.seen.all.size
        office.macs[1].away = true
        stage.watch(3_500)
        stage.shot("away")
        stage.seen.tell("it goes", count)
        assertEquals("everybody stays", before, stage.order())
        office.macs[1].away = false
        stage.until("it answers again") { stage.online }
        stage.watch(3_500)
        assertEquals(before, stage.order())
        assertEquals("and nothing has moved", emptyList<String>(), stage.seen.since(count))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeBusyTest {
    @Test fun `Home holds still under a hand, and moves seldom without one`() = busy(12) { HomePane(it) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeSleepTest {
    @Test fun `Home stands still when a computer goes and comes back`() = away { HomePane(it) }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArrangeBusyTest {
    @Test fun `what somebody puts in order by hand is moved by nobody else`() = Office(7).use { office ->
        stage(office) {
            val graph = LocalGraph.current
            val view = LocalView.current
            val scope = rememberCoroutineScope()
            val navigator = LocalNavigator.current
            val frame = LocalHomeFrame.current
            Arrange(remember { HomeActions(HomeStore.of(graph), HomeUi(), navigator, frame, view, scope) })
        }.use { stage ->
            val before = stage.seen.all.size
            var next = 0L
            stage.watch(4_000) { if (stage.seen.now > next) { office.next(); next = stage.seen.now + 250 } }
            assertTrue("there is something to arrange: ${stage.order()}", stage.order().size > 5)
            assertEquals(emptyList<String>(), stage.seen.since(before))
        }
    }
}

/** A touch that comes down as the list moves. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeAimTest {
    @Test
    fun `it goes to what lay there, a screen reader's to what it names`() = Office(1, count = 16).use { office ->
        // Four questions. All but the first show only their names until somebody touches them.
        office.asks(1)
        stage(office) { HomePane(it) }.use { stage ->
            stage.until("the questions of both computers") { stage.order().take(4).toSet() == setOf("Task 00", "Task 01", "Task 05", "Task 10") }
            stage.watch(700)
            val asked = stage.order().take(4)
            fun id(task: String) = "t" + task.takeLast(2)
            /** Ends [gone] at its computer, and waits until [mover] is on its way up. The clock of the system runs faster here than what moves. */
            fun moves(gone: String, mover: String) {
                val from = stage.seen.places.getValue(mover)
                office.ends(gone.takeLast(2).toInt())
                stage.until("$mover moves") { stage.seen.places.getValue(mover) < from - 1f }
            }

            // The fourth moves up to where the third lay.
            var at = Offset(200f, stage.seen.places.getValue(asked[2]) + 10f)
            moves(asked[2], asked[3])
            stage.tap(at)
            stage.watch(100)
            assertEquals("the one that lay there opens, and no question unfolds", listOf(id(asked[2])), stage.opened)

            // Nobody's finger is near any more.
            stage.watch(1_200)
            stage.press(asked[0])
            assertEquals("a screen reader opens what it names", id(asked[0]), stage.opened.last())

            // The answer to the second question comes up to where the first one was asked.
            stage.watch(1_200)
            at = Offset(200f, stage.places(Regex("^Allow t\\d\\d")).getValue("Allow ${id(asked[0])}") + 20f)
            moves(asked[0], asked[1])
            stage.tap(at)
            stage.watch(100)
            assertEquals("nothing is allowed that nobody saw", emptyList<String>(), stage.answered)
            assertEquals(id(asked[0]), stage.opened.last())
            stage.watch(1_500)
            stage.tap(Offset(200f, stage.places(Regex("^Allow t\\d\\d")).values.min() + 20f))
            assertEquals("a moment later it is", 1, stage.answered.size)
        }
    }
}
