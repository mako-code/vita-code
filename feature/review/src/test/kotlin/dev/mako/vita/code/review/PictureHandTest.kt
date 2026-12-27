package dev.mako.vita.code.review

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.theme.VitaTheme
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A real finger never goes straight and is never still. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PictureHandTest {
    @Test
    fun `a swipe turns the page, a pull closes, and a hold opens the menu`() {
        val application = RuntimeEnvironment.getApplication()
        shadowOf(application.packageManager).addActivityIfNotPresent(ComponentName(application, ComponentActivity::class.java))
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        lateinit var pages: PagerState
        var closed = 0
        var held = 0
        activity.setTestContent {
            VitaTheme(true) {
                pages = rememberPagerState { 3 }
                HorizontalPager(pages, Modifier.fillMaxSize()) { ZoomImage(null, "Picture $it", dismissable = true, onClose = { closed++ }, onHold = { held++ }) }
            }
        }
        val root = activity.window.decorView
        fun settle(frames: Int) = repeat(frames) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            if (it == 0) root.draw(Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)))
        }
        var since = 0L
        var x = 0f
        var y = 0f
        fun send(action: Int) { MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, x, y, 0).let { root.dispatchTouchEvent(it); it.recycle() }; settle(1) }
        fun down() { x = 700f; y = 1_200f; since = SystemClock.uptimeMillis(); send(MotionEvent.ACTION_DOWN) }
        fun move(by: Float, down: Float) { x += by; y += down; send(MotionEvent.ACTION_MOVE) }
        settle(20)

        // A thumb goes in an arc: a little down at first, then to the side.
        down(); move(-3f, 7f); repeat(12) { move(-45f, if (it < 6) 5f else -5f) }; send(MotionEvent.ACTION_UP); settle(60)
        assertEquals("the next picture", 1 to 0, pages.currentPage to closed)

        // It trembles while it rests. How long a finger is held goes by the clock on the wall.
        down(); repeat(50) { move(0f, if (it % 2 == 0) 3f else -3f); Thread.sleep(16) }; send(MotionEvent.ACTION_UP); settle(30)
        assertEquals("the menu, once", 1 to 0, held to closed)

        // Down at the end of a swipe does not take the picture away from the page.
        down(); repeat(3) { move(-40f, 0f) }; repeat(10) { move(-10f, 60f) }; send(MotionEvent.ACTION_UP); settle(60)
        assertEquals("still open", 0, closed)

        down(); repeat(12) { move(2f, 45f) }; send(MotionEvent.ACTION_UP); settle(10)
        assertEquals("a pull closes", 1, closed)
    }
}
