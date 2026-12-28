package dev.mako.vita.code.review

import android.content.ComponentName
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.review.code.CodeActions
import dev.mako.vita.code.review.code.CodeState
import dev.mako.vita.code.review.code.CodeSurface
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.review.DiffFile
import dev.mako.vita.protocol.review.FileChange
import dev.mako.vita.protocol.review.FileNotice
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
@Config(sdk = [35], qualifiers = "en-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NoticeWordsTest {
    /** Android hands a new language to the page that is open, and does not make it anew. */
    @Test
    fun `what is said about a file follows the language`() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val graph = Graph(activity, scope)
        val file = DiffFile.placeholder("a.kt", null, FileChange.Modified, 9_000, 0, FileNotice.TooLarge)
        activity.setTestContent {
            VitaTheme(true) { CompositionLocalProvider(LocalGraph provides graph) { CodeSurface(remember { listOf(file) }, remember { CodeState() }, remember { CodeActions() }) } }
        }
        fun roots(view: View): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()
        fun words() = roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { text -> text.text } }
        /** Goes on until the page says [text], or for some seconds at most. */
        fun await(text: String) {
            val end = System.currentTimeMillis() + 10_000
            while (text !in words() && System.currentTimeMillis() < end) {
                Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
                roots(activity.window.decorView).forEach { it.measureAndLayoutForTest() }
                Thread.sleep(5)
            }
        }
        val english = say(R.string.review_patch_too_large)
        await(english)
        assertTrue("${words()}", english in words())
        RuntimeEnvironment.setQualifiers("de-w411dp-h891dp-420dpi")
        Language.refresh()
        activity.window.decorView.dispatchConfigurationChanged(activity.resources.configuration)
        val german = say(R.string.review_patch_too_large)
        await(german)
        assertTrue("the words are there in both", german != english)
        assertTrue("$german, but on screen ${words()}", german in words())
        scope.cancel()
        controller.pause().stop().destroy()
    }
}
