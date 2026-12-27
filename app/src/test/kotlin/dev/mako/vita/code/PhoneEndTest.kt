package dev.mako.vita.code

import android.view.ViewGroup
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Several phones in one process. Each has to leave it as the next one needs it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneEndTest {
    // None of these ends its phone, as when an assertion fails. Whichever comes next has to draw all the same.
    @Test fun `the first phone draws and is left behind`() = drawsAndIsLeft()
    @Test fun `the second phone draws and is left behind`() = drawsAndIsLeft()
    @Test fun `the third phone draws and is left behind`() = drawsAndIsLeft()

    private fun drawsAndIsLeft() {
        val phone = Phone()
        left?.let { assertTrue("the phone before it works on", it.isCompleted) }
        left = phone.app.scope.coroutineContext.job
        phone.activity.addContentView(ComposeView(phone.activity).apply {
            setContent {
                var frames by remember { mutableIntStateOf(0) }
                LaunchedEffect(Unit) { while (true) withFrameNanos { frames++ } }
                BasicText(if (frames < 10) "waiting" else "ten frames")
            }
        }, ViewGroup.LayoutParams(200, 200))
        phone.until("ten frames", 10_000) { phone.sees("ten frames") }
    }

    @Test
    fun `the end waits for work that needs the main thread`() {
        val phone = Phone()
        val cleaned = AtomicBoolean()
        val late = AtomicBoolean()
        val working = phone.app.scope.launch {
            try { awaitCancellation() } finally {
                withContext(NonCancellable + Dispatchers.Main) { delay(2_000); cleaned.set(true) }
            }
        }
        phone.app.scope.launch(Dispatchers.Main) { delay(500); late.set(true) }
        phone.turn(100)
        val screen = phone.activity
        phone.end()
        assertTrue("the work is over", working.isCompleted)
        assertTrue("it could clean up", cleaned.get())
        assertFalse("what was only planned never ran", late.get())
        assertEquals(Lifecycle.State.DESTROYED, screen.lifecycle.currentState)
        phone.end()
    }

    /** AndroidX counts these to know whether the process is seen. One too many and it is wrong for good. */
    @Test
    fun `a screen is paused and stopped once however it ends`() {
        val phone = Phone()
        val heard = ArrayList<String>()
        phone.activity.lifecycle.addObserver(LifecycleEventObserver { _, event -> heard += event.name })
        heard.clear()
        phone.leave()
        phone.end()
        phone.end()
        assertEquals(listOf("ON_PAUSE", "ON_STOP", "ON_DESTROY"), heard)
    }

    @Test
    fun `a failed test still ends its phone and keeps its own failure`() {
        val wrong = AssertionError("wrong")
        lateinit var phone: Phone
        val seen = try {
            withTestPhone { phone = this; throw wrong }
            null
        } catch (failure: AssertionError) { failure }
        if (seen == null) fail("The failure was lost")
        assertSame(wrong, seen)
        assertEquals(Lifecycle.State.DESTROYED, phone.activity.lifecycle.currentState)
    }

    private companion object {
        var left: Job? = null
    }
}
