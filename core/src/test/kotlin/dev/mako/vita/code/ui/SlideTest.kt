package dev.mako.vita.code.ui

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.dock.NowTone
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.PlaceNow
import dev.mako.vita.code.ui.dock.PlacesNow
import dev.mako.vita.code.ui.kit.Glide
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.glideOver
import dev.mako.vita.code.ui.kit.glideStop
import dev.mako.vita.code.ui.kit.glideTouch
import dev.mako.vita.code.ui.kit.rememberGlide
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.VitaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A finger that slides over the places: dp by dp, resting with the tremble every hand has. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SlideTest {
    private lateinit var stage: Stage<String>
    private lateinit var room: Showroom
    private val chosen = ArrayList<Int>()
    private var held = 0L

    private val view get() = room.root as View
    private val density get() = view.resources.displayMetrics.density
    private val glide: Glide get() = stage.dock.capsule!!.glide

    private fun start(window: String? = null, font: Float = 1f, places: List<Tab> = All, at: Int = 0, now: PlacesNow = Day, keyboard: Int = 0) {
        if (window != null) RuntimeEnvironment.setQualifiers(window)
        room = Showroom {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, font)) {
                VitaTheme(true) {
                    stage = rememberStage()
                    DockHost(stage) { StageHost(stage, root = { PageDock(remember { DockForm.Places(places, at, { now }, {}) { chosen += it } }); Box(Modifier.fillMaxSize()) }) { } }
                }
            }
        }
        room.millis(300)
        if (keyboard > 0) {
            val insets = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, (keyboard * density).toInt())).setVisible(WindowInsetsCompat.Type.ime(), true).build()
            ViewCompat.dispatchApplyWindowInsets(view.rootView, insets)
            room.millis(300)
        }
    }

    @After fun end() = room.end()

    private fun touch(action: Int, x: Float, y: Float) = MotionEvent.obtain(held, SystemClock.uptimeMillis(), action, x, y, 0).let { view.dispatchTouchEvent(it); it.recycle(); room.frames() }

    /** What is chosen, or -1 for nothing. */
    private val under: Int get() = glide.under as? Int ?: -1

    /** What happened on the way: at which height of the finger, in dp above where it came down, which choice came. */
    private class Seen(val up: Float, val row: Int)

    /**
     * Up from the capsule to the top of the window and down again in steps of 1 dp, with a rest of [rest] ms on every
     * 4th that trembles by a pixel. Answers every change, and fails for one that comes while the finger rests.
     */
    private fun sweep(what: String, rest: Int, beside: Boolean = false): Pair<List<Seen>, List<Seen>> {
        val card = stage.dockPlace!!.card()
        val x = card.left + 30 * density
        val y = card.bottom - 24 * density
        // The open bar is wider than the capsule, so beside it is near the edge of the window.
        val side = if (beside) 20 * density else x
        held = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x, y)
        room.millis(700)
        val restless = ArrayList<String>()
        fun go(from: Int, to: Int): List<Seen> {
            val seen = ArrayList<Seen>()
            var last = under
            for (dp in if (to > from) from..to else from downTo to) {
                val at = y - dp * density
                touch(MotionEvent.ACTION_MOVE, side, at)
                if (under != last) { seen += Seen(dp.toFloat(), under); last = under }
                if (dp % 4 != 0) continue
                // The first tremble may still belong to the step. From then on nothing may change.
                touch(MotionEvent.ACTION_MOVE, side, at + 1)
                val stays = under
                if (stays != last) { seen += Seen(dp.toFloat(), stays); last = stays }
                var turns = 0
                repeat(rest / 50) {
                    touch(MotionEvent.ACTION_MOVE, side, at + if (it % 2 == 0) 0f else 1f)
                    room.frames(5)
                    if (under != last) { turns++; last = under }
                }
                if (turns > 0) restless += "$dp dp up: $turns times, between ${name(stays)} and ${name(last)}"
            }
            return seen
        }
        val top = ((y - 40 * density) / density).toInt()
        val up = go(0, top)
        val down = go(top, 0)
        touch(MotionEvent.ACTION_CANCEL, x, y)
        assertEquals("$what: it changes under a finger that rests", emptyList<String>(), restless)
        assertEquals("$what: the page changes when the finger lets go", emptyList<Int>(), chosen)
        return up to down
    }

    private fun name(row: Int) = All.getOrNull(row)?.name ?: "nothing"

    @Test
    fun `it stays with one place until the finger is on the next`() {
        start()
        val (up, down) = sweep("a phone", rest = 2_000)
        println("up: ${up.map { name(it.row) + "@" + it.up }}\ndown: ${down.map { name(it.row) + "@" + it.up }}")
        goesThrough("a phone", 6, up to down)
    }

    /** All of [rows], the nearest to the finger first, and back again. */
    private fun goesThrough(what: String, rows: Int, sweep: Pair<List<Seen>, List<Seen>>, fills: Boolean = false) {
        // Where the open bar fills the window there is no room above it to leave to.
        assertEquals("$what, up", (rows - 1 downTo 0) + if (fills) emptyList() else listOf(-1), sweep.first.map { it.row })
        assertEquals("$what, down", (if (fills) 1 until rows else 0 until rows) + -1, sweep.second.map { it.row })
        // A few dp lie between the way there and the way back, so no border is a knife's edge.
        for (row in 1 until rows) {
            val there = sweep.first.first { it.row == row - 1 }.up
            val back = sweep.second.first { it.row == row }.up
            assertTrue("$what: between ${name(row - 1)} and ${name(row)} it turns at $there on the way up and at $back on the way down", there - back in 3f..24f)
        }
    }

    @Test
    fun `with a keyboard`() {
        start(keyboard = 300)
        goesThrough("with a keyboard", 6, sweep("with a keyboard", rest = 300))
    }

    @Test
    fun `lying on its side, where the places do not all fit`() {
        start("w891dp-h411dp-land-420dpi")
        goesThrough("on its side", 6, sweep("on its side", rest = 300), fills = true)
    }

    @Test
    fun `with large text`() {
        start(font = 2f)
        goesThrough("large text", 6, sweep("large text", rest = 300))
    }

    @Test
    fun `on a small phone with large text`() {
        start("w320dp-h569dp-xhdpi", font = 2f)
        goesThrough("small", 6, sweep("small", rest = 300), fills = true)
    }

    @Test
    fun `with places hidden, from another place than the first`() {
        start(places = All.take(1) + All.drop(3), at = 2)
        goesThrough("hidden", 4, sweep("hidden", rest = 300))
    }

    @Test
    fun `beside the bar nothing is chosen, and nothing changes`() {
        start()
        val (up, down) = sweep("beside", rest = 300, beside = true)
        assertEquals(emptyList<Int>(), (up + down).map { it.row })
    }

    private var bar: Glide? = null
    private val picked = ArrayList<Any>()

    /** Rows of 40 dp with gaps of 9, the third of which can't be chosen. */
    private fun rows() {
        room = Showroom {
            Stand(dark = true) {
                val glide = rememberGlide().also { bar = it }
                Column(Modifier.padding(top = 100.dp).width(240.dp).glideOver(glide).glideTouch(glide) { picked += it }, verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    for (row in 0..4) Box(Modifier.fillMaxWidth().height(40.dp).glideStop(glide, row, chosen = row == 0, enabled = row != 2))
                }
            }
        }
        room.millis(200)
    }

    @Test
    fun `everything one slides over shares it, and what can't be chosen is not taken for its neighbour`() {
        rows()
        val x = 100 * density
        held = SystemClock.uptimeMillis()
        fun y(dp: Int) = (100 + dp) * density
        touch(MotionEvent.ACTION_DOWN, x, y(20))
        val seen = ArrayList<Any?>()
        for (dp in 20..235) {
            touch(MotionEvent.ACTION_MOVE, x, y(dp))
            // The first tremble may still belong to the step.
            touch(MotionEvent.ACTION_MOVE, x, y(dp) + 1)
            if (seen.isEmpty() || seen.last() != bar!!.under) seen += bar!!.under
            val now = bar!!.under
            repeat(6) { touch(MotionEvent.ACTION_MOVE, x, y(dp) + if (it % 2 == 0) 1 else 0); assertEquals("at $dp dp", now, bar!!.under) }
        }
        assertEquals(listOf(0, 1, null, 3, 4), seen)
        touch(MotionEvent.ACTION_UP, x, y(235))
        assertEquals(listOf<Any>(4), picked)
    }

    @Test
    fun `segments do not flicker under a finger on the border of two`() {
        val felt = ArrayList<Feel>()
        var at by mutableIntStateOf(0)
        room = Showroom { Stand(dark = true) { Segments(listOf("One", "Two", "Three"), at, Modifier.padding(top = 100.dp, start = 16.dp, end = 16.dp)) { at = it } } }
        room.millis(200)
        val y = 120 * density
        // The clock begins anew with every test, and the hand has felt nothing yet.
        Haptics.javaClass.getDeclaredField("lastAt").apply { isAccessible = true }.setLong(null, Long.MIN_VALUE / 2)
        held = SystemClock.uptimeMillis()
        Haptics.listener = { feel, _ -> felt += feel }
        try {
            touch(MotionEvent.ACTION_DOWN, 40 * density, y)
            for (dp in 40..370) {
                touch(MotionEvent.ACTION_MOVE, dp * density, y)
                touch(MotionEvent.ACTION_MOVE, dp * density + 1, y)
                room.frames(3)
                val before = felt.size
                repeat(6) { touch(MotionEvent.ACTION_MOVE, dp * density + if (it % 2 == 0) 1 else 0, y); room.frames(3) }
                assertEquals("it ticks under a finger that rests at $dp dp", before, felt.size)
            }
            assertEquals("once for each it came to", 2, felt.size)
            touch(MotionEvent.ACTION_UP, 370 * density, y)
            room.millis(100)
        } finally {
            Haptics.listener = null
        }
        assertEquals(2, at)
    }

    private companion object {
        val All = listOf(Tab("Home", Icons.Home), Tab("Threads", Icons.Threads), Tab("Pull requests", Icons.PullRequest), Tab("Issues", Icons.Issue), Tab("Usage", Icons.Gauge), Tab("Settings", Icons.Gear, apart = true))
        val Day = PlacesNow(listOf(PlaceNow("3 waiting", NowTone.Waits), PlaceNow("10 open"), PlaceNow("2 to review"), PlaceNow("None open"), PlaceNow("61% left")))
    }
}
