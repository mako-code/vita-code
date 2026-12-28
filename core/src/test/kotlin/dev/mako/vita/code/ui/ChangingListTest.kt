package dev.mako.vita.code.ui

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.testing.withTestWindows
import dev.mako.vita.code.ui.motion.Touched
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
@Config(sdk = [35], application = Application::class)
class ChangingListTest {
    private fun screen(block: (ComponentActivity) -> Unit) {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller -> withTestWindows { block(controller.get()) } }
    }

    private fun frame() {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(32))
    }

    @Test fun `a touch in a second root clears the previous animation origin`() = screen { activity ->
        val touched = Touched()
        lateinit var row: LayoutCoordinates
        lateinit var other: LayoutCoordinates
        val parent = FrameLayout(activity)
        activity.setContentView(parent)
        parent.addView(ComposeView(activity).apply {
            setContent {
                Box(Modifier.size(100.dp).onPlaced { touched.stage = it }) {
                    Box(Modifier.size(40.dp).onPlaced { row = it })
                }
            }
        })
        parent.addView(ComposeView(activity).apply {
            setContent { Box(Modifier.size(60.dp).onPlaced { other = it }) }
        })
        frame()
        assertTrue(row.isAttached && other.isAttached)
        touched.by(row, 4f)
        assertEquals(4f, touched.take()?.second)
        touched.by(row, 4f)
        touched.by(other, 8f)
        assertNull(touched.take())
        touched.by(row, 12f)
        assertEquals(12f, touched.take()?.second)
        assertNull(touched.take())
    }

    @Test fun `changing keys while scrolling keeps the requested rows visible`() = screen { activity ->
        lateinit var root: RootForTest
        lateinit var list: LazyListState
        val revision = mutableIntStateOf(0)
        activity.setContent {
            root = LocalView.current as RootForTest
            list = rememberVisibleListState()
            LazyColumn(Modifier.size(160.dp), state = list) {
                val version = revision.intValue
                items(200, key = { version * 200 + it }) { Box(Modifier.size(40.dp)) }
            }
        }
        repeat(4) { frame() }
        repeat(30) { step ->
            list.dispatchRawDelta(24f)
            revision.intValue++
            val first = if (step % 2 == 0) 180 - step else step
            list.requestScrollToItem(first)
            val key = revision.intValue * 200 + first
            // Recomposition and the subsequent lazy layout can land on separate frames.
            for (attempt in 1..8) {
                frame()
                root.measureAndLayoutForTest()
                if (list.layoutInfo.visibleItemsInfo.firstOrNull()?.key == key) break
            }
            assertEquals(first, list.firstVisibleItemIndex)
            assertEquals(key, list.layoutInfo.visibleItemsInfo.first().key)
        }
    }
}
