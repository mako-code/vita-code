package dev.mako.vita.code.ui

import android.app.Application
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.opening.Beneath
import dev.mako.vita.code.ui.opening.LocalOpening
import dev.mako.vita.code.ui.opening.Opening
import dev.mako.vita.code.ui.opening.TabLife
import dev.mako.vita.code.ui.opening.pageWorkOwner
import dev.mako.vita.code.ui.strand.flows
import dev.mako.vita.code.ui.strand.rememberFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What moves without an end takes the phone's battery only while somebody can see it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlowTest {
    @Test
    fun `a thread can load under the launch wave without waking hidden tabs or a background window`() {
        val window = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED } }
        val opening = Opening().apply { life.calm = true }
        lateinit var page: Lifecycle
        lateinit var thread: Lifecycle
        lateinit var hidden: Lifecycle
        val room = Showroom {
            CompositionLocalProvider(LocalLifecycleOwner provides window, LocalOpening provides opening) {
                Beneath(opening) {
                    page = LocalLifecycleOwner.current.lifecycle
                    thread = pageWorkOwner().lifecycle
                    TabLife(selected = false) { hidden = pageWorkOwner().lifecycle }
                }
            }
        }
        try {
            room.frames(2)
            assertEquals(Lifecycle.State.CREATED, page.currentState)
            assertEquals(Lifecycle.State.RESUMED, thread.currentState)
            assertEquals(Lifecycle.State.CREATED, hidden.currentState)
            opening.life.calm = false
            assertEquals(Lifecycle.State.RESUMED, page.currentState)
            assertEquals(Lifecycle.State.CREATED, hidden.currentState)
            window.lifecycle.currentState = Lifecycle.State.CREATED
            assertEquals(Lifecycle.State.CREATED, thread.currentState)
        } finally { room.end() }
    }

    @Test
    fun `no frame is worked out for what nobody sees`() {
        var steps = 0
        var tab by mutableStateOf(true)
        var top by mutableStateOf(true)
        var away by mutableStateOf(0.dp)
        val phone = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED } }
        val room = Showroom {
            CompositionLocalProvider(LocalTabShown provides tab, LocalOnTop provides top, LocalLifecycleOwner provides phone) {
                val flow = rememberFlow { steps++; true }
                Spacer(Modifier.offset(y = away).size(80.dp).flows(flow))
            }
        }
        fun count(): Int { room.millis(100); steps = 0; room.millis(500); return steps }
        fun runs(when_: String) = assertTrue("$when_: ${count()}", count() > 40)
        fun rests(when_: String) = assertEquals(when_, 0, count())
        runs("seen")
        tab = false; rests("another place is shown"); tab = true; runs("back in its place")
        top = false; rests("under another page"); top = true; runs("in front again")
        away = 5_000.dp; rests("scrolled out"); away = 0.dp; runs("scrolled back")
        phone.lifecycle.currentState = Lifecycle.State.STARTED; rests("behind another app, or something of Android over it")
        phone.lifecycle.currentState = Lifecycle.State.CREATED; rests("the screen is off")
        phone.lifecycle.currentState = Lifecycle.State.RESUMED; runs("on again")
        room.end()
    }
}
