package dev.mako.vita.code.review

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Spacer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.review.code.CodeActions
import dev.mako.vita.code.review.code.CodeInk
import dev.mako.vita.code.review.code.CodeState
import dev.mako.vita.code.review.code.CodeSurface
import dev.mako.vita.code.review.code.rememberCodeInk
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.parsePatch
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

/** Where a reader is in a change stays theirs, whatever comes and goes around it, and every line can be read to its end. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CodePlaceTest {
    private fun file(name: String, lines: Int, line: (Int) -> String = { "+val line$it = $it" }) =
        parsePatch("diff --git a/$name b/$name\nnew file mode 100644\n--- /dev/null\n+++ b/$name\n@@ -0,0 +1,$lines @@\n" + (1..lines).joinToString("\n", transform = line) + "\n").files.single()

    @Test
    fun `the place in a change`() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val work = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graph = Graph(activity, work)
        // A file that is still on its way is laid out as nothing at first.
        var files by mutableStateOf(emptyList<DiffFile>())
        var folded by mutableStateOf(emptySet<String>())
        val state = CodeState()
        lateinit var ink: CodeInk
        lateinit var scope: CoroutineScope
        activity.setTestContent {
            VitaTheme(true) {
                CompositionLocalProvider(LocalGraph provides graph) {
                    ink = rememberCodeInk()
                    scope = androidx.compose.runtime.rememberCoroutineScope()
                    CodeSurface(files, state, remember { CodeActions() }, folded = folded) { Spacer(Modifier.fillMaxWidth().height(60.dp)) }
                }
            }
        }
        val root = activity.window.decorView
        val canvas = Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888))
        fun turn() {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        /** Another thread lays the files out and measures them. Goes on until that is [done] and the list has come to rest. */
        fun settle(what: String, done: () -> Boolean) {
            val end = System.currentTimeMillis() + 20_000
            while (!done() && System.currentTimeMillis() < end) { turn(); Thread.sleep(4) }
            assertTrue("never happened: $what", done())
            repeat(40) { turn(); if (it % 4 == 0) root.draw(canvas) }
        }
        fun laidOut() = state.laidOut == files
        fun pieces(path: String) = state.sections.find { it.file.path == path }?.items.orEmpty().size
        fun jump(path: String, line: Int) = scope.launch { state.jump(path, line, ink) }.let { job -> settle("the jump to $path") { job.isCompleted } }
        settle("nothing yet", ::laidOut)
        files = listOf("a.kt", "b.kt", "c.kt", "d.kt").map { file(it, 400) }; settle("four files", ::laidOut)
        assertEquals("a.kt", state.current()?.path)

        // Read to near its end, a file is ticked off and folds. The next one follows.
        jump("a.kt", 350)
        folded = setOf("a.kt"); settle("the fold") { pieces("a.kt") == 0 }
        assertEquals("the folded file is on top, and the next one below it", "a.kt", state.current()?.path)
        folded = emptySet(); settle("the file open again") { pieces("a.kt") > 0 }

        // More of the change arrives, and sorts in above what is being read.
        jump("c.kt", 200)
        val lines = { state.list.layoutInfo.visibleItemsInfo.map { it.key.toString().substringAfter(':', "") to it.offset } }
        val before = lines()
        files = listOf(file("0.kt", 90)) + files; settle("the file above", ::laidOut)
        assertEquals("c.kt", state.current()?.path)
        assertEquals("not a pixel moves", before, lines())

        // The widest line decides how far code goes aside, also where a sign takes two places or a tab four.
        for (wide in listOf("変更された行".repeat(20), "\t\t\t" + "x".repeat(90), "🎉".repeat(40))) {
            val one: DiffFile = file("w.kt", 3) { if (it == 2) "+$wide" else "+x" }
            // The limit of the file before is not the answer for this one.
            val last = state.panLimit
            files = listOf(one); settle("how wide ${wide.take(6)} is") { laidOut() && state.panLimit != last }
            val text = dev.mako.vita.code.review.code.ShownLine.of(wide, null, null)
            val room = root.width - ink.gutter(2)
            assertTrue("${wide.take(6)}: ${state.panLimit} is short of ${text.width(ink) - room}", state.panLimit >= text.width(ink) - room)
        }
        work.cancel()
        controller.pause().stop().destroy()
    }
}
