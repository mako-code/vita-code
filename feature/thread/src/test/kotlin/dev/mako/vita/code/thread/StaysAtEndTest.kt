package dev.mako.vita.code.thread

import android.content.ComponentName
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.arriving
import dev.mako.vita.code.ui.motion.rememberArrival
import java.time.Duration
import kotlin.random.Random
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

/** Nobody touches the conversation while its parts come in and the message box changes its height. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h1600dp-mdpi")
class StaysAtEndTest {
    private data class Row(val key: String, val tall: Int)
    private class Page(seed: Int) {
        val random = Random(seed)
        val list = LazyListState()
        val scroll = FeedScroll(list)
        var rows by mutableStateOf(emptyList<Row>())
        var high by mutableIntStateOf(700)
        val told = ArrayList<String>()
        var older = 0
        var newer = 0
        fun row(name: String) = Row(name, if (random.nextInt(6) == 0) random.nextInt(300, 1_800) else random.nextInt(24, 200))
    }

    private var page by mutableStateOf<Page?>(null)
    private var shown = 0
    private val controller = run {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(8))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }
    private val activity = controller.get()

    /** All windows without a recomposer of their own share one dispatcher in a process. What still waits in it here would hold up the next test. */
    @After fun close() {
        controller.pause().stop().destroy()
        frames(3)
    }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun frames(count: Int) = repeat(count) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(8))
        roots(activity.window.decorView).forEach { it.measureAndLayoutForTest() }
    }

    private var pressed = 0L

    private fun finger(action: Int, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) pressed = now
        MotionEvent.obtain(pressed, now, action, 200f, y, 0).let { activity.window.decorView.dispatchTouchEvent(it); it.recycle() }
        frames(1)
    }

    /** A hand that wants to go nowhere else: it touches the page, or pushes on toward the end. [meanwhile] happens under it. */
    private fun hand(page: Page, meanwhile: () -> Unit) {
        val random = page.random
        val from = 380f
        val far = if (random.nextInt(3) == 0) 0f else random.nextInt(30, 260).toFloat()
        val steps = random.nextInt(3, 14)
        val at = random.nextInt(0, steps + 6)
        page.told += "a finger, ${if (far == 0f) "still" else "$far toward the end"}, and at $at of $steps:"
        finger(MotionEvent.ACTION_DOWN, from)
        for (step in 1..steps) { if (step == at) meanwhile(); finger(MotionEvent.ACTION_MOVE, from - far * step / steps) }
        finger(MotionEvent.ACTION_UP, from - far)
        for (step in steps + 1..steps + 6) { if (step == at) meanwhile(); frames(1) }
        if (at == 0) meanwhile()
    }

    private fun open(seed: Int, touched: Boolean): String? {
        val it = Page(seed)
        val random = it.random
        it.rows = List(random.nextInt(1, 40)) { at -> it.row("kept $at") }
        page = it
        repeat(random.nextInt(3, 16)) { _ ->
            frames(random.nextInt(0, 30))
            fun comes() { when (random.nextInt(7)) {
                0 -> { it.rows += List(random.nextInt(1, 5)) { _ -> it.row("new ${it.newer++}") }; it.told += "rows at the end" }
                1 -> { it.rows = it.rows.dropLast(1) + it.rows.last().let { last -> last.copy(tall = last.tall + random.nextInt(20, 400)) }; it.told += "the last one grows" }
                2 -> { it.rows = listOf(Row("earlier", 48)) + List(random.nextInt(1, 40)) { _ -> it.row("older ${it.older++}") } + it.rows.filter { row -> row.key != "earlier" }; it.told += "older ones" }
                3 -> { it.rows = it.rows.takeLast(random.nextInt(1, 30)) + it.row("new ${it.newer++}"); it.told += "a snapshot" }
                4 -> { it.high = random.nextInt(420, 760); it.told += "the box at once" }
                else -> { val by = listOf(-3, -2, 2, 3).random(random); repeat(random.nextInt(4, 24)) { _ -> it.high = (it.high + by).coerceIn(400, 780); frames(1) }; it.told += "the box moves" }
            } }
            if (touched && random.nextInt(3) == 0) hand(it, ::comes) else comes()
        }
        frames(160)
        val seen = it.list.layoutInfo.visibleItemsInfo
        check(seen.any { row -> row.key == it.rows.last().key }.or(it.list.canScrollForward)) { "seed $seed shows ${seen.map { row -> row.key }}, not ${it.rows.last()}" }
        shown += seen.size
        return if (it.list.canScrollForward || !it.scroll.following) "seed $seed: follows ${it.scroll.following}, more below ${it.list.canScrollForward}: ${it.told}" else null
    }

    /** In one, because Compose draws only for the first test of a process. The second half with a hand that touches the page meanwhile, or pushes on toward the end. */
    @Test fun `whatever comes in, it stays at the end`() {
        activity.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                page?.let { page ->
                    key(page) {
                        val now = page.rows
                        KeepPlace(page.scroll, now.size) { key -> now.indexOfFirst { it.key == key }.takeIf { it >= 0 } }
                        LazyColumn(Modifier.fillMaxWidth().height(page.high.dp).guardedBy(FeedGuard(), page.scroll::onHeight).arriving(rememberArrival(page.scroll)).nestedScroll(page.scroll.input), page.list, PaddingValues(top = 6.dp, bottom = 20.dp)) {
                            items(now, key = { it.key }) { row -> Box(Modifier.fillMaxWidth().height(row.tall.dp)) }
                            room(page.scroll)
                        }
                    }
                }
            }
        }
        val seeds = System.getenv("VITA_SEEDS")?.toInt() ?: 60
        val lost = (1..seeds).mapNotNull { open(it, touched = it > seeds / 2) }
        println("$seeds openings, $shown rows seen at their ends")
        assertEquals("${lost.size} of $seeds left the end:\n${lost.take(8).joinToString("\n")}", 0, lost.size)
    }
}
