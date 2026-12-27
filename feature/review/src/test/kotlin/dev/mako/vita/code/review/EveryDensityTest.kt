package dev.mako.vita.code.review

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.theme.VitaTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EveryDensityTest {
    /** Lengths in pixels are not exact in most of them, and two parts of a short bar may come out a hair too long for it. */
    @Test
    fun `a small change beside a large one can be drawn on every screen`() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        // The words of the bar come from there.
        Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default))
        activity.setTestContent {
            VitaTheme(true) {
                Box {
                    // Even a row being squeezed to nothing during a pane change may draw.
                    for (available in 0..16) {
                        ShareBar(3, 2, 2_000, Modifier.width(available.dp))
                        ShareBar(0, 3, 10, Modifier.width(available.dp))
                    }
                    for (dpi in 120..800) CompositionLocalProvider(LocalDensity provides Density(dpi / 160f)) { ShareBar(3, 2, 2_000) }
                }
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
        val root = activity.window.decorView
        root.draw(Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)))
    }
}
