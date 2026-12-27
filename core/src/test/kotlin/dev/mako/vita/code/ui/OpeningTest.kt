package dev.mako.vita.code.ui

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.arriving
import dev.mako.vita.code.ui.motion.rememberArrival
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** What the growing edge of a page uncovers, seen as pixels. The page is a list of red rows. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OpeningTest {
    @Test
    fun `the edge uncovers what is there, and nothing waits for what is slow`() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.actionBar?.hide()
        lateinit var stage: Stage<String>
        activity.setTestContent {
            VitaTheme(true) {
                stage = rememberStage()
                StageHost(stage, root = { Box(Modifier.fillMaxSize().background(Color.Blue)) }) { screen ->
                    var known by remember { mutableStateOf(screen == "known") }
                    if (!known) LaunchedEffect(Unit) { repeat(60) { withFrameNanos { } }; known = true }
                    if (known) LazyColumn(Modifier.fillMaxSize().arriving(rememberArrival(screen))) { items(60) { Box(Modifier.fillMaxWidth().height(40.dp).background(Color.Red)) } }
                }
            }
        }
        val root = activity.window.decorView
        fun frame() {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        repeat(30) { frame() }
        // Keep layout and the sampled pixel on the same frame, even when Robolectric defers traversal.
        fun layout(view: View) {
            if (view is RootForTest) view.measureAndLayoutForTest()
            else if (view is ViewGroup) repeat(view.childCount) { layout(view.getChildAt(it)) }
        }
        // Exercise the real draw pass, but rasterize just the pixel we assert on.
        val bitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap).apply { translate(-(root.width / 2).toFloat(), -(root.height / 2).toFloat()) }
        fun middle(): Int {
            layout(root)
            bitmap.eraseColor(android.graphics.Color.TRANSPARENT)
            root.draw(canvas)
            return bitmap.getPixel(0, 0)
        }
        val card = Rect(0f, root.height * 0.45f, root.width.toFloat(), root.height * 0.55f)

        // The first page of a process is slow to build, which is not what this is about.
        stage.push("known", card)
        repeat(80) { frame(); middle() }
        stage.pop()
        repeat(60) { frame(); middle() }
        stage.push("known", card)
        val way = (0 until 40).map { frame(); stage.layers.single().progress.value to middle() }
        val moving = way.filter { it.first in 0.3f..0.98f }
        assertTrue("it is on its way for a while: ${way.map { it.first }}", moving.size > 3)
        assertTrue("in all of it the rows are there: $moving", moving.all { android.graphics.Color.red(it.second) > 240 && android.graphics.Color.blue(it.second) < 20 })
        stage.pop(); repeat(60) { frame() }

        stage.push("slow", card)
        val waited = (0 until 60).indexOfFirst { frame(); stage.layers.single().progress.value > 0f }
        assertTrue("a page with nothing to show yet opens all the same, after $waited frames", waited in 0..12)
        repeat(100) { frame() }
        assertTrue("and its rows come in", android.graphics.Color.red(middle()) > 240)
        controller.pause().stop().destroy()
    }
}
