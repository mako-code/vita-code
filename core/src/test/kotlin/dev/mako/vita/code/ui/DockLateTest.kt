package dev.mako.vita.code.ui

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.dock.DockForm
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.dock.DockRoom
import dev.mako.vita.code.ui.dock.PageDock
import dev.mako.vita.code.ui.dock.PlacesNow
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.VitaTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val LocalNews = compositionLocalOf { 0 }

/** A chat that is opened from outside while its agent writes: its message box takes long to build, and the page around it never rests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DockLateTest {
    private lateinit var stage: Stage<String>
    private lateinit var room: Showroom
    private var news by mutableIntStateOf(0)
    /** What the page provides changes with it, and not only the page. */
    private var provides = true
    private var chosen = -1

    /** The page itself is there. What it has for the bar comes after it. */
    private var stands = false

    /** How many parts of the message box were made, those that were thrown away among them. */
    private var built = 0
    private val density get() = (room.root as View).resources.displayMetrics.density

    /** A part of the message box that takes a while. */
    @Composable
    private fun Slow(millis: Int) {
        remember { built++; val end = System.nanoTime() + millis * 1_000_000L; while (System.nanoTime() < end) Unit }
        Box(Modifier.fillMaxWidth())
    }

    @Composable
    private fun Chat(parts: Int) = Column(Modifier.fillMaxSize()) {
        SideEffect { stands = true }
        Box(Modifier.weight(1f))
        CompositionLocalProvider(LocalNews provides if (provides) news else news * 0) {
            PageDock { Box(Modifier.fillMaxWidth().height(96.dp)) { repeat(parts) { Slow(3) } } }
            DockRoom()
        }
    }

    private fun start(parts: Int) {
        room = Showroom {
            VitaTheme(true) {
                stage = rememberStage(guess = { with(androidx.compose.ui.unit.Density(2.625f)) { 96.dp.roundToPx() } })
                DockHost(stage) {
                    StageHost(stage, root = {
                        PageDock(remember { DockForm.Places(listOf(Tab("Home", Icons.Home), Tab("Threads", Icons.Threads)), 0, { PlacesNow() }, {}) { chosen = it } })
                        Box(Modifier.fillMaxSize())
                    }) { Chat(parts) }
                }
            }
        }
        room.millis(300)
    }

    @After fun end() = room.end()

    private val chat get() = stage.layers.last().dock

    @Test
    fun `its message box comes, however often the page is composed`() {
        provides = false
        comes()
    }

    @Test
    fun `its message box comes, however much goes on around it`() = comes()

    @Test
    fun `its message box comes on a page that rests`() = comes(rests = true)

    @Test
    fun `a page that changes while it is built comes, too`() = comes(restless = true)

    private fun comes(rests: Boolean = false, restless: Boolean = false) {
        start(parts = 40)
        stage.push("chat")
        var there = -1
        for (frame in 0 until 480) {
            if (!rests && (stands || restless)) news++
            room.frames()
            if (chat.ready.value >= 0.99f) { there = frame; break }
        }
        println("rests $rests, restless $restless, provides $provides: measured ${chat.measured}, ready ${chat.ready.value}, in frame $there, $built parts made")
        assertTrue("the box is there within a second and a half, was in frame $there", there in 0..180)
    }

    @Test
    fun `nothing of the page beneath stands in a bar that has the size of the new one`() {
        start(parts = 600)
        stage.push("chat")
        val wrong = ArrayList<String>()
        for (frame in 0 until 240) {
            room.frames()
            val shape = chat.shape ?: continue
            shape.update()
            val places = shape.seen(stage.dock)
            // On its way the old words go. Once the bar is as wide as the new page wants it, they are gone.
            if (shape.wide > 0.98f * shape.full && places > 0.02f) wrong += "$frame: ${(places * 100).toInt()} %"
        }
        assertEquals("the places in the bar of the chat", emptyList<String>(), wrong)
    }

    @Test
    fun `a touch on a bar that still waits for its page opens nothing of the page beneath`() {
        start(parts = 600)
        stage.push("chat")
        var frames = 0
        while (!stands && frames++ < 60) room.frames()
        room.frames(2)
        assertFalse("still building", chat.measured)
        val view = room.root as View
        val card = stage.dockPlace!!.card()
        val held = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            MotionEvent.obtain(held, SystemClock.uptimeMillis(), action, card.center.x - 20 * density, card.bottom - 26 * density, 0).let { view.dispatchTouchEvent(it); it.recycle() }
            room.frames(2)
        }
        room.millis(200)
        assertFalse("the places stay closed", stage.dock.capsule!!.opened)
        assertEquals(-1, chosen)
    }
}
