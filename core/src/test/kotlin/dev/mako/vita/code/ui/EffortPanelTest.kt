package dev.mako.vita.code.ui

import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.effort.EffortLayout
import dev.mako.vita.code.ui.effort.EffortLevel
import dev.mako.vita.code.ui.effort.EffortPanel
import dev.mako.vita.code.ui.effort.EffortState
import dev.mako.vita.code.ui.effort.rememberEffortState
import dev.mako.vita.code.ui.motion.Beat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EffortPanelTest {
    private val five = listOf("Low", "Medium", "High", "Extra high", "Max").map { EffortLevel(it, it) }

    @Test
    fun `automatic motion rests in the picker and a level change wakes it`() {
        var time = 0L
        val motion = Beat { time }
        var chosen = "High"
        lateinit var state: EffortState
        val room = Showroom {
            Stand(dark = true) {
                val view = LocalView.current
                state = remember { EffortState(five, 2, false, view, motion = motion) { chosen = it } }
                EffortPanel(state, "Effort")
            }
        }
        try {
            room.millis(600)
            assertTrue("the wave starts moving", room.asks)
            time += 31_000_000_000L
            room.frames(10)
            assertTrue("the picker gives back the frame clock", !room.asks)
            state.step(1)
            room.millis(900)
            assertEquals("Extra high", chosen)
            assertTrue("changing effort wakes the wave", room.asks)
        } finally {
            room.end()
        }
    }

    @Test
    fun `a longer level never moves the slider under the finger`() {
        val levels = listOf(EffortLevel("low", "Low"), EffortLevel("max", "Extra effort"))
        val heights = mutableSetOf<Int>()
        lateinit var state: EffortState
        val room = Showroom {
            Stand(dark = true) {
                state = rememberEffortState(levels, "low") { }
                EffortPanel(
                    state, "Effort", Modifier.width(282.dp).onSizeChanged { heights.add(it.height) },
                    layout = EffortLayout.Inline,
                )
            }
        }
        try {
            room.millis(350)
            val height = heights.single()
            // Sample only the opaque end of the mask, clear of the moving wave and the track.
            fun label() = room.points(48, 56, 145, height - 122).all.map { it shr 8 and 255 > 140 }
            val low = label()
            state.hold(1f)
            room.millis(550)
            val high = label()
            assertEquals("the whole drag uses a fixed track", setOf(height), heights)
            assertTrue("both names have distinct ink", low.any { it } && high.any { it } && low != high)
            state.letGo(commit = false)
            room.millis(550)
            assertTrue("the first name returned", low == label())
        } finally {
            room.end()
        }
    }

    @Test
    fun `another model takes over where the last one stood`() {
        val seven = listOf("Low", "Medium", "High", "Extra high", "Max", "Ultra", "Endless").map { EffortLevel(it, it) }
        var levels by mutableStateOf(five)
        var chosen by mutableStateOf("Max")
        var account by mutableStateOf("first")
        lateinit var state: EffortState
        val room = Showroom {
            Stand(dark = true) {
                Box(Modifier.width(400.dp)) {
                    state = rememberEffortState(levels, chosen, account) { chosen = it }
                    EffortPanel(state, "Effort")
                }
            }
        }
        room.millis(400)
        assertEquals(1f, state.place / state.levels.lastIndex, 0.01f)
        levels = seven; chosen = "Medium"
        val way = mutableListOf<Float>()
        repeat(90) { room.frames(); way += state.place / state.levels.lastIndex }
        assertEquals(seven, state.levels)
        assertTrue("it starts where the bar was: $way", way.first() > 0.85f)
        assertTrue("and never jumps: $way", way.zipWithNext { one, next -> kotlin.math.abs(next - one) }.max() < 0.2f)
        room.millis(900)
        assertEquals("Medium", state.level!!.name)
        assertEquals(1f / 6, state.place / state.levels.lastIndex, 0.01f)

        // A second account can have the very same levels. It must not inherit a gesture.
        state.hold(1f)
        room.frames(4)
        assertEquals("Endless", state.level!!.name)
        account = "second"
        room.millis(900)
        assertTrue("the new account has its own slider", !state.held)
        assertEquals("the previous preview did not persist", "Medium", state.level!!.name)
        room.end()
    }

    @Test
    fun `the slider chooses by finger, by screen reader and in both directions`() {
        var levels by mutableStateOf(five)
        var chosen by mutableStateOf("Low")
        var rtl by mutableStateOf(false)
        var takes = true
        var height = -1
        var composed = 0
        val calls = mutableListOf<String>()
        val previews = mutableListOf<String>()
        lateinit var state: EffortState
        val room = Showroom {
            Stand(dark = true) {
                CompositionLocalProvider(LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                    Box(Modifier.width(400.dp).onSizeChanged { height = it.height }) {
                        state = rememberEffortState(levels, chosen) { calls += it; if (takes) chosen = it }
                        composed++
                        EffortPanel(state, "Effort")
                    }
                }
            }
        }
        fun node() = room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).firstOrNull { it.config.getOrNull(SemanticsProperties.ProgressBarRangeInfo) != null }
        // The bar stands 46 dp in at the first level, at two pixels to a dp.
        fun x(share: Float) = 92f + (800f - 184f) * share
        fun drag(from: Float, to: Float, steps: Int = 24) {
            val view = room.root as View
            val y = height - 60f
            val down = SystemClock.uptimeMillis()
            fun send(action: Int, x: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let { view.dispatchTouchEvent(it); it.recycle(); room.frames() }
            send(MotionEvent.ACTION_DOWN, x(from))
            repeat(steps) {
                send(MotionEvent.ACTION_MOVE, x(from + (to - from) * (it + 1) / steps))
                state.level?.name?.let { if (it != previews.lastOrNull()) previews += it }
            }
            send(MotionEvent.ACTION_UP, x(to))
        }

        assertEquals("Low", node()!!.config[SemanticsProperties.StateDescription])
        drag(0f, 1f)
        assertEquals("each step appears", listOf("Low", "Medium", "High", "Extra high", "Max"), previews)
        assertEquals("only the chosen level is saved", listOf("Max"), calls)
        room.millis(900)
        drag(1f, 0.52f)
        assertEquals("High", chosen)
        calls.clear()

        state.hold(0f); room.millis(600)
        assertEquals("preview during a pause", "Low", node()!!.config[SemanticsProperties.StateDescription])
        state.letGo(commit = false); room.millis(500)
        assertEquals("a cancelled drag restores the level", "High", state.level!!.name)
        state.hold(0f); state.hold(0.5f); state.letGo(); room.millis(500)
        assertTrue("leaving the thumb in place makes no change", calls.isEmpty())
        drag(0.25f, 0.25f, steps = 0)
        assertEquals("a tap goes there", listOf("Medium"), calls)
        val setProgress = node()!!.config[SemanticsActions.SetProgress].action!!
        assertTrue("a screen reader can change the level", setProgress(3f))
        assertTrue("repeating the current level reports no change", !setProgress(3f))
        assertEquals("the change is sent once", listOf("Medium", "Extra high"), calls)
        room.frames(2)
        assertEquals("Extra high", chosen)
        assertEquals("Extra high", node()!!.config[SemanticsProperties.StateDescription])

        // A finger that rests between two levels composes nothing.
        state.hold(0.74f); room.frames(4)
        val before = composed
        repeat(20) { state.hold(0.7f + it * 0.004f); room.frames() }
        assertEquals("dragging inside a level composes nothing", before, composed)
        for (i in five.indices) {
            state.hold(i.toFloat() / five.lastIndex)
            room.frames(4)
            assertEquals(five[i].name, node()!!.config[SemanticsProperties.StateDescription])
        }
        assertEquals("rolling through levels leaves the surrounding composer alone", before, composed)
        state.hold(0.75f)
        state.letGo(); room.millis(700)

        rtl = true
        room.frames(4)
        calls.clear()
        drag(0f, 1f)
        assertEquals("right-to-left starts at the right", "Low", chosen)
        rtl = false
        room.frames(4)

        // What the caller does not take goes back.
        takes = false
        state.step(1); room.millis(300)
        assertEquals("Medium", state.level!!.name)
        room.millis(4_000)
        assertEquals("Low", state.level!!.name)
        takes = true

        levels = emptyList()
        room.frames(3)
        assertEquals("nothing to choose draws nothing", 0, height)
        assertEquals(null, state.level)
        state.hold(0.5f); state.step(1); state.letGo()
        levels = listOf(EffortLevel("a", "Automatic"))
        room.frames(3)
        assertTrue("one level has a scene and no slider", height > 0 && node() == null)
        assertTrue("the fixed choice is still announced", room.root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).any {
            it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Effort") &&
                it.config.getOrNull(SemanticsProperties.StateDescription) == "Automatic"
        })
        levels = List(8) { EffortLevel("$it", "Level $it") }
        room.frames(3)
        assertEquals(7f, node()!!.config[SemanticsProperties.ProgressBarRangeInfo].range.endInclusive)
        room.end()
    }
}
