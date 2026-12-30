package dev.mako.vita.code.review

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.MediaHost
import dev.mako.vita.code.ui.theme.VitaTheme
import java.io.File
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** A real finger never goes straight and is never still. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PictureHandTest {
    @Test
    fun `a missing attachment can be retried and dismissed in the same window`() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        OnePage().use { page ->
            val file = File(page.app.cacheDir, "late-attachment.png")
            val showing = mutableStateOf(true)
            lateinit var back: OnBackPressedDispatcher
            try {
                page.show {
                    back = LocalOnBackPressedDispatcherOwner.current!!.onBackPressedDispatcher
                    MediaHost {
                        if (showing.value) Gallery(listOf(GalleryItem(file.name, file)), 0) { showing.value = false }
                    }
                }
                page.until { "Try again" in page.words() }
                assertTrue("Close" in page.words())
                val picture = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
                file.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
                page.tap("Try again")
                // Check the activity window actually painted the picture, not just that the request finished.
                val root = page.views().first()
                val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(pixel).apply { translate(-root.width / 2f, -root.height / 2f) }
                page.until { root.draw(canvas); pixel.getPixel(0, 0) == Color.GREEN }
                assertEquals("the restored picture is visible", Color.GREEN, pixel.getPixel(0, 0))
                assertTrue("Close" in page.words() && "Try again" !in page.words())
                back.onBackPressed()
                page.frames()
                assertFalse(showing.value)
                assertFalse("Close" in page.words())
            } finally { file.delete() }
        }
    }

    /** A finger on the whole window. Each event takes one frame. */
    private class Finger(private val page: OnePage) {
        private val root = page.views().first()
        private var since = 0L
        private var x = 0f
        private var y = 0f
        private fun send(action: Int) {
            MotionEvent.obtain(since, SystemClock.uptimeMillis(), action, x, y, 0).let { root.dispatchTouchEvent(it); it.recycle() }
            page.frames(1)
        }
        fun down(atX: Float = root.width / 2f, atY: Float = root.height / 2f) { x = atX; y = atY; since = SystemClock.uptimeMillis(); send(MotionEvent.ACTION_DOWN) }
        fun move(by: Float, down: Float) { x += by; y += down; send(MotionEvent.ACTION_MOVE) }
        fun up() = send(MotionEvent.ACTION_UP)
        fun doubleTap() { down(); up(); page.frames(4); down(); up(); page.frames(60) }
    }

    private fun OnePage.green(name: String) = File(app.cacheDir, name).also { file ->
        val picture = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        file.outputStream().use { assertTrue(picture.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    }

    private fun OnePage.middle(): Int {
        val root = views().first()
        val pixel = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(pixel).apply { translate(-root.width / 2f, -root.height / 2f) })
        return pixel.getPixel(0, 0)
    }

    @Test
    fun `a zoomed picture stays on screen when the finger that moved it goes up`() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        OnePage().use { page ->
            val file = page.green("zoomed.png")
            try {
                page.show { MediaHost { Gallery(listOf(GalleryItem(file.name, file)), 0) {} } }
                page.until { page.middle() == Color.GREEN }
                val finger = Finger(page)
                finger.doubleTap()
                assertEquals("zoomed in", Color.GREEN, page.middle())
                finger.down(); repeat(5) { finger.move(12f, 8f) }; finger.up()
                page.frames()
                assertEquals("still there after the drag", Color.GREEN, page.middle())
                finger.doubleTap()
                assertEquals("and back at its own size", Color.GREEN, page.middle())
            } finally { file.delete() }
        }
    }

    @Test
    fun `a zoomed picture that gets a new address does not hold the pager`() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        OnePage().use { page ->
            val before = page.green("before.png")
            val after = page.green("after.png")
            val model = mutableStateOf(before)
            try {
                page.show { MediaHost { Gallery(listOf(GalleryItem("one", model.value), GalleryItem("two", after)), 0) {} } }
                page.until { page.middle() == Color.GREEN }
                val finger = Finger(page)
                fun swipe() { finger.down(700f, 1_200f); repeat(12) { finger.move(-45f, 0f) }; finger.up(); page.frames(60) }
                val second = say(R.string.review_position, "2", "2")
                finger.doubleTap()
                swipe()
                assertFalse("a zoomed picture is moved, not turned", second in page.words())
                model.value = after
                page.frames()
                swipe()
                assertTrue("${page.words()}", second in page.words())
            } finally { before.delete(); after.delete() }
        }
    }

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
        val canvas = Canvas(Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888))
        fun settle(frames: Int) = repeat(frames) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            if (it == 0) root.draw(canvas)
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

        // It trembles while it rests. How long a finger is held goes by the clock of the page, 16 ms for each move.
        down(); repeat(50) { move(0f, if (it % 2 == 0) 3f else -3f) }; send(MotionEvent.ACTION_UP); settle(30)
        assertEquals("the menu, once", 1 to 0, held to closed)

        // Down at the end of a swipe does not take the picture away from the page.
        down(); repeat(3) { move(-40f, 0f) }; repeat(10) { move(-10f, 60f) }; send(MotionEvent.ACTION_UP); settle(60)
        assertEquals("still open", 0, closed)

        down(); repeat(12) { move(2f, 45f) }; send(MotionEvent.ACTION_UP); settle(10)
        assertEquals("a pull closes", 1, closed)
    }
}
