package dev.mako.vita.code.live.browser

import android.app.Application
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** When a page of a computer's localhost ends while the app is out of sight. The page itself needs Android's own web view. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LocalPreviewTest {
    private val app = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
    private var fetches by mutableStateOf(false)
    private fun passes(seconds: Long) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(seconds))
    }

    @Test
    fun `it ends after a while out of sight, and never while somebody looks or it still fetches something`() {
        app.lifecycle.currentState = Lifecycle.State.RESUMED
        val stays = CoroutineScope(Dispatchers.Main).launch { app.lifecycle.awaitAway(60_000) { fetches } }
        passes(600)
        assertFalse("in front", stays.isCompleted)
        app.lifecycle.currentState = Lifecycle.State.STARTED
        passes(600)
        assertFalse("beside another app", stays.isCompleted)
        repeat(3) {
            app.lifecycle.currentState = Lifecycle.State.CREATED
            passes(50)
            app.lifecycle.currentState = Lifecycle.State.RESUMED
            passes(50)
        }
        assertFalse("only away for a moment, again and again", stays.isCompleted)
        fetches = true
        app.lifecycle.currentState = Lifecycle.State.CREATED
        passes(600)
        assertFalse("a file is on its way", stays.isCompleted)
        fetches = false
        passes(50)
        assertFalse(stays.isCompleted)
        passes(20)
        assertTrue(stays.isCompleted)
    }
}
