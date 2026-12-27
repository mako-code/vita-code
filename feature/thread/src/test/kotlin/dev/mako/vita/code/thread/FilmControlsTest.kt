package dev.mako.vita.code.thread

import android.app.Application
import android.os.SystemClock
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog

/** The controls of a film over the whole screen go by themselves, but never from under somebody who uses them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FilmControlsTest {
    private var pressed = 0L

    private fun finger(action: Int, x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        if (action == MotionEvent.ACTION_DOWN) pressed = now
        val window = ShadowDialog.getLatestDialog().window!!.decorView
        MotionEvent.obtain(pressed, now, action, x, y, 0).let { window.dispatchTouchEvent(it); it.recycle() }
    }

    private val ThreadStage.controls get() = "Position" in words()

    @Test
    fun `they stay for a finger, for a service and for a keyboard`() {
        android.app.Instrumentation().setInTouchMode(true)
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            val parts = stage.host.mediaParts
            val player = PlayedPlayer(parts.playback, 100_000)
            parts.film = Clip("film", MediaTarget("film.mp4", "video/mp4", file = File("/nowhere/film.mp4")), video = true)
            stage.turn(600)
            player.begins()
            stage.turn(300)
            assertTrue("they are there at first", stage.controls)

            val band = stage.places("Position").single()
            finger(MotionEvent.ACTION_DOWN, band.left + band.width * 0.1f, band.center.y)
            stage.turn(50)
            for (step in 2..5) { finger(MotionEvent.ACTION_MOVE, band.left + band.width * step / 10f, band.center.y); stage.turn(50) }
            stage.turn(4_500)
            assertTrue("a finger holds them", stage.controls)
            finger(MotionEvent.ACTION_UP, band.left + band.width / 2, band.center.y)
            stage.turn(200)
            assertEquals("the film goes to where the finger was", 50_000f, player.sought.lastOrNull()?.toFloat() ?: -1f, 2_000f)
            assertTrue("the time begins anew", stage.controls)
            stage.turn(4_000)
            assertFalse("then they go", stage.controls)

            stage.tap("Video, film.mp4", wait = 4_500)
            assertTrue("a service that asked for them can go through them", stage.controls)
            finger(MotionEvent.ACTION_DOWN, 300f, 900f)
            finger(MotionEvent.ACTION_UP, 300f, 900f)
            stage.turn(700)
            assertFalse("a touch sends them away", stage.controls)

            val manager = RuntimeEnvironment.getApplication().getSystemService(AccessibilityManager::class.java)
            fun touch() { finger(MotionEvent.ACTION_DOWN, 300f, 900f); stage.turn(50); finger(MotionEvent.ACTION_UP, 300f, 900f); stage.turn(4_500) }
            shadowOf(manager).setTouchExplorationEnabled(true)
            touch()
            assertTrue("they stay with a screen reader", stage.controls)
            shadowOf(manager).setTouchExplorationEnabled(false)
            touch()
            assertFalse("a touch sends them away", stage.controls)
            touch()
            assertFalse("they go by themselves without one", stage.controls)

            android.app.Instrumentation().setInTouchMode(false)
            ShadowDialog.getLatestDialog().window!!.decorView.viewTreeObserver.let { seen ->
                seen.javaClass.getDeclaredMethod("dispatchOnTouchModeChanged", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(seen, false)
            }
            stage.turn(4_500)
            assertTrue("a keyboard brings them and keeps them", stage.controls)
        } finally {
            android.app.Instrumentation().setInTouchMode(true)
            stage.end()
        }
    }
}
