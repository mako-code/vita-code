package dev.mako.vita.code.ui

import android.app.Application
import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.dock.Knob
import dev.mako.vita.code.ui.dock.Signs
import dev.mako.vita.code.ui.dock.dockKnob
import dev.mako.vita.code.ui.dock.DockAct
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.dock.DockRoom
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.PlacesNow
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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
import java.io.File
import java.time.Duration
import kotlin.math.abs

/** The one bar over pages that open and close, on a small stage of its own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DockStageTest {
    private lateinit var controller: ActivityController<ComponentActivity>
    private val activity get() = controller.get()
    @After fun end() { if (::controller.isInitialized) controller.pause().stop().destroy() }
    private lateinit var stage: Stage<String>
    private var composed = 0
    private var measured = 0
    private val density get() = activity.resources.displayMetrics.density

    private fun frames(count: Int) = repeat(count) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        roots().forEach { it.measureAndLayoutForTest() }
    }

    private fun roots(view: View = activity.window.decorView): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

    private fun nodes(): List<SemanticsNode> = roots().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
    private fun words(): List<String> = nodes().flatMap { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    private fun tap(name: String) = nodes().last { node -> name in node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && node.config.getOrNull(SemanticsActions.OnClick) != null }.config[SemanticsActions.OnClick].action!!()

    private fun card(): Rect = stage.dockPlace!!.card()
    private fun tall() = card().height / density

    private fun shot(name: String) {
        val folder = System.getenv("VITA_PICTURES")?.let(::File) ?: return
        val root = activity.window.decorView
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(picture))
        folder.mkdirs()
        File(folder, "dock-$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    @androidx.compose.runtime.Composable
    private fun Send(modifier: Modifier) = Box(modifier.padding(4.dp).dockKnob(remember { Knob(Color.White, Color.Black, Signs.arrow, 40.dp, 20.dp, 9.5.dp) }).size(48.dp), Alignment.Center) { Box(Modifier.size(40.dp).background(Color.White, CircleShape)) }

    private var sheet: Bitmap? = null

    /** What the bar shows in its lower 48 dp: how much of it is white, and how much differs from its ground at all. */
    private fun seen(): Pair<Int, Int> {
        val root = activity.window.decorView
        val card = card()
        val picture = sheet ?: Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { sheet = it }
        // All of it draws, and only the bar is filled in.
        root.draw(Canvas(picture).apply { clipRect(card.left, card.top, card.right, card.bottom); drawColor(0, PorterDuff.Mode.CLEAR) })
        var white = 0
        var signs = 0
        val ground = picture.getPixel(card.center.x.toInt(), (card.bottom - 3 * density).toInt())
        for (y in (card.bottom - 44 * density).toInt() until (card.bottom - 8 * density).toInt() step 3) for (x in (card.left + 16 * density).toInt() until (card.right - 8 * density).toInt() step 3) {
            val pixel = picture.getPixel(x, y)
            if (android.graphics.Color.red(pixel) > 250) white++
            if (abs(android.graphics.Color.red(pixel) - android.graphics.Color.red(ground)) > 14) signs++
        }
        return white to signs
    }

    private fun near(what: String, wanted: Float, is_: Float) = assertTrue("$what: wanted about $wanted, is $is_", abs(wanted - is_) < 1.5f)

    private fun start() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        activity.actionBar?.hide()
        activity.setTestContent {
            VitaTheme(true) {
                stage = rememberStage({ it == "new" })
                DockHost(stage) {
                    StageHost(stage, root = {
                        Box(Modifier.fillMaxSize()) {
                            Text("Two working, one waits for you", Vita.type.headline, Modifier.padding(24.dp, 120.dp))
                            PageDock(remember { DockForm.Places(listOf(Tab("Home", Icons.Home), Tab("Threads", Icons.Threads)), 0, { PlacesNow() }, { stage.push("new") }) {} })
                        }
                    }) { screen ->
                        when (screen) {
                            "chat" -> Column(Modifier.fillMaxSize().layout { measurable, constraints -> measured++; measurable.measure(constraints).let { layout(it.width, it.height) { it.place(0, 0) } } }) {
                                SideEffect { composed++ }
                                Text("The chat", Vita.type.headline, Modifier.weight(1f).padding(24.dp, 60.dp))
                                PageDock { Box(Modifier.fillMaxWidth().height(120.dp)) { Text("Reply", Vita.type.body, Modifier.padding(20.dp)); Send(Modifier.align(Alignment.BottomEnd)) } }
                                DockRoom()
                            }
                            "new" -> PageDock { Box(Modifier.fillMaxWidth().height(320.dp)) { Text("What should happen?", Vita.type.body, Modifier.padding(20.dp)); Send(Modifier.align(Alignment.BottomEnd)) } }
                            "pull" -> Box(Modifier.fillMaxSize()) {
                                Text("The pull request", Vita.type.headline, Modifier.padding(24.dp, 60.dp))
                                PageDock(remember { DockForm.Actions(DockAct("Ask the agent") {}, DockAct("Review") {}, DockAct("Merge") {}) })
                            }
                            else -> Box(Modifier.fillMaxSize().background(Vita.colors.ground), Alignment.Center) { Text("Settings", Vita.type.headline) }
                        }
                    }
                }
            }
        }
        frames(60)
    }

    private fun back(progress: Float) = activity.onBackPressedDispatcher.run {
        dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, BackEventCompat.EDGE_LEFT))
        frames(2)
        dispatchOnBackProgressed(BackEventCompat(300f, 900f, progress, BackEventCompat.EDGE_LEFT))
        frames(3)
    }

    @Test
    fun `the bar goes with the pages`() {
        start()
        near("the capsule", 52f, tall())
        assertTrue("it is as wide as what is in it: ${card().width / density}", card().width / density in 130f..210f)
        assertTrue(words().containsAll(listOf("Home", "New thread")))
        shot("capsule")

        // Into a chat: it grows with the page, which is laid out for the end from the start.
        stage.push("chat", Rect(40f, 900f, 1000f, 1100f), 60f)
        val seen = ArrayList<Float>()
        var builtAt = -1
        repeat(70) { frames(1); seen += tall(); if (composed > 0 && builtAt < 0) { builtAt = it; composed = 0; measured = 0 }; if (it == builtAt + 5) shot("to-chat") }
        near("chat", 120f, tall())
        near("over the whole width", 411f - 24f, card().width / density)
        println("heights ${seen.map { it.toInt() }}, built in frame $builtAt, composed again $composed, measured again $measured")
        assertTrue("there is a way between", seen.any { it in 60f..112f })
        assertTrue("no jumps", seen.zipWithNext().all { (a, b) -> abs(a - b) < 18f })
        assertEquals("the page is not composed again", 0, composed)
        assertTrue("nor measured once it stands: $measured", measured <= 2)
        assertTrue("Reply" in words()); assertFalse("the places are not there for TalkBack", "Home" in words())
        shot("chat")

        // Held half way, the bar is held with the page. Let go, both return.
        back(0.9f)
        val held = tall()
        assertTrue("it gives way: $held", held in 80f..118f)
        frames(20)
        near("and stays there", held, tall())
        shot("back-held")
        activity.onBackPressedDispatcher.dispatchOnBackCancelled()
        frames(60)
        near("back in the chat", 120f, tall())
        assertEquals("chat", stage.top)
        activity.onBackPressedDispatcher.onBackPressed()
        frames(80)
        near("the capsule again", 52f, tall())
        assertTrue(stage.layers.isEmpty() && "Home" in words())

        // The plus opens the bar itself, over the page. There is always something in it, and white is only what sends.
        assertEquals("nothing in the capsule is white", 0, seen().first)
        tap("New thread")
        val there = (0 until 24).map { frames(1); if (it == 9) shot("to-new"); seen() }
        println("white and signs in every frame: $there")
        assertTrue("never empty: $there", there.all { it.second > 0 })
        frames(60)
        assertTrue("the button is white there", seen().first > 20)
        near("a new thread", 320f, tall())
        assertTrue("What should happen?" in words())
        shot("new")
        // It is pulled down a little, and returns.
        val layer = stage.layers.single()
        stage.pull(layer, 0.2f); frames(1)
        assertTrue("it follows: ${tall()}", tall() in 262f..278f)
        stage.letGo(layer, 0f, 0f); frames(60)
        near("not far enough", 320f, tall())
        stage.pull(layer, 0.45f); frames(1); stage.letGo(layer, 0f, 0f)
        frames(6)
        val folding = tall()
        // Caught on its way: the plus again, and again back.
        tap("New thread"); frames(80)
        near("caught while it folded at $folding", 320f, tall())
        assertEquals(1, stage.layers.count { !it.leaving })
        shot("new-again")

        // What was written becomes a page that grows out of the bar.
        val from = card()
        stage.replace("chat")
        assertEquals("it grows out of the bar", from.top, stage.layers.last().origin!!.top, 2f)
        frames(12); shot("sent"); frames(80)
        near("the chat of the new thread", 120f, tall())
        assertEquals(listOf("chat"), stage.layers.map { it.screen })
        activity.onBackPressedDispatcher.onBackPressed(); frames(80)
        near("and out of it", 52f, tall())

        // Turned back in the middle of that.
        tap("New thread"); frames(60); stage.replace("chat"); frames(5)
        activity.onBackPressedDispatcher.onBackPressed()
        val way = (0 until 80).map { frames(1); tall() }
        assertTrue("no jumps on the way back: ${way.map { it.toInt() }}", way.zipWithNext().all { (a, b) -> abs(a - b) < 60f })
        near("all of it folds", 52f, tall())
        assertTrue(stage.layers.isEmpty())

        // A page without one, and one with something to do.
        stage.push("settings"); frames(80)
        assertTrue("it is gone: ${stage.dockTaken}", stage.dockTaken < 3 * density)
        shot("none")
        stage.pop(); frames(80)
        near("it is back", 52f, tall())
        stage.push("pull"); frames(80)
        near("actions", 66f, tall()); assertTrue("Merge" in words())
        shot("actions")
    }
}
