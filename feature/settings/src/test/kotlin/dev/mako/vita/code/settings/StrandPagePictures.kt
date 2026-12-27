package dev.mako.vita.code.settings

import android.os.SystemClock
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.strand.PullRefresh
import dev.mako.vita.code.ui.theme.Vita
import android.view.MotionEvent
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.Route
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Usage and the computer page in their states, to look at when VITA_PICTURES names a folder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StrandPagePictures {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    /** Every page in the states it can have. */
    @Test
    fun pages() {
        asked()
        usage("usage-light", dark = false) { studioMac(codexUsed = 62.0) }
        usage("usage-little") { studioMac(codexUsed = 6.0, weekGone = 0.06, seen = false) }
        for ((index, gone) in listOf(0.3, 0.42, 0.5).withIndex()) usage("usage-days-$index", dark = index != 1) { studioMac(codexUsed = 40.0, weekGone = gone) }
        usage("usage-large", font = 2f) { studioMac() }
        usage("usage-rtl", rtl = true) { studioMac() }
        computer("computer-live", Link.Online)
        computer("computer-connecting", Link.Connecting, dark = false)
        computer("computer-fallen", away)
        computer("computer-off", Link.Off)
        computer("computer-large", Link.Online, font = 2f)
        computer("computer-rtl", Link.Online, rtl = true)
    }

    @Test
    fun refresh() {
        var busy by mutableStateOf(false)
        val page = StrandPage(prepare = { studioMac() }) {
            PullRefresh(busy, "Refresh", { busy = true }, Modifier.fillMaxSize(), 60.dp) {
                LazyColumn(Modifier.fillMaxSize().padding(top = 60.dp)) {
                    item { Text("Two agents working", Vita.type.headline, Modifier.padding(24.dp)) }
                    item { Rows { repeat(9) { ValueRow("Row $it", "Value") } } }
                }
            }
        }
        page.turn(20)
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 640f, y, 0).let { page.root.dispatchTouchEvent(it); it.recycle(); page.turn(1) }
        touch(MotionEvent.ACTION_DOWN, 500f)
        var y = 500f
        repeat(16) { y += 16f; touch(MotionEvent.ACTION_MOVE, y) }
        page.shot("refresh-stretched")
        repeat(16) { y += 16f; touch(MotionEvent.ACTION_MOVE, y) }
        page.shot("refresh-far")
        check(!busy) { "It asks when it is let go" }
        touch(MotionEvent.ACTION_UP, y)
        check(busy) { "It never asked" }
        for (step in 1..3) { page.turn(if (step == 1) 3 else 9); page.shot("refresh-runs-$step") }
        page.turn(90)
        page.shot("refresh-loading")
        busy = false
        page.turn(120)
        page.shot("refresh-done")
        page.end()
    }

    private fun asked() {
        val page = StrandPage(prepare = { studioMac() }) { Usage() }
        page.ready()
        page.turn(110)
        page.shot("usage")
        val down = SystemClock.uptimeMillis()
        fun touch(action: Int, x: Float, y: Float) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0).let { page.root.dispatchTouchEvent(it); it.recycle(); page.turn(2) }
        val y = 420f * 2.625f
        touch(MotionEvent.ACTION_DOWN, 300f, y)
        for (step in 1..12) touch(MotionEvent.ACTION_MOVE, 300f + step * 40f, y)
        page.turn(40)
        page.shot("usage-asked")
        for (step in 1..14) touch(MotionEvent.ACTION_MOVE, 780f - step * 40f, y)
        page.turn(40)
        page.shot("usage-asked-before")
        touch(MotionEvent.ACTION_UP, 220f, y)
        page.end()
    }

    private fun usage(name: String, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, prepare: dev.mako.vita.code.data.Graph.() -> Unit) {
        val page = StrandPage(dark, font, rtl, prepare) { Usage() }
        page.ready()
        page.turn(100)
        page.shot(name)
        page.end()
    }

    private fun computer(name: String, link: Link, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false) {
        val page = StrandPage(dark, font, rtl, { studioMac(link) }) { EnvironmentScreen(Route.Environment("mac")) }
        page.ready()
        page.turn(80)
        page.shot(name)
        page.end()
    }
}
