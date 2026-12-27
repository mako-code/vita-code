package dev.mako.vita.code

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.HoldSheet
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-mdpi")
class SheetHoldTest {
    private var busy by mutableStateOf(true)
    private val sheets = SheetStack()
    private lateinit var activity: ComponentActivity

    private fun settle() = repeat(60) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }

    private fun touch(view: View, x: Float, vararg path: Float) {
        val start = SystemClock.uptimeMillis()
        path.forEachIndexed { index, y ->
            val action = if (index == 0) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_MOVE
            view.dispatchTouchEvent(MotionEvent.obtain(start, start + index * 16L, action, x, y, 0))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        view.dispatchTouchEvent(MotionEvent.obtain(start, start + path.size * 16L, MotionEvent.ACTION_UP, x, path.last(), 0))
        settle()
    }

    private fun open() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.actionBar?.hide()
        activity.setContent { VitaTheme { SheetHost(sheets) } }
        sheets.show { _ ->
            HoldSheet(busy)
            Box(Modifier.fillMaxWidth().height(400.dp))
        }
        settle()
    }

    private val ways: List<Pair<String, (View) -> Unit>> = listOf(
        "a touch beside it" to { view -> touch(view, 200f, 60f) },
        "a swipe" to { view -> touch(view, 200f, *FloatArray(14) { 520f + it * 26f }) },
        "back" to { _ -> activity.onBackPressedDispatcher.onBackPressed(); settle() },
    )

    @Test
    fun `a busy sheet stays, and closes once the work is done`() {
        for ((name, way) in ways) {
            busy = true
            open()
            val root = activity.window.decorView
            way(root)
            assertTrue("$name must not close it while busy", sheets.open)
            busy = false
            settle()
            way(root)
            assertFalse("$name closes it afterwards", sheets.open)
            activity.finish()
        }
    }

    @Test
    fun `Back reaches the first sheet while its confirmation is leaving`() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        busy = false
        open()
        try {
            var confirming = false
            lateinit var confirm: () -> Unit
            sheets.show { close ->
                confirm = close
                DisposableEffect(Unit) { confirming = true; onDispose { confirming = false } }
                Box(Modifier.fillMaxWidth().height(220.dp))
            }
            settle()
            confirm()
            repeat(8) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            }
            assertTrue("the confirmation must still be leaving", confirming)
            activity.onBackPressedDispatcher.onBackPressed()
            settle()
            assertFalse("Back was lost to the outgoing confirmation", sheets.open)
        } finally {
            activity.finish()
        }
    }
}
