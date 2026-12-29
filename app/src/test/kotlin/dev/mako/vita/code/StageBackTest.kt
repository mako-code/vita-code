package dev.mako.vita.code

import android.app.Application
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.runtime.snapshots.Snapshot
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StageBackTest {
    @Test
    fun `each press of the Back button closes one screen`() = withTestActivity { activity ->
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        lateinit var stage: Stage<String>
        activity.setContent { VitaTheme { stage = rememberStage(); StageHost(stage, root = {}) { } } }
        fun frames(count: Int = 60) = repeat(count) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        }
        fun back() = activity.onBackPressedDispatcher.onBackPressed().also { frames() }
        frames()
        for (screen in listOf("a", "b")) stage.push(screen).also { frames() }
        back()
        assertEquals("a", stage.top)
        stage.push("c")
        frames()
        back()
        assertEquals("a", stage.top)
        stage.push("d")
        frames(3)
        back()
        assertEquals("a", stage.top)
        back()
        assertEquals(null, stage.top)
        stage.push("e")
        frames()
        back()
        assertEquals(null, stage.top)
    }
}
