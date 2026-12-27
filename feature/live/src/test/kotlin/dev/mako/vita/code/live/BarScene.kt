package dev.mako.vita.code.live

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import dev.mako.vita.code.ui.dock.DockHost
import dev.mako.vita.code.ui.menu.MenuHost
import dev.mako.vita.code.ui.menu.Menus
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer

/** A page over the one bar, with menus above it, on a clock the test turns. */
internal class BarScene(dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, page: @Composable () -> Unit) {
    private val controller = run {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }
    val menus = Menus()
    val root: View get() = controller.get().window.decorView
    private val clock = BroadcastFrameClock()
    private var nanos = 0L
    private val scope = CoroutineScope(Dispatchers.Main + clock)
    private val recomposer = Recomposer(scope.coroutineContext)

    init {
        controller.get().actionBar?.hide()
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        controller.get().setContent(recomposer) {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, font), LocalLayoutDirection provides if (rtl) LayoutDirection.Rtl else LayoutDirection.Ltr) {
                VitaTheme(dark) {
                    val stage = rememberStage<Unit>()
                    Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { MenuHost(menus) { DockHost(stage) { StageHost(stage, root = { page() }) { } } } }
                }
            }
        }
        turn(20)
    }

    fun turn(frames: Int) = repeat(frames) {
        Snapshot.sendApplyNotifications()
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        nanos += 16_666_667
        clock.sendFrame(nanos)
        shadowOf(Looper.getMainLooper()).idle()
        owner(root)?.measureAndLayoutForTest()
    }

    fun owner(view: View): RootForTest? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }

    fun shot(name: String) {
        val folder = File(System.getenv("VITA_PICTURES") ?: return).apply { mkdirs() }
        val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
        File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    fun end() {
        recomposer.cancel()
        scope.cancel()
        controller.pause().stop().destroy()
    }
}
