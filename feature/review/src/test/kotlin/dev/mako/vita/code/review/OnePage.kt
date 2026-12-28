package dev.mako.vita.code.review

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetHost
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

/** One page of the app, without a computer behind it. What is on it is found and touched by its words. */
internal class OnePage : Navigator, AutoCloseable {
    val app: Application = RuntimeEnvironment.getApplication()
    private val controller = run {
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val graph = Graph(controller.get(), scope)
    val toasts = ArrayList<String>()

    override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
    override fun back() = Unit
    override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
    override fun toast(message: String, action: String?, onAction: () -> Unit) { toasts += message }

    fun show(content: @Composable () -> Unit) {
        controller.get().setTestContent {
            VitaTheme(true) {
                CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides this) { SheetHost(SheetStack()) { content() } }
            }
        }
        frames()
    }

    fun views(view: View = controller.get().window.decorView): List<View> =
        listOf(view) + if (view is ViewGroup) (0 until view.childCount).flatMap { views(view.getChildAt(it)) } else emptyList()

    private fun nodes(): List<SemanticsNode> = views().filterIsInstance<RootForTest>().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
    private fun said(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
    fun words(): List<String> = nodes().flatMap(::said)

    fun tap(words: String) {
        val found = nodes().firstOrNull { words in said(it) } ?: error("Nothing says $words, only ${words()}")
        generateSequence(found) { it.parent }.firstNotNullOf { it.config.getOrNull(SemanticsActions.OnClick)?.action }()
    }

    /**
     * Moves the page and its clock on by as many [pictures], as fast as this computer can. Animations, delays and effects
     * all go by that clock. For what the disk or another thread brings, wait with [until].
     */
    fun frames(pictures: Int = 40) = repeat(pictures) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        views().filterIsInstance<RootForTest>().forEach { it.measureAndLayoutForTest() }
    }

    /** As [frames], and the disk and other threads have their turn after each. */
    fun turn(pictures: Int = 40) = repeat(pictures) {
        frames(1)
        Thread.sleep(4)
    }

    /** Goes on until [met], or for some seconds at most. */
    fun until(met: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!met() && System.currentTimeMillis() < end) turn(4)
    }

    fun leave() { controller.pause().stop(); frames() }
    fun returnToPage() { controller.restart().start().resume().visible(); frames() }

    override fun close() {
        scope.cancel()
        controller.pause().stop().destroy()
    }
}
