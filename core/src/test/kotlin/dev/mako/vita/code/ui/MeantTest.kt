package dev.mako.vita.code.ui

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.kit.Mark
import dev.mako.vita.code.ui.kit.Ruler
import dev.mako.vita.code.ui.kit.Scale
import dev.mako.vita.code.ui.kit.Segments
import dev.mako.vita.code.ui.kit.sideways
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import kotlin.math.abs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What lies in a page only changes for a finger that means it. A hand that reads on passes over everything. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MeantTest {
    private val list = LazyListState()
    private var often by mutableIntStateOf(1)
    private var size by mutableIntStateOf(8)
    private var slid by mutableStateOf(0f)
    private val places = HashMap<String, Rect>()
    private lateinit var room: Showroom
    @After fun end() { if (::room.isInitialized) room.end() }
    private val view get() = room.root as View
    private val density get() = view.resources.displayMetrics.density

    private fun start() {
        val scale = Scale(17, { it }, { if (it % 4 == 0) Mark.Whole else Mark.Small }, { null })
        fun Modifier.at(name: String) = onGloballyPositioned { places[name] = it.boundsInRoot() }
        room = Showroom {
            VitaTheme(true) {
                LazyColumn(Modifier.fillMaxSize().background(Vita.colors.ground), list) {
                    item { Spacer(Modifier.height(300.dp)) }
                    // In lines below each other, as where there are many or long words.
                    item { Segments(listOf("Every 15 seconds", "Every 30 seconds", "Every minute", "Every 2 minutes", "Every 5 minutes", "Every 10 minutes"), often, Modifier.at("segments")) { often = it } }
                    item { Column { Spacer(Modifier.height(20.dp)); Ruler(scale, size, Modifier.at("ruler"), describe = { "$it" }) { size = it } } }
                    item { Box(Modifier.at("row").fillMaxWidth().height(72.dp).sideways(Unit, onStop = {}) { slid += it }) }
                    item { Spacer(Modifier.height(1_600.dp)) }
                }
            }
        }
        room.millis(300)
    }

    private fun finger(name: String, x: Float, y: Float, by: Pair<Float, Float>, rests: Int = 0, steps: Int = 12) {
        val at = places.getValue(name).let { it.left + it.width * x to it.top + it.height * y }
        val down = SystemClock.uptimeMillis()
        fun send(action: Int, dx: Float, dy: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.first + dx * density, at.second + dy * density, 0).let { view.dispatchTouchEvent(it); it.recycle(); room.frames() }
        send(MotionEvent.ACTION_DOWN, 0f, 0f)
        room.millis(rests)
        repeat(steps) { val t = (it + 1f) / steps; send(MotionEvent.ACTION_MOVE, by.first * t, by.second * t) }
        send(MotionEvent.ACTION_UP, by.first, by.second)
        room.millis(1_500)
    }

    private fun back() { list.dispatchRawDelta(-10_000f); room.millis(200) }
    private fun gone() = list.firstVisibleItemIndex * 10_000 + list.firstVisibleItemScrollOffset

    @Test
    fun `reading on changes nothing, however it begins`() {
        start()
        val ways = listOf("straight up" to (0f to -160f), "straight down" to (4f to 60f), "with a thumb that swings out" to (-70f to -160f), "slanting" to (90f to -100f))
        for (name in listOf("segments", "ruler", "row")) for ((how, way) in ways) for (rests in listOf(0, 60, 300)) for (y in listOf(0.2f, 0.5f, 0.85f)) {
            finger(name, 0.4f, y, way, rests)
            assertEquals("$name, $how, after $rests ms, from $y", listOf(1, 8, 0), listOf(often, size, slid.toInt()))
            back()
        }
        finger("segments", 0.4f, 0.5f, 0f to -160f)
        assertTrue("and the page has moved: ${gone()}", gone() > 100)
    }

    @Test
    fun `a touch chooses, and a finger to the side slides`() {
        start()
        finger("segments", 0.84f, 0.75f, 1f to 1f)
        assertEquals(5, often)
        finger("segments", 0.16f, 0.25f, 0f to 0f, rests = 400)
        assertEquals("also one that rests", 0, often)
        finger("segments", 0.16f, 0.25f, 250f to 6f)
        assertEquals("slid along its line", 2, often)
        finger("ruler", 0.5f, 0.3f, -52f to 5f)
        assertTrue("the ruler was pulled on: $size", size > 9)
        finger("row", 0.8f, 0.5f, -120f to 20f)
        assertTrue("and the row: $slid", abs(slid + 120f * density) < 30f * density)
        assertEquals("the page stood still", 0, gone())
    }
}
