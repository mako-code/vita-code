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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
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
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.time.Duration

/** What a page can do, in the bar. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w360dp-h900dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DockActionsTest {
    @Test
    fun `every word can be read at any size, and choices grow out of their button`() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.actionBar?.hide()
        var from: Origin? = null
        var ran = 0
        val forms = listOf(
            DockForm.Actions(DockAct("Ask the agent") { ran++ }, DockAct("Review") { }, DockAct("Merge", menu = { from = it }) { error("the menu is all it does") }),
            DockForm.Actions(null, DockAct("Quote") { }, DockAct("Comment") { }),
            DockForm.Actions(DockAct("Agenten fragen") { }, DockAct("\u00c4nderungen ansehen") { }, DockAct("Zusammenf\u00fchren, sobald bereit") { }),
        )
        activity.setTestContent {
            val density = LocalDensity.current
            VitaTheme(true) {
                Column(Modifier.fillMaxSize().background(Vita.colors.ground)) {
                    for (font in listOf(1f, 2f)) CompositionLocalProvider(LocalDensity provides Density(density.density, font)) { forms.forEach { PageDock(it) } }
                }
            }
        }
        fun roots(view: View = activity.window.decorView): List<RootForTest> =
            (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()
        repeat(20) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            roots().forEach { it.measureAndLayoutForTest() }
        }
        System.getenv("VITA_PICTURES")?.let(::File)?.let { folder ->
            val root = activity.window.decorView
            val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(picture))
            folder.mkdirs()
            File(folder, "actions.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        val texts = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.config.getOrNull(SemanticsProperties.Text) != null }
        assertEquals(16, texts.size)
        for (node in texts) {
            val layouts = ArrayList<TextLayoutResult>()
            node.config[SemanticsActions.GetTextLayoutResult].action!!(layouts)
            val words = node.config[SemanticsProperties.Text].joinToString()
            assertFalse("“$words” is whole", layouts.single().let { (0 until it.lineCount).any(it::isLineEllipsized) })
        }
        fun tap(words: String) = texts.first { node -> node.config[SemanticsProperties.Text].any { it.text == words } }.let { node ->
            generateSequence<SemanticsNode>(node) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick) != null }
        }.config[SemanticsActions.OnClick].action!!()
        tap("Ask the agent"); assertEquals(1, ran)
        tap("Merge"); assertTrue("the menu knows its button", from?.place?.isAttached == true)
        controller.pause().stop().destroy()
    }
}
