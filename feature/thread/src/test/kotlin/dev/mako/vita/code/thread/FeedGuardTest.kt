@file:Suppress("DEPRECATION")
@file:OptIn(ExperimentalFoundationApi::class)

package dev.mako.vita.code.thread

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListPrefetchScope
import androidx.compose.foundation.lazy.LazyListPrefetchStrategy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.layout.NestedPrefetchScope
import androidx.compose.foundation.lazy.layout.PrefetchRequest
import androidx.compose.foundation.lazy.layout.PrefetchRequestScope
import androidx.compose.foundation.lazy.layout.PrefetchScheduler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** A conversation in which the row "bad" fails in one way or another. One pixel is one dp, and four rows fit. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w400dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FeedGuardTest {
    /** Prepares the row after the last visible one, when the test says so. Compose itself never does under Robolectric. */
    private class Ahead : LazyListPrefetchStrategy, PrefetchScheduler {
        val requests = ArrayList<PrefetchRequest>()
        private var asked = -1
        override val prefetchScheduler get() = this
        override fun schedulePrefetch(prefetchRequest: PrefetchRequest) { requests += prefetchRequest }
        override fun LazyListPrefetchScope.onScroll(delta: Float, layoutInfo: LazyListLayoutInfo) = Unit
        override fun NestedPrefetchScope.onNestedPrefetch(firstVisibleItemIndex: Int) = Unit
        override fun LazyListPrefetchScope.onVisibleItemsUpdated(layoutInfo: LazyListLayoutInfo) {
            val next = (layoutInfo.visibleItemsInfo.lastOrNull() ?: return).index + 1
            if (next < layoutInfo.totalItemsCount && next != asked) schedulePrefetch(next).also { asked = next }
        }

        fun work() {
            val scope = object : PrefetchRequestScope { override fun availableTimeNanos() = 1_000_000_000L }
            while (requests.isNotEmpty()) with(requests.removeAt(0)) { while (scope.execute()) Unit }
        }
    }

    private val guard = FeedGuard()
    private var restarts = 0
    private var fails by mutableStateOf(true)
    private val shown = HashSet<String>()
    private lateinit var controller: ActivityController<ComponentActivity>
    private lateinit var list: LazyListState
    private lateinit var ahead: Ahead

    @Before fun prepare() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        Language.start(app, Prefs(File(app.filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
    }

    @After fun close() {
        controller.pause().stop().destroy()
        runCatching { frames(3) }
    }

    /** [bad] is the row that fails, at place [at] of ten. */
    private fun show(at: Int = 1, bad: @Composable () -> Unit) {
        controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        guard.begin { restarts++ }
        ahead = Ahead()
        list = LazyListState(0, 0, ahead)
        val lines = List(10) { Line.Handover(if (it == at) "bad" else "row $it", "") }
        controller.get().setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                LazyColumn(Modifier.fillMaxWidth().height(400.dp).guardedBy(guard), list) {
                    items(lines, key = { it.key }) { line ->
                        Guarded(guard, line, Modifier.fillMaxWidth()) {
                            if (line.key == "bad") bad() else Box(Modifier.fillMaxWidth().height(100.dp).drawBehind { shown += line.key })
                        }
                    }
                }
            }
        }
        frames(5)
    }

    private fun again(at: Int = 1, bad: @Composable () -> Unit) {
        close()
        show(at, bad)
    }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun frames(count: Int = 1) = repeat(count) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        val window = controller.get().window.decorView
        roots(window).forEach { it.measureAndLayoutForTest() }
        if (window.width > 0) window.draw(Canvas(Bitmap.createBitmap(window.width, window.height, Bitmap.Config.ARGB_8888)))
    }

    @Test fun `leaving a chat releases its activity after another chat takes over recovery`() {
        controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val second = FeedGuard()
        var firstOpen by mutableStateOf(true)
        var secondOpen by mutableStateOf(false)
        var reopened by mutableStateOf(false)
        controller.get().setContent {
            if (firstOpen) Rescue(guard)
            if (secondOpen) Rescue(second)
            if (reopened) Rescue(second)
        }
        frames(2)
        assertNotNull(guard.restart)
        secondOpen = true
        frames(2)
        val rescue = CrashLog.rescue
        assertNotNull(rescue)
        firstOpen = false
        frames(2)
        assertNull(guard.restart)
        assertSame(rescue, CrashLog.rescue)
        assertNotNull(second.restart)

        // The same thread can be opened in a new activity before the old one goes away.
        reopened = true
        frames(2)
        val replacement = second.restart
        assertNotNull(replacement)
        secondOpen = false
        frames(2)
        assertSame(replacement, second.restart)
        reopened = false
        frames(2)
        assertNull(second.restart)
        assertNull(CrashLog.rescue)
    }

    private fun onlyTheRowIsMissing(vararg others: String) {
        shown.clear()
        fails = false
        frames(4)
        assertEquals(setOf("bad"), guard.broken.keys)
        assertEquals("the screen stays", 0, restarts)
        assertFalse(guard.stopped)
        assertTrue("all others are there: $shown", shown.containsAll(others.toList()))
        list.requestScrollToItem(4)
        frames(4)
        assertTrue("the list goes on: $shown", "row 6" in shown)
    }

    private fun tall() = Modifier.fillMaxWidth().height(100.dp)

    @Test fun `a row that can't be measured`() {
        show { Box(tall().layout { _, _ -> error("size out of range") }) }
        onlyTheRowIsMissing("row 0", "row 2", "row 3")
    }

    @Test fun `a row that can't be placed`() {
        show { Box(tall().layout { inner, limits -> inner.measure(limits).let { layout(it.width, it.height) { error("no place") } } }) }
        onlyTheRowIsMissing("row 0", "row 2", "row 3")
    }

    @Test fun `a row that can't be drawn`() {
        show { Box(tall()) { Box(Modifier.size(50.dp).drawBehind { error("no picture") }) } }
        onlyTheRowIsMissing("row 0", "row 2", "row 3")
    }

    @Test fun `a row that can't be drawn inside of a layer of its own costs one new screen`() {
        val bad = @Composable { Box(tall()) { Box(Modifier.size(50.dp).graphicsLayer { rotationZ = 3f }.drawBehind { error("no picture") }) } }
        val failure = runCatching { show(bad = bad) }.exceptionOrNull()
        assertNotNull("Compose draws the layer once more by itself", failure)
        assertTrue(guard.failed(failure!!))
        assertFalse(guard.retriedUnknownRow)
        assertEquals(1, restarts)
        again(bad = bad)
        assertEquals(setOf("bad"), guard.broken.keys)
        assertEquals(1, restarts)
        assertTrue("$shown", shown.containsAll(listOf("row 0", "row 2", "row 3")))
    }

    @Test fun `a row prepared ahead that can't be measured`() {
        show(at = 4) { Box(tall().layout { _, _ -> error("size out of range") }) }
        assertEquals("nobody has asked for it yet", emptySet<String>(), guard.broken.keys)
        ahead.work()
        assertEquals(setOf("bad"), guard.broken.keys)
        onlyTheRowIsMissing("row 0", "row 3")
    }

    @Test fun `a row prepared ahead that can't be built costs one rebuild before the row can be identified`() {
        val bad = @Composable { error("not to be built") }
        show(at = 4, bad)
        val failure = runCatching { ahead.work() }.exceptionOrNull()
        assertNotNull("Compose passes it on", failure)
        assertTrue(guard.failed(failure!!))
        assertTrue(guard.retriedUnknownRow)
        assertEquals("nobody knows which row it was", emptySet<String>(), guard.broken.keys)
        assertEquals(1, restarts)

        again(at = 1, bad)
        assertEquals(setOf("bad"), guard.broken.keys)
        assertEquals(2, restarts)

        again(at = 1, bad)
        assertEquals(2, restarts)
        assertFalse(guard.stopped)
        assertTrue("$shown", shown.containsAll(listOf("row 0", "row 2", "row 3")))
    }

    @Test fun `a part that is built while its row is measured is known`() {
        val bad = @Composable { BoxWithConstraints(tall()) { error("not to be built") } }
        show(bad = bad)
        assertEquals(setOf("bad"), guard.broken.keys)
        assertEquals("only a new screen can build again", 1, restarts)
        again(bad = bad)
        assertEquals(1, restarts)
        assertTrue("$shown", shown.containsAll(listOf("row 0", "row 2", "row 3")))
    }

    @Test fun `a part that is measured again by itself is found on the new screen`() {
        fails = false
        val bad = @Composable { Box(tall()) { Box(Modifier.size(50.dp).layout { inner, limits -> if (fails) error("later") else inner.measure(limits).let { layout(it.width, it.height) { it.place(0, 0) } } }) } }
        show(bad = bad)
        fails = true
        val failure = runCatching { frames(2) }.exceptionOrNull()
        if (failure != null) {
            assertTrue(guard.failed(failure))
            assertEquals(1, restarts)
            again(bad = bad)
        }
        assertEquals(setOf("bad"), guard.broken.keys)
        assertFalse(guard.stopped)
    }

    @Test fun `failures nobody can place leave out the conversation`() {
        show { Box(tall()) }
        assertTrue(guard.failed(IllegalStateException("one")))
        assertFalse(guard.stopped)
        guard.begin { restarts++ }
        assertTrue(guard.failed(IllegalStateException("two")))
        assertTrue(guard.stopped)
        assertFalse("after that it is not the conversation's", guard.failed(IllegalStateException("three")).also { guard.begin { } } && guard.failed(IllegalStateException("four")))
        assertNull(guard.building)
    }
}
