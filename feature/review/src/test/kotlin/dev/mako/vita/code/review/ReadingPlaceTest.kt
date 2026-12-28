package dev.mako.vita.code.review

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.review.code.CodeActions
import dev.mako.vita.code.review.code.CodeInk
import dev.mako.vita.code.review.code.CodeItem
import dev.mako.vita.code.review.code.CodeState
import dev.mako.vita.code.review.code.CodeSurface
import dev.mako.vita.code.review.code.Picked
import dev.mako.vita.code.review.code.rememberCodeInk
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.theme.Appearance
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.review.sourceFile
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadingPlaceTest {
    @Test
    fun `turning wrapping on and off leaves the line that was being read on screen`() = read { _, wrap, settle, shown ->
        for (on in listOf(true, false)) {
            wrap(on)
            settle()
            assertTrue("wrap $on shows ${shown()}", shown().let { 1_200 in it || kotlin.math.abs(it.first - 1_200) < 30 })
        }
    }

    @Test
    fun `a line that was chosen stays where it is on the screen`() = read { state, wrap, settle, _ ->
        state.picked = Picked("a.kt", 1_206, 1_206)
        fun y() = state.chosen(state.look!!)?.y ?: error("out of sight")
        val before = y()
        for (on in listOf(true, false)) {
            wrap(on)
            settle()
            assertEquals("wrap $on", before.toFloat(), y().toFloat(), 2f)
            assertEquals(1_206, state.picked?.from)
        }
    }

    private fun read(then: (state: CodeState, wrap: (Boolean) -> Unit, settle: () -> Unit, shown: () -> IntRange) -> Unit) {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graph = Graph(activity, work)
        val file = sourceFile("a.kt", (1..2_000).joinToString("\n") { "val line$it = " + "word ".repeat(if (it % 3 == 0) 40 else 4) })
        val state = CodeState()
        lateinit var ink: CodeInk
        lateinit var scope: CoroutineScope
        var wrap by mutableStateOf(false)
        activity.setTestContent {
            VitaTheme(true) { VitaTheme(Vita.colors, Appearance(codeWordBreak = wrap)) {
                CompositionLocalProvider(LocalGraph provides graph) {
                    ink = rememberCodeInk()
                    scope = androidx.compose.runtime.rememberCoroutineScope()
                    CodeSurface(listOf(file).let { remember { it } }, state, remember { CodeActions() }, plain = true)
                }
            } }
        }
        val root = activity.window.decorView
        val canvas = Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888))
        var frames = 0
        fun turn() {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            if (frames++ % 4 == 0) root.draw(canvas)
        }
        fun settle() = repeat(60) { turn() }
        /** The file is laid out on another thread. Wrapping it is not. */
        fun until(what: String, done: () -> Boolean) {
            val end = System.currentTimeMillis() + 20_000
            while (!done() && System.currentTimeMillis() < end) { turn(); Thread.sleep(4) }
            assertTrue(
                "Waiting for $what after $frames frames: sections=${state.sections.size}, " +
                    "visible=${state.list.layoutInfo.visibleItemsInfo.size}, colors=${state.paints.size}, broken=${state.broken}",
                done(),
            )
            settle()
        }
        fun shown(): IntRange {
            val pieces = state.sections.single().items.filterIsInstance<CodeItem.Lines>()
            val visible = state.list.layoutInfo.visibleItemsInfo.map { it.index }
            return pieces[visible.first()].left.first()..pieces[visible.last()].left.last()
        }
        try {
            // Colors come from another thread as well, and with them the lines are measured anew.
            until("the file") { state.sections.isNotEmpty() && file in state.paints }
            val jump = scope.launch { state.jump("a.kt", 1_200, ink) }
            until("the jump") { jump.isCompleted }
            assertTrue("${shown()}", 1_200 in shown())
            then(state, { wrap = it }, ::settle, ::shown)
        } finally {
            work.cancel()
            controller.pause().stop().destroy()
        }
    }
}
