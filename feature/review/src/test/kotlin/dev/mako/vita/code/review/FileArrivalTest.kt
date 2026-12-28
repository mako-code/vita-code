package dev.mako.vita.code.review

import android.content.ComponentName
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.review.pull.PullRequestDiffScreen
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.review.DiffPage
import dev.mako.vita.protocol.review.PullRef
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class FileArrivalTest {
    private object Still : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    /** Six new files, each longer than the screen. */
    private val patch = (1..6).joinToString("") { file ->
        "diff --git a/src/File$file.kt b/src/File$file.kt\nnew file mode 100644\n--- /dev/null\n+++ b/src/File$file.kt\n@@ -0,0 +1,80 @@\n" +
            (1..80).joinToString("") { "+val line$it = $file\n" }
    }

    @Test
    fun `a touched file is the one on screen when the changes open`() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graph = Graph(activity, scope)
        val ref = PullRef("p", null, "acme/shop", 218)
        runBlocking { ReviewStore.of(graph).cache.write("a\ndiff\n${ref.json()}\nnull\nnull", WireJson.encodeToJsonElement(DiffPage.serializer(), DiffPage(patch))) }
        activity.setTestContent {
            VitaTheme(true) {
                CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides Still) {
                    SheetHost(SheetStack()) { PullRequestDiffScreen(Route.PullRequestDiff("a", "p", "acme/shop", 218, "src/File4.kt")) }
                }
            }
        }
        fun turn() {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            activity.window.decorView.composed().forEach { it.measureAndLayoutForTest() }
        }
        fun words() = activity.window.decorView.composed().flatMap { it.semanticsOwner.unmergedRootSemanticsNode.words() }
        // The saved change comes from the disk and is read on another thread.
        val end = System.currentTimeMillis() + 10_000
        while (words().none { "File4.kt" in it } && System.currentTimeMillis() < end) { turn(); Thread.sleep(4) }
        // And the page stays there once it has come to rest.
        repeat(80) { turn() }
        val words = words()
        assertTrue("on screen: ${words.filter { "File" in it }}", words.any { "File4.kt" in it })
        assertTrue("on screen: ${words.filter { "File" in it }}", words.none { "File1.kt" in it })
        scope.cancel()
        controller.pause().stop().destroy()
    }

    private fun View.composed(): List<ViewRootForTest> = when (this) {
        is ViewRootForTest -> listOf(this)
        is ViewGroup -> (0 until childCount).flatMap { getChildAt(it).composed() }
        else -> emptyList()
    }

    private fun SemanticsNode.words(): List<String> =
        (config.getOrNull(SemanticsProperties.Text)?.map { it.text }.orEmpty() + config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()) + children.flatMap { it.words() }
}
