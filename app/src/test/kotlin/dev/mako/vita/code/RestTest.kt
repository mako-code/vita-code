package dev.mako.vita.code

import android.app.Application
import android.content.ComponentName
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.Home
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Room
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.SheetStack
import dev.mako.vita.code.ui.ToastState
import dev.mako.vita.code.ui.Workspace
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

/** With animations off, no layout may go on asking for frames, or it would empty the battery. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], application = Application::class, qualifiers = "w673dp-h841dp-port-mdpi")
class RestTest {
    @Test
    fun `every layout comes to rest`() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        val graph = Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }))
        lateinit var space: Workspace
        var composed = 0
        activity.setContent {
            CompositionLocalProvider(LocalGraph provides graph) {
                VitaTheme(true) {
                    val main = rememberStage<Route>()
                    val side = rememberStage<Route>()
                    val over = rememberStage<Route>()
                    space = remember { Workspace(main, side, over, SheetStack(), ToastState()).also { it.room = Room.Rail } }
                    SideEffect { composed++ }
                    CompositionLocalProvider(LocalNavigator provides space.fromOutside) { dev.mako.vita.code.ui.SheetHost(space.sheets) { Home(space, null) } }
                }
            }
        }
        fun frames(count: Int) = repeat(count) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            Thread.sleep(2)
        }
        val report = ArrayList<String>()
        fun rests(name: String) {
            frames(200)
            // A page that is at rest neither has work left nor waits for the next frame.
            val awake = (1..20).count { frames(1); Recomposer.runningRecomposers.value.any { it.hasPendingWork } }
            report += "$name $awake"
        }
        val thread = Route.Thread("e", "t", "A thread")
        rests("rail")
        space.main.show(thread); space.toggleList(); rests("list over the page")
        space.closeList(); rests("page")
        space.resize(Room.Two); rests("side by side")
        space.toggleList(); rests("list hidden")
        space.toggleList(); space.resize(Room.Three); space.fromMain.open(Route.Review("e", "t")); rests("three")
        println("awake frames of 20: $report, composed $composed")
        assertEquals(emptyList<String>(), report.filterNot { it.endsWith(" 0") })
    }
}
