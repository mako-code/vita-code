package dev.mako.vita.code.ui

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.PorterDuff
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.BackEventCompat
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.ComposeView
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

/** Draws something that moves, frame by frame at 120 a second, on a clock that the test turns. */
internal class Showroom(still: Boolean = false, content: @Composable () -> Unit) {
    private val clock = BroadcastFrameClock()
    private var nanos = 0L
    private val controller = run {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }
    private val scale = object : MotionDurationScale { override val scaleFactor = if (still) 0f else 1f }
    val scope = CoroutineScope(Dispatchers.Main + clock + scale)
    private val recomposer = Recomposer(scope.coroutineContext)
    private val page = ComposeView(controller.get())
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    init {
        controller.get().actionBar?.hide()
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        page.setParentCompositionContext(recomposer)
        controller.get().setContentView(page)
        page.setContent(content)
        frames(4)
    }

    private fun owner(view: View): RootForTest? = if (view is RootForTest) view else (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { owner(group.getChildAt(it)) } }
    val root: RootForTest get() = owner(page)!!

    fun frames(count: Int = 1) = repeat(count) {
        val looper = shadowOf(Looper.getMainLooper())
        Snapshot.sendApplyNotifications()
        looper.idleFor(Duration.ofMillis(8))
        nanos += 8_333_333
        clock.sendFrame(nanos)
        looper.idle()
        root.measureAndLayoutForTest()
    }

    /** Something asks for another frame. */
    val moves: Boolean get() = clock.hasAwaiters

    /** The user's Back, as the window hears it. */
    fun back() = controller.get().onBackPressedDispatcher.onBackPressed()

    /** The back gesture, held after [progress] of its way. Called again, the finger goes on. */
    fun holdBack(progress: Float) = controller.get().onBackPressedDispatcher.run {
        if (!backs) dispatchOnBackStarted(BackEventCompat(0f, 900f, 0f, BackEventCompat.EDGE_LEFT))
        backs = true
        frames()
        dispatchOnBackProgressed(BackEventCompat(progress * 1_000f, 900f, progress, BackEventCompat.EDGE_LEFT))
        frames()
    }
    fun letBack(goes: Boolean) = controller.get().onBackPressedDispatcher.run { backs = false; if (goes) onBackPressed() else dispatchOnBackCancelled() }
    private var backs = false

    /** From now on somebody uses a real keyboard, or their fingers again. */
    fun keyboard(there: Boolean) {
        android.app.Instrumentation().setInTouchMode(!there)
        // Android tells every window that is there already, which nobody does here.
        (root as ViewTreeObserver.OnTouchModeChangeListener).onTouchModeChanged(!there)
        frames(2)
    }

    /** A real key, pressed and let go. */
    fun key(code: Int) {
        for (action in 0..1) (root as View).dispatchKeyEvent(KeyEvent(action, code))
        frames(2)
    }

    /** One notch of a mouse wheel at this place, up or down. */
    fun wheel(x: Float, y: Float, up: Boolean) {
        val now = SystemClock.uptimeMillis()
        val pointer = MotionEvent.PointerProperties().apply { id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE }
        val at = MotionEvent.PointerCoords().also { it.x = x; it.y = y; it.setAxisValue(MotionEvent.AXIS_VSCROLL, if (up) 1f else -1f) }
        MotionEvent.obtain(now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(pointer), arrayOf(at), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0).let { (root as View).dispatchGenericMotionEvent(it); it.recycle() }
        frames()
    }

    /** Somebody wants the next frame. */
    val asks: Boolean get() = clock.hasAwaiters

    fun millis(count: Int) = frames(count * 120 / 1000)

    fun picture(): Bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also { page.draw(Canvas(it)) }

    private var sheet: Bitmap? = null

    /**
     * The points of a part of the window, at their places in a whole [picture]. Everything on the page still draws, but only
     * these points are filled, on one bitmap that is used again. For whoever reads a few points in many frames.
     */
    fun points(left: Int = 0, top: Int = 0, right: Int = page.width, bottom: Int = page.height): Points {
        val bitmap = sheet?.takeIf { it.width == page.width && it.height == page.height } ?: Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888).also { sheet = it }
        val canvas = Canvas(bitmap)
        canvas.clipRect(left, top, right, bottom)
        canvas.drawColor(0, PorterDuff.Mode.CLEAR)
        page.draw(canvas)
        return bitmap.points(left, top, right, bottom)
    }

    /** The page draws all it has, and nobody looks. For whoever counts what is drawn. */
    fun draw() { points(0, 0, 1, 1) }

    fun shot(name: String) {
        folder ?: return
        folder.mkdirs()
        File(folder, "$name.png").outputStream().use { picture().compress(Bitmap.CompressFormat.PNG, 90, it) }
    }

    fun end() {
        recomposer.cancel()
        scope.cancel()
        controller.pause().stop().destroy()
    }
}

/** Points of a picture, read at once: asking a [Bitmap] for each of them costs more than drawing it. Places are those in the whole picture. */
internal class Points(val left: Int, val top: Int, val width: Int, val height: Int, val all: IntArray) {
    operator fun get(x: Int, y: Int): Int = all[(y - top) * width + x - left]
}

internal fun Bitmap.points(left: Int = 0, top: Int = 0, right: Int = width, bottom: Int = height): Points =
    Points(left, top, right - left, bottom - top, IntArray((right - left) * (bottom - top)).also { getPixels(it, 0, right - left, left, top, right - left, bottom - top) })

/** Calls [each] with the points of both pictures for every row that is not the same in them, from the top. */
internal inline fun Bitmap.unlike(other: Bitmap, each: (y: Int, one: IntArray, two: IntArray) -> Unit) {
    val one = IntArray(width)
    val two = IntArray(width)
    for (y in 0 until height) {
        getPixels(one, 0, width, 0, y, width, 1)
        other.getPixels(two, 0, width, 0, y, width, 1)
        if (!one.contentEquals(two)) each(y, one, two)
    }
}

@Composable
internal fun Stand(dark: Boolean, content: @Composable () -> Unit) = VitaTheme(dark) { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { content() } }
