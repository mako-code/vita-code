package dev.mako.vita.code.home

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.code.ui.thread.SnoozePanel
import dev.mako.vita.protocol.SnoozeSetting
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What the list has at the bottom of the screen: clear of the system's bar and of the tabs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SnoozePanelTest {
    private val clock = BroadcastFrameClock()
    private var time = 0L

    private fun owner(view: View): View? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }

    private fun rest(root: View? = null) = repeat(40) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        time += 16_000_000
        clock.sendFrame(time)
        shadowOf(Looper.getMainLooper()).idle()
        (root as? RootForTest)?.measureAndLayoutForTest()
    }

    @Test fun `without times of its own the panel opens on the ruler, and one option is never a segment`() {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        activity.actionBar?.hide()
        val times = mutableStateOf(emptyList<SnoozeSetting>())
        var picked = 0L
        val recomposer = Recomposer(Dispatchers.Main + clock)
        val frames = CoroutineScope(Dispatchers.Main + clock)
        frames.launch { recomposer.runRecomposeAndApplyChanges() }
        val page = ComposeView(activity)
        page.setParentCompositionContext(recomposer)
        activity.setContentView(page)
        page.setContent { VitaTheme(true) { Box(Modifier.fillMaxSize().background(Vita.colors.sheet)) { SnoozePanel(times.value) { picked = it } } } }
        rest()
        val root = checkNotNull(owner(activity.window.decorView))
        rest(root)
        fun all() = (root as RootForTest).semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
        fun choices() = all().filter { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton }
        fun touch(name: String) {
            all().last { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == name } == true && SemanticsActions.OnClick in node.config }.config[SemanticsActions.OnClick].action!!()
            rest(root)
        }
        fun shot(name: String) = System.getenv("VITA_PICTURES")?.let { folder ->
            val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
            File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
        shot("snooze-without-times")
        assertEquals("one option is a row", 0, choices().size)
        touch("Snooze")
        val ahead = picked - System.currentTimeMillis()
        assertTrue("an hour on, at the next quarter, not ${ahead / 60_000} minutes", ahead in 59 * 60_000L..75 * 60_000L && picked % (15 * 60_000) == 0L)
        touch("Until you wake it"); shot("snooze-until-woken")
        touch("Snooze")
        assertEquals(Forever, picked)
        // A second touch leads back to the time on the ruler.
        touch("Until you wake it"); touch("Snooze")
        assertTrue(picked != Forever)
        times.value = SnoozeSetting.Default
        rest(root)
        assertTrue("the usual times are one choice with it: ${choices().size}", choices().size >= 4)
        shot("snooze-with-times")
        recomposer.cancel()
        frames.cancel()
        controller.pause().stop().destroy()
    }
}
