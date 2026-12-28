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
import dev.mako.vita.code.review.code.CodeState
import dev.mako.vita.code.review.code.CodeSurface
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.theme.Appearance
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.sourceFile
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class LongLineTest {
    /** Compose measures nothing that is taller than 262142 pixels, and an export of data is often one line. */
    @Test
    fun `lines of any length can be wrapped`() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graph = Graph(activity, scope)
        val state = CodeState()
        var file by mutableStateOf<DiffFile?>(null)
        activity.setTestContent {
            VitaTheme(true) { VitaTheme(Vita.colors, Appearance(codeWordBreak = true)) {
                CompositionLocalProvider(LocalGraph provides graph) { CodeSurface(remember(file) { listOfNotNull(file) }, state, remember { CodeActions() }, plain = true) }
            } }
        }
        val root = activity.window.decorView
        val canvas = Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888))
        fun turn() {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        /** Another thread lays the file out. Once it has, the list comes to rest. */
        fun settle() {
            val end = System.currentTimeMillis() + 20_000
            while (state.laidOut != listOfNotNull(file) && !state.broken && System.currentTimeMillis() < end) { turn(); Thread.sleep(4) }
            assertEquals("the file is laid out", listOfNotNull(file), state.laidOut)
            repeat(60) { turn(); if (it % 15 == 0) root.draw(canvas) }
        }
        fun tall() = state.list.layoutInfo.visibleItemsInfo.first().size
        settle()
        // As long as was always shown whole.
        file = sourceFile("part.json", "{\"a\": 1}, ".repeat(10_000)); settle()
        val row = state.list.layoutInfo.visibleItemsInfo.first().size
        assertTrue("$row", row > 80_000)
        for (text in listOf("{\"a\": 1}, ".repeat(60_000), List(24) { "{\"a\": $it}, ".repeat(4_000) }.joinToString("\n"), "変更".repeat(200_000))) {
            file = sourceFile("all${text.length}.json", text); settle()
            assertFalse(state.broken)
            assertEquals(1, state.list.layoutInfo.totalItemsCount)
            assertTrue("${tall()}", tall() in row..262_142)
        }
        scope.cancel()
        controller.pause().stop().destroy()
    }
}
