package dev.mako.vita.code.live.terminal

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import dev.mako.vita.code.live.LiveStage
import dev.mako.vita.code.live.TerminalScreen
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.long
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", shadows = [PlainTerminal::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TerminalBackTest {
    private val mac = StandInMac()
    private lateinit var stage: LiveStage
    private val picture = Canvas(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        mac.close()
    }

    @Test
    fun `going back lets go of the selection first, and leaves the terminal after that`() {
        mac.thread("t")
        mac.streams += "terminal.attach"
        mac.answers["subscribeTerminalMetadata"] = { json("""{"type":"snapshot","terminals":[{"threadId":"t","terminalId":"term-1","cwd":"/Users/sam/shop","status":"running","label":"","updatedAt":"${StandInMac.Then}"}]}""") }
        mac.answers["terminal.attach"] = { asked ->
            json("""{"type":"snapshot","snapshot":{"threadId":"t","terminalId":"term-1","cwd":"/Users/sam/shop","status":"running","history":"word","sequence":1,"sessionGeneration":"g","cols":${asked["cols"].long()},"rows":${asked["rows"].long()}}}""")
        }
        for (method in listOf("terminal.write", "terminal.resize")) mac.answers[method] = { JsonObject(emptyMap()) }
        stage = LiveStage(mac)
        stage.show { TerminalScreen(Route.Terminal(mac.id, "t")) }
        fun view() = stage.find(stage.root) { it is TerminalView } as TerminalView?
        fun selected() = view()!!.let { it.draw(picture); TerminalView::class.java.getDeclaredField("frame").apply { isAccessible = true }.get(it) as TerminalFrame? }?.selection != null
        stage.until("the shell") { view()?.let { it.draw(picture); "word" in it.visibleText() } == true }
        val now = SystemClock.uptimeMillis()
        view()!!.dispatchTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 40f, 30f, 0))
        stage.until("the word is selected") { selected() }
        view()!!.dispatchTouchEvent(MotionEvent.obtain(now, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, 40f, 30f, 0))
        stage.turn(100)
        stage.activity.onBackPressedDispatcher.onBackPressed()
        assertFalse("the terminal is still there", stage.activity.isFinishing)
        stage.until("nothing is selected") { !selected() }
        stage.turn(100)
        stage.activity.onBackPressedDispatcher.onBackPressed()
        assertTrue(stage.activity.isFinishing)
    }
}
