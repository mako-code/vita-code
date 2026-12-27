package dev.mako.vita.code.home

import android.view.MotionEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Threads put in order by hand, and Home as it is afterwards. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArrangeTest {
    private class Desk : AutoCloseable {
        val shop = Shop()
        var arranging by mutableStateOf(false)
        val stage = HomeStage(shop.mac) { if (arranging) Sheet() else HomePane(it) }

        @androidx.compose.runtime.Composable
        private fun Sheet() {
            val graph = dev.mako.vita.code.ui.LocalGraph.current
            val navigator = dev.mako.vita.code.ui.LocalNavigator.current
            val view = androidx.compose.ui.platform.LocalView.current
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            Arrange(androidx.compose.runtime.remember { HomeActions(HomeStore.of(graph), HomeUi(), navigator, stage.frame, view, scope) })
        }

        fun arrange(on: Boolean) { arranging = on; stage.rest(900) }

        fun y(words: String): Float = checkNotNull(stage.places(Regex("^" + Regex.escape(words) + "(?=$|,)")).values.singleOrNull()) { "$words in ${stage.words()}" }

        /** Takes the handle of [title] and lets go of it [over] another line, a little below or above its middle. */
        fun drag(title: String, over: String, by: Float = 0f) {
            val from = stage.places(Regex("^Move $title$")).values.single() + 24f
            val to = y(over) + 10f + by
            stage.finger(MotionEvent.ACTION_DOWN, Offset(375f, from))
            repeat(20) { stage.finger(MotionEvent.ACTION_MOVE, Offset(375f, from + (to - from) * (it + 1) / 20)) }
            repeat(10) { stage.finger(MotionEvent.ACTION_MOVE, Offset(375f, to)) }
            stage.finger(MotionEvent.ACTION_UP, Offset(375f, to))
            stage.watch(900)
        }

        fun inOrder(vararg words: String) = words.map(::y).let { assertEquals("${words.toList()} from top to bottom in ${stage.words()}", it.sorted(), it) }

        override fun close() { stage.close(); shop.close() }
    }

    private val asks = "Clean up the build folder"
    private val works = "Rounding of totals"
    private val done = "Receipt as PDF"
    private val plan = "Checkout plan"
    private val yesterday = "Colours of the footer"
    private val week = "Move payments to the new API"

    @Test
    fun `a thread stays where it was put, on the sheet and on Home`() = Desk().use { desk ->
        val stage = desk.stage
        desk.shop.rests("second", "Stock of the shoes", Instant.now().minusSeconds(1_200))
        desk.shop.rests("third", "Sizes for children", Instant.now().minusSeconds(1_800))
        stage.until("all of them") { stage.sees(week) && stage.sees("Sizes for children") }
        stage.watch(800)
        desk.inOrder(done, "Stock of the shoes", "Sizes for children")
        desk.arrange(true)
        stage.shot("arrange-before")
        desk.drag("Sizes for children", over = done, by = -8f)
        desk.inOrder("Finished recently", "Sizes for children", done, "Stock of the shoes", "Recent")
        desk.drag(week, over = yesterday, by = -8f)
        desk.inOrder("Recent", week, yesterday)
        stage.shot("arrange-after")
        desk.arrange(false)
        desk.inOrder("Finished recently", "Sizes for children", done, "Stock of the shoes", week, yesterday)
        stage.shot("arrange-home")
        desk.shop.rests("second", "Stock of the shoes", Instant.now())
        stage.until("it has worked again") { desk.y("Stock of the shoes") < desk.y("Sizes for children") }
        desk.inOrder("Finished recently", "Stock of the shoes", "Sizes for children", done)
    }

    @Test
    fun `pinned threads stand on top in their order, whatever they do`() = Desk().use { desk ->
        val stage = desk.stage
        stage.until("all of them") { stage.sees(week) }
        stage.rest(800)
        stage.press("Pinned")
        stage.until("pinned is closed") { !stage.sees(plan) }
        desk.arrange(true)
        assertTrue(stage.sees("Includes threads in collapsed sections."))
        desk.inOrder("Pinned", plan, "Recent")
        desk.drag(done, over = "Pinned", by = 20f)
        desk.inOrder("Pinned", done, "Recent")
        desk.arrange(false)
        assertTrue(!stage.sees(done) && !stage.sees(plan) && !stage.sees("Old errand 0"))
        stage.press("Pinned")
        stage.until("pinned is open") { stage.sees(plan) }
        stage.rest(800)
        desk.inOrder("Pinned", done, "Needs you", asks, yesterday)
        assertTrue(desk.y(works) < desk.y("Needs you") && desk.y(plan) < desk.y("Needs you"))
        val order = listOf(done, works, plan).sortedBy(desk::y)
        stage.shot("pinned-home")
        val key = checkNotNull(desk.shop.mac.asked("thread.pin").last()["orderKey"])
        desk.shop.works("done", done, more = ""","pinnedAt":"${Instant.now()}","pinOrderKey":$key""")
        stage.watch(2_500)
        assertEquals("one that begins to work stays", order, listOf(done, works, plan).sortedBy(desk::y))
        stage.shot("pinned-works")

        // Put back below, it goes where it belongs by what it does.
        desk.arrange(true)
        desk.drag(done, over = yesterday)
        desk.arrange(false)
        assertTrue(desk.y(done) > desk.y("Working"))
    }

    @Test
    fun `those who work keep the order they are put in`() = Desk().use { desk ->
        val stage = desk.stage
        desk.shop.works("one", "Prices in the feed")
        desk.shop.works("two", "Banner for spring")
        stage.until("all of them") { stage.sees("Banner for spring") && stage.sees(week) }
        stage.rest(800)
        desk.arrange(true)
        val (first, second) = listOf("Prices in the feed", "Banner for spring").sortedBy(desk::y)
        desk.drag(second, over = first, by = -8f)
        desk.inOrder(second, first)
        desk.arrange(false)
        desk.inOrder(second, first)
        // It can't be dropped among those that have finished.
        desk.arrange(true)
        desk.drag(first, over = done)
        desk.inOrder("Working", second, first, "Finished recently", done)
    }

    @Test
    fun `a thread that was dropped goes its way when the sheet is closed before the computer has answered`() = Desk().use { desk ->
        val stage = desk.stage
        val answer = CountDownLatch(1)
        desk.shop.mac.answers["thread.settle"] = {
            answer.await(20, TimeUnit.SECONDS)
            desk.shop.rests("done", done, Instant.now(), more = ""","settledOverride":"settled","settledAt":"${Instant.now()}"""")
            json("""{"sequence":1}""")
        }
        stage.until("all of them") { stage.sees(week) }
        stage.rest(800)
        desk.arrange(true)
        desk.drag(done, over = "Settled", by = 20f)
        stage.until("the computer is asked") { desk.shop.mac.asked("thread.settle").isNotEmpty() }
        desk.arrange(false)
        // The computer has not answered yet.
        stage.until("settled at once") { !stage.sees(done) }
        answer.countDown()
        stage.watch(800)
        assertFalse("and for good", stage.sees(done))
        // Somebody opens it again at the computer.
        desk.shop.rests("done", done, Instant.now())
        stage.until("it is back") { stage.sees(done) }
    }

    @Test
    fun `by project only the sections can be changed`() = Desk().use { desk ->
        val stage = desk.stage
        stage.graph.prefs[DevicePrefs.groupByProject] = true
        stage.until("all of them") { stage.sees(week) }
        stage.rest(800)
        desk.arrange(true)
        val before = listOf(yesterday, week).sortedBy(desk::y)
        desk.drag(before[1], over = before[0], by = -8f)
        assertEquals(before, listOf(yesterday, week).sortedBy(desk::y))
        assertTrue(stage.sees("keep their own order"))
        desk.drag(week, over = "Pinned", by = 20f)
        desk.inOrder("Pinned", week, "Recent")
    }
}
