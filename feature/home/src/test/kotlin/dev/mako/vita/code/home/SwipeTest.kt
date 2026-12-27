package dev.mako.vita.code.home

import android.content.ComponentName
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A row pulled aside does something only when it is let go. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwipeTest {
    private val done = mutableListOf<RowAction>()
    private val ui = HomeUi()
    private var there by mutableStateOf(true)
    private var enabled by mutableStateOf(true)
    private var swipe by mutableStateOf(RowSwipe(RowAction.Settle, RowAction.Snooze, RowAction.Archive))
    private var left = 0f
    private val clock = BroadcastFrameClock()
    private var time = 0L
    private lateinit var root: View
    private lateinit var end: () -> Unit

    private fun owner(view: View): RootForTest? = view as? RootForTest ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }

    private fun frames(count: Int) = repeat(count) {
        val looper = shadowOf(Looper.getMainLooper())
        Snapshot.sendApplyNotifications()
        looper.idleFor(Duration.ofMillis(16))
        time += 16_000_000
        clock.sendFrame(time)
        looper.idle()
        owner(root)?.measureAndLayoutForTest()
    }

    @Before
    fun start() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        controller.get().actionBar?.hide()
        root = controller.get().window.decorView
        val recomposer = Recomposer(Dispatchers.Main + clock)
        val scope = CoroutineScope(Dispatchers.Main + clock)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val page = ComposeView(controller.get())
        page.setParentCompositionContext(recomposer)
        controller.get().setContentView(page)
        page.setContent {
            VitaTheme(true) {
                if (there) SwipeRow("a", swipe, ui, enabled, { done += it }) {
                    Box(Modifier.fillMaxWidth().height(80.dp).onGloballyPositioned { left = it.positionInRoot().x })
                }
            }
        }
        frames(10)
        end = { recomposer.cancel(); scope.cancel(); controller.pause().stop().destroy() }
    }

    @After
    fun stop() = end()

    private var down = 0L
    private fun send(action: Int, share: Float) {
        if (action == MotionEvent.ACTION_DOWN) down = SystemClock.uptimeMillis()
        MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, root.width * share, 80f, 0).let { root.dispatchTouchEvent(it); it.recycle() }
        frames(1)
    }

    private fun pull(to: Float) {
        send(MotionEvent.ACTION_DOWN, 0.95f)
        repeat(12) { send(MotionEvent.ACTION_MOVE, 0.95f + (to - 0.95f) * (it + 1) / 12) }
        assertTrue("it follows the finger: $left", left < -0.05f * root.width)
    }

    @Test
    fun `a tap on blank space cannot activate either side of a closed row`() {
        val buttons = owner(root)!!.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).count {
            SemanticsActions.OnClick in it.config
        }
        assertEquals("no actions behind a resting row", 0, buttons)
        // The middle of each button, through a gap where the card itself has no tap action.
        for (x in listOf(0.12f, 0.88f, 0.73f)) {
            send(MotionEvent.ACTION_DOWN, x)
            frames(5)
            send(MotionEvent.ACTION_UP, x)
            frames(10)
            assertEquals("at $x", emptyList<RowAction>(), done)
        }
    }

    @Test
    fun `letting go past the arming point runs the first action`() {
        pull(0.2f)
        send(MotionEvent.ACTION_UP, 0.2f)
        frames(5)
        assertEquals(listOf(RowAction.Settle), done)
    }

    @Test
    fun `a touch that is taken away runs nothing, and the row goes back`() {
        pull(0.2f)
        send(MotionEvent.ACTION_CANCEL, 0.2f)
        frames(60)
        assertEquals(emptyList<RowAction>(), done)
        assertEquals(0f, left, 0.5f)
        // It is the same row as before.
        pull(0.2f)
        send(MotionEvent.ACTION_UP, 0.2f)
        frames(5)
        assertEquals(listOf(RowAction.Settle), done)
    }

    @Test
    fun `a row that goes away under the finger runs nothing`() {
        pull(0.2f)
        there = false
        frames(10)
        send(MotionEvent.ACTION_UP, 0.2f)
        frames(20)
        assertEquals(emptyList<RowAction>(), done)
    }

    @Test
    fun `a row that may no longer be pulled runs nothing, and goes back`() {
        pull(0.2f)
        enabled = false
        frames(60)
        send(MotionEvent.ACTION_UP, 0.2f)
        frames(20)
        assertEquals(emptyList<RowAction>(), done)
        assertEquals(0f, left, 0.5f)
    }

    @Test
    fun `a touch taken away before the arming point leaves no buttons open`() {
        pull(0.55f)
        send(MotionEvent.ACTION_CANCEL, 0.55f)
        frames(60)
        assertEquals(null, ui.openSwipe)
        assertEquals(0f, left, 0.5f)
        pull(0.55f)
        send(MotionEvent.ACTION_UP, 0.55f)
        frames(60)
        assertEquals("let go there, they stay", "a", ui.openSwipe)
        assertEquals(emptyList<RowAction>(), done)
    }

    /** From one share of the width to another, and let go there. */
    private fun sweep(from: Float, to: Float) {
        send(MotionEvent.ACTION_DOWN, from)
        repeat(12) { send(MotionEvent.ACTION_MOVE, from + (to - from) * (it + 1) / 12) }
        send(MotionEvent.ACTION_UP, to)
    }

    @Test
    fun `pulled to the right all the way it is archived, and goes that way`() {
        sweep(0.1f, 0.9f)
        frames(40)
        assertEquals(listOf(RowAction.Archive), done)
        assertTrue("it is out on the right: $left", left > 0.95f * root.width)
    }

    @Test
    fun `pulled to the right a little it shows the button, which is touched`() {
        sweep(0.2f, 0.5f)
        frames(60)
        assertEquals("a", ui.openSwipe)
        assertEquals(emptyList<RowAction>(), done)
        assertTrue("it stands beside one button: $left", left in 60f..root.width * 0.3f)
        send(MotionEvent.ACTION_DOWN, 0.1f)
        send(MotionEvent.ACTION_UP, 0.1f)
        frames(5)
        assertEquals(listOf(RowAction.Archive), done)
    }

    @Test
    fun `closing the buttons of one side never reaches the other`() {
        sweep(0.95f, 0.55f)
        frames(60)
        assertEquals("a", ui.openSwipe)
        sweep(0.05f, 0.95f)
        frames(60)
        assertEquals(emptyList<RowAction>(), done)
        assertEquals(null, ui.openSwipe)
        assertEquals(0f, left, 0.5f)
        // And the same the other way round.
        sweep(0.2f, 0.5f)
        frames(60)
        sweep(0.95f, 0.05f)
        frames(60)
        assertEquals(emptyList<RowAction>(), done)
        assertEquals(0f, left, 0.5f)
    }

    @Test
    fun `what cannot be archived now gives way only a little, and asks once to hear why`() {
        swipe = RowSwipe(RowAction.Settle, RowAction.Snooze, RowAction.Archive, held = true)
        frames(5)
        send(MotionEvent.ACTION_DOWN, 0.05f)
        repeat(12) { send(MotionEvent.ACTION_MOVE, 0.05f + 0.9f * (it + 1) / 12) }
        assertTrue("it gives way, but not far: $left", left in 40f..root.width * 0.25f)
        send(MotionEvent.ACTION_UP, 0.95f)
        frames(60)
        assertEquals(listOf(RowAction.Archive), done)
        assertEquals(null, ui.openSwipe)
        assertEquals(0f, left, 0.5f)
    }

    @Test
    fun `a row without anything on that side stays where it is`() {
        swipe = RowSwipe(RowAction.Unarchive, RowAction.Delete)
        frames(5)
        send(MotionEvent.ACTION_DOWN, 0.05f)
        repeat(12) { send(MotionEvent.ACTION_MOVE, 0.05f + 0.9f * (it + 1) / 12) }
        assertEquals(0f, left, 0.5f)
        send(MotionEvent.ACTION_UP, 0.95f)
        frames(60)
        assertEquals(emptyList<RowAction>(), done)
        assertEquals(null, ui.openSwipe)
    }
}
