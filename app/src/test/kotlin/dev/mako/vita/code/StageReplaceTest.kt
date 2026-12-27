package dev.mako.vita.code

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class StageReplaceTest {
    private lateinit var stage: Stage<String>
    private lateinit var activity: ComponentActivity
    private val button = Rect(10f, 20f, 72f, 82f)

    private fun frames(count: Int) = repeat(count) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
    }

    // Without this Robolectric runs every frame of an animation at once. Its frame clock does not start
    // again for a second test, which is why there is only one.
    @Before fun realFrames() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After fun rushAgain() = ShadowChoreographer.setPaused(false)

    private fun start() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        activity.setContent { VitaTheme { stage = rememberStage(); StageHost(stage, root = {}) { } } }
        frames(5)
        stage.push("new task", button, 20f)
        frames(80)
    }

    @Test
    fun `a screen turns into another and still closes into the button`() {
        start()
        stage.replace("thread")
        assertEquals("nothing of it shows before the first frame", 0f, stage.layers.last().appear.value, 0f)
        assertEquals("thread", stage.top)
        frames(4)
        assertEquals("the old one stays beneath while it fades in", listOf("new task", "thread"), stage.layers.map { it.screen })
        assertTrue(stage.layers.last().appear.value in 0.01f..0.99f)
        frames(80)
        assertEquals(listOf("thread"), stage.layers.map { it.screen })
        assertEquals(button, stage.layers.single().origin)
        activity.onBackPressedDispatcher.onBackPressed()
        frames(80)
        assertTrue(stage.layers.isEmpty())

        // Back in the middle of it closes both.
        stage.push("new task", button, 20f)
        frames(80)
        stage.replace("thread")
        frames(3)
        activity.onBackPressedDispatcher.onBackPressed()
        frames(100)
        assertTrue(stage.layers.isEmpty())
    }
}
